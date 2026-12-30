package org.umamo.editor.desktop

import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.lwjgl.Version
import org.lwjgl.glfw.GLFW
import org.lwjgl.system.MemoryStack
import org.umamo.editor.desktop.viewport.configureLwjglNatives
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RuntimeTarget
import org.umamo.storage.desktopAppStorage
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.document.umamoWriterInfo
import java.io.File
import java.nio.file.Path
import java.security.KeyStore
import java.sql.DriverManager
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** CLI flag that runs the headless self-checks instead of the editor, with an optional report file path. */
internal const val SELF_CHECK_FLAG = "--self-check"

/** Watchdog timeout in milliseconds before terminating a hung self-check run. */
private const val SELF_CHECK_TIMEOUT_MILLIS = 60_000L

/** Exit code used when the watchdog terminates a timed-out self-check run. */
private const val SELF_CHECK_TIMED_OUT_EXIT_CODE = 3

/**
 * One named self-check returning a short detail string on success or throwing on failure.
 *
 * @property String   name  The check's name in the report.
 * @property Function check The check itself.
 */
internal class SelfCheck(
	val name: String,
	val check: () -> String,
)

/**
 * Headless checks covering bundled runtime features not exercised at startup (JDK modules, SQLite,
 * CMO3/UMA/PNG codecs, Skia, LWJGL, resources, login module, TLS, and storage).
 *
 * @return List The checks, in report order.
 */
internal fun selfChecks(): List<SelfCheck> =
	listOf(
		SelfCheck("runtime") {
			val javaHome = System.getProperty("java.home")

			// Under jpackage, verify java.home is the bundled runtime inside the app image.
			if (System.getProperty(PACKAGED_VERSION_PROPERTY) != null) {
				val launcherPath = checkNotNull(System.getProperty("jpackage.app-path")) { "the launcher did not say where it is" }
				check(runtimeBelongsToImage(Path.of(launcherPath), Path.of(javaHome))) {
					"the runtime at ${Path.of(javaHome).toRealPath()} is not the app's own, under ${Path.of(launcherPath).toRealPath().parent.parent}"
				}
			}

			"Java ${System.getProperty("java.version")} (${System.getProperty("java.vendor")}) at $javaHome"
		},
		SelfCheck("modules") {
			val required = listOf("java.desktop", "java.instrument", "java.logging", "java.sql", "java.xml", "jdk.security.auth", "jdk.unsupported")
			val missing = required.filter { moduleName -> ModuleLayer.boot().findModule(moduleName).isEmpty }
			check(missing.isEmpty()) { "missing ${missing.joinToString()}" }
			// Required by native libraries.
			Class.forName("sun.misc.Unsafe")
			required.joinToString()
		},
		SelfCheck("sqlite") {
			DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
				connection.createStatement().use { statement ->
					statement.executeQuery("select sqlite_version()").use { result ->
						check(result.next()) { "the query returned no row" }
						"SQLite ${result.getString(1)}"
					}
				}
			}
		},
		SelfCheck("cmo3") {
			val puppet =
				PuppetModel(
					parameters = emptyList(),
					parts = emptyList(),
					deformers = emptyList(),
					drawables = emptyList(),
					rootChildren = emptyList(),
					rootPartId = null,
					canvasWidth = 64f,
					canvasHeight = 64f,
					worldOriginX = 32f,
					worldOriginZ = -32f,
					runtimeTarget = RuntimeTarget.Cubism53,
				)
			// Fresh conversion parses the assembled graph; the second read verifies what Cmo3.write emitted.
			val converted = Cmo3Conversion.freshCmo3(puppet, emptyList(), emptyMap(), "self-check", nowMillis = 0L, obfuscateKey = 0)
			val bytes = Cmo3.write(converted.model)
			Cmo3.read(bytes)
			"an empty model wrote ${bytes.size} bytes and read back"
		},
		SelfCheck("uma") {
			val bytes = Uma.write(UmaModel.create(umamoWriterInfo()))
			Uma.read(bytes)
			"an empty document wrote ${bytes.size} bytes and read back"
		},
		SelfCheck("png") {
			val raster = RasterImage(4, 4, ByteArray(4 * 4 * 4) { index -> (index * 13).toByte() })
			check(PngCodec.read(PngCodec.write(raster)).rgba.contentEquals(raster.rgba)) { "the pixels changed on the way through" }
			"4x4 round trip"
		},
		SelfCheck("skia") {
			val pixels = ByteArray(4 * 4 * 4) { 0x7F }
			val image = Image.makeRaster(ImageInfo(4, 4, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), pixels, 4 * 4)
			val encoded = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "Skia encoded nothing" }
			"encoded a raster as ${encoded.size} bytes"
		},
		SelfCheck("lwjgl") {
			configureLwjglNatives()
			MemoryStack.stackPush().use { stack -> stack.malloc(16) }
			// Loads GLFW's native library without initializing GLFW, which requires a display.
			"LWJGL ${Version.getVersion()}, GLFW ${GLFW.glfwGetVersionString()}"
		},
		SelfCheck("resources") {
			val defaults = runBlocking { defaultSettingsJson() }
			check(defaults.trimStart().startsWith("{")) { "the default settings are not a JSON object" }
			"default settings, ${defaults.length} characters"
		},
		SelfCheck("login-module") {
			// jdk.security.auth authenticates Linux file-dialog D-Bus connections; load by name because the class is OS-specific.
			val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
			val className = if (windows) "com.sun.security.auth.module.NTSystem" else "com.sun.security.auth.module.UnixSystem"
			val system = Class.forName(className).getDeclaredConstructor().newInstance()
			val identity = if (windows) system.javaClass.getMethod("getName").invoke(system) else system.javaClass.getMethod("getUid").invoke(system)
			"${className.substringAfterLast('.')} reports $identity"
		},
		SelfCheck("tls") {
			// Verify TLS context, trusted CAs, and ECDHE cipher availability (requires jdk.crypto.ec on JDK 21, java.base on JDK 22+).
			val context = SSLContext.getDefault()
			val trustFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
			trustFactory.init(null as KeyStore?)
			val authorities = trustFactory.trustManagers.filterIsInstance<X509TrustManager>().sumOf { manager -> manager.acceptedIssuers.size }
			check(authorities > 0) { "no trusted certificate authorities" }
			val suites = context.defaultSSLParameters.cipherSuites
			check(suites.any { suite -> "ECDHE" in suite }) { "no elliptic-curve key exchange among ${suites.size} cipher suites" }
			"${context.protocol}, $authorities trusted authorities, ${suites.size} cipher suites"
		},
		SelfCheck("storage") {
			val storage = desktopAppStorage("umamo")
			"settings in ${storage.configDirectory}, data in ${storage.dataDirectory}, cache in ${storage.cacheDirectory}"
		},
	)

