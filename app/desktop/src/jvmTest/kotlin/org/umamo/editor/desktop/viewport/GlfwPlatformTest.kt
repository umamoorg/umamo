package org.umamo.editor.desktop.viewport

import org.lwjgl.glfw.GLFW
import org.umamo.testkit.skipTest
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail

/** The prefix of the probe's report of the platform GLFW initialized on, followed by its name. */
private const val PLATFORM_REPORT = "platform: "

/** The prefix of the probe's report that GLFW did not initialize, followed by the reason. */
private const val INIT_FAILED_REPORT = "failed: "

/**
 * The second process [GlfwPlatformTest] runs, in an environment that names a Wayland session: initializes GLFW the
 * way the viewport does and reports on stdout which platform it took.
 */
object GlfwPlatformProbe {
	/**
	 * Runs the probe and prints its one-line report.
	 *
	 * @param Array<String> args Unused.
	 */
	@JvmStatic
	fun main(args: Array<String>) {
		configureLwjglNatives()
		val initFailure = GlfwLifecycle.ensureInitialized()
		println(if (initFailure == null) PLATFORM_REPORT + GlfwLifecycle.platformName() else INIT_FAILED_REPORT + initFailure)
		System.out.flush()
		Runtime.getRuntime().halt(0)
	}
}

/**
 * The viewport's GLFW platform: X11 whenever the editor window is an X11 client, whatever session the environment
 * names, and the [GLFW_PLATFORM_PROPERTY] override above that.
 */
class GlfwPlatformTest {
	/** With a display and the X11 backend, the default is X11. */
	@Test
	fun aDisplayWithTheX11BackendPicksX11() {
		assertEquals(GLFW.GLFW_PLATFORM_X11, preferredGlfwPlatform(null, ":0", true))
	}

	/** Without a display, or without the X11 backend (Windows and macOS builds), GLFW chooses. */
	@Test
	fun noDisplayOrNoX11BackendLeavesTheChoiceToGlfw() {
		assertEquals(GLFW.GLFW_ANY_PLATFORM, preferredGlfwPlatform(null, null, true))
		assertEquals(GLFW.GLFW_ANY_PLATFORM, preferredGlfwPlatform(null, "  ", true))
		assertEquals(GLFW.GLFW_ANY_PLATFORM, preferredGlfwPlatform(null, ":0", false))
	}

	/** An override beats the default, including auto, which hands the choice back to GLFW. */
	@Test
	fun anOverrideBeatsTheDefault() {
		assertEquals(GLFW.GLFW_PLATFORM_WAYLAND, preferredGlfwPlatform(GLFW.GLFW_PLATFORM_WAYLAND, ":0", true))
		assertEquals(GLFW.GLFW_ANY_PLATFORM, preferredGlfwPlatform(GLFW.GLFW_ANY_PLATFORM, ":0", true))
	}

	/** The property's values name their platforms in any case, and anything else names none. */
	@Test
	fun theOverridePropertyNamesItsPlatforms() {
		assertEquals(GLFW.GLFW_PLATFORM_X11, glfwPlatformOverride("x11"))
		assertEquals(GLFW.GLFW_PLATFORM_WAYLAND, glfwPlatformOverride(" Wayland "))
		assertEquals(GLFW.GLFW_ANY_PLATFORM, glfwPlatformOverride("AUTO"))
		assertNull(glfwPlatformOverride("glx"))
		assertNull(glfwPlatformOverride(""))
		assertNull(glfwPlatformOverride(null))
	}

	/** The log names each platform GLFW can report. */
	@Test
	fun platformsHaveLogNames() {
		assertEquals("X11", glfwPlatformLabel(GLFW.GLFW_PLATFORM_X11))
		assertEquals("Wayland", glfwPlatformLabel(GLFW.GLFW_PLATFORM_WAYLAND))
		assertEquals("Win32", glfwPlatformLabel(GLFW.GLFW_PLATFORM_WIN32))
		assertEquals("Cocoa", glfwPlatformLabel(GLFW.GLFW_PLATFORM_COCOA))
	}

	/**
	 * A session that says Wayland, with a Wayland display that does not exist, still initializes on X11: GLFW alone
	 * would follow XDG_SESSION_TYPE to that display and fail.  Runs in a process of its own, the one way a test sets
	 * environment variables and the one way to initialize GLFW afresh.  Linux only, with an X display.
	 */
	@Test
	fun aWaylandSessionStillInitializesOnX11() {
		if (!System.getProperty("os.name").orEmpty().startsWith("Linux")) {
			skipTest("skipping: GLFW has an X11 backend only on Linux")
		}

		if (System.getenv("DISPLAY").isNullOrBlank()) {
			skipTest("skipping: no X display (DISPLAY is unset)")
		}

		val javaExecutable = File(System.getProperty("java.home"), "bin/java").absolutePath
		val probeBuilder =
			ProcessBuilder(javaExecutable, "-cp", System.getProperty("java.class.path"), GlfwPlatformProbe::class.java.name)
				.redirectErrorStream(true)
		probeBuilder.environment()["XDG_SESSION_TYPE"] = "wayland"
		probeBuilder.environment()["WAYLAND_DISPLAY"] = "umamo-no-such-display"
		val probe = probeBuilder.start()

		if (!probe.waitFor(60, TimeUnit.SECONDS)) {
			probe.destroyForcibly()
			fail("the probe process did not finish within 60 seconds")
		}

		val lines = probe.inputStream.bufferedReader().readLines()
		val report = lines.lastOrNull { line -> line.startsWith(PLATFORM_REPORT) || line.startsWith(INIT_FAILED_REPORT) }

		// Only a failed X11 attempt means the display itself is out of reach; any other failure is the platform
		// choice going wrong, which is what this test is for.
		if (report?.startsWith("${INIT_FAILED_REPORT}glfwInit on X11 failed") == true) {
			skipTest("skipping: the X display is unreachable: ${report.removePrefix(INIT_FAILED_REPORT)}")
		}

		assertEquals("${PLATFORM_REPORT}X11", report, "the probe's output:\n${lines.joinToString("\n")}")
	}
}