/**
 * Runs [checks], printing `name: OK detail` or `name: FAILED reason` (and writing to [reportPath] if
 * set).  Returns exit code 0 if all pass, 1 otherwise.
 *
 * @param String?  reportPath The file to write the report to, replaced if it exists; null for none.
 * @param List     checks     The checks to run; every one of [selfChecks] unless a test says otherwise.
 * @param Function output     Receives each report line.
 * @return Int 0 when every check passed, 1 otherwise: the process's exit code.
 */
internal fun runSelfCheck(
	reportPath: String?,
	checks: List<SelfCheck> = selfChecks(),
	output: (String) -> Unit = ::println,
): Int {
	val reportFile = reportPath?.let { path -> File(path) }
	reportFile?.writeText("")
	var failures = 0

	for (selfCheck in checks) {
		val line =
			try {
				"${selfCheck.name}: OK ${selfCheck.check()}"
			} catch (failure: Throwable) {
				failures++
				"${selfCheck.name}: FAILED ${describeFailure(failure)}"
			}
		output(line)
		reportFile?.appendText(line + "\n")
	}

	val summary = if (failures == 0) "self-check: every check passed" else "self-check: $failures check(s) failed"
	output(summary)
	reportFile?.appendText(summary + "\n")

	return if (failures == 0) 0 else 1
}

/**
 * Whether [runtimeHome] lies under the app image two levels above [launcherPath].  Both paths are
 * resolved via `toRealPath()` so symlinks (e.g., `/var` vs `/private/var` on macOS) match.
 *
 * @param Path launcherPath The launcher, as jpackage.app-path gives it.
 * @param Path runtimeHome  The runtime, as java.home gives it.
 * @return Boolean True when the runtime is inside the launcher's image.
 */
internal fun runtimeBelongsToImage(launcherPath: Path, runtimeHome: Path): Boolean =
	runtimeHome.toRealPath().startsWith(launcherPath.toRealPath().parent.parent)

/**
 * Joins [failure] and up to 7 causes on one line so `ExceptionInInitializerError` shows its root cause.
 *
 * @param Throwable failure The failure a check threw.
 * @return String Each throwable in the chain as `ClassName: message`, outermost first, joined by " <- ".
 */
private fun describeFailure(failure: Throwable): String =
	generateSequence(failure) { throwable -> throwable.cause?.takeIf { cause -> cause !== throwable } }
		.take(8)
		.joinToString(" <- ") { throwable -> "${throwable::class.java.name}: ${throwable.message}" }

/** Configures headless mode and starts a daemon watchdog that halts the process with [SELF_CHECK_TIMED_OUT_EXIT_CODE] after [SELF_CHECK_TIMEOUT_MILLIS]. */
internal fun prepareSelfCheckProcess() {
	System.setProperty("java.awt.headless", "true")
	val watchdog =
		Thread {
			Thread.sleep(SELF_CHECK_TIMEOUT_MILLIS)
			System.err.println("self-check: timed out after ${SELF_CHECK_TIMEOUT_MILLIS / 1000} seconds")
			Runtime.getRuntime().halt(SELF_CHECK_TIMED_OUT_EXIT_CODE)
		}
	watchdog.isDaemon = true
	watchdog.name = "self-check watchdog"
	watchdog.start()
}