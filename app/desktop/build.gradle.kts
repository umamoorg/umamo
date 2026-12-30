// :desktop (app/desktop) — desktop entrypoint (Compose Desktop + LWJGL viewport interop).

import org.gradle.jvm.tasks.Jar
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.composeMultiplatform)
	alias(libs.plugins.composeCompiler)
}

// Target platform natives (override with -Pumamo.target=<os>-<arch>, e.g. windows-x64).
// Shared with :render via extra properties; see gradle/build-target.gradle.kts.
apply(from = rootProject.file("gradle/build-target.gradle.kts"))
val buildTarget = extra["umamoBuildTarget"] as String
val lwjglNatives = extra["umamoLwjglNatives"] as String

// Resolve the application version from ProjectInfo.kt (see gradle/project-version.gradle.kts) so
// the packaged artifacts never drift from what the About dialog shows.
apply(from = rootProject.file("gradle/project-version.gradle.kts"))
val umamoVersion = extra["umamoVersion"] as String
val umamoVersionNumeric = extra["umamoVersionNumeric"] as String

// The .uma document type every OS registration names.  OsAssociationFilesTest holds this script, the Android
// manifest, and the freedesktop files to the codec's own Uma.MIME_TYPE, so the four cannot drift apart.
val umaMimeType = "application/vnd.umamo.uma+zip"
val umaExtension = "uma"
val umaDescription = "Umamo Document"

// Who made the app and under what terms, stamped into every installer: the plugin's (the Windows exe version resource, the
// macOS Info.plist, the DMG) and packageWindowsMsi, packageLinuxDeb, and packageLinuxRpm below.
val appVendor = "Umamo Project"
val appDescription = "Umamo"
val appCopyright = "Copyright (C) Umamo Project contributors.  Licensed under the GPL-3.0-only."
val appLicenseIdentifier = "GPL-3.0-only"
val appAboutUrl = "https://umamo.org"

// The app image, launcher, and cfg name.  macOS and Windows capitalize it (menu bar, Start menu,
// Settings > Apps); Linux stays lowercase.  User data folders stay lowercase on every OS.
val packageBaseName =
	if (buildTarget.startsWith("macos-") || buildTarget.startsWith("windows-")) {
		"Umamo"
	} else {
		"umamo"
	}

// Optional installer version override for CI upgrade fixtures (never set for published builds).
// Applies only to installer tasks, leaving packageVersion and the app image unchanged.
val installerVersion = providers.gradleProperty("umamo.installerVersionOverride").orNull ?: umamoVersionNumeric

// Optional JDK whose jlink and jpackage build the app image.  Only JDK 27's jpackage accepts a
// macOS version starting with 0, so the macOS arm64 release leg passes it while other builds stay on 21.
val packagingJavaHome =
	providers.gradleProperty("umamo.packagingJavaHome").orNull?.let { configuredPath ->
		val home = rootProject.file(configuredPath)
		require(home.resolve("bin/jpackage").isFile || home.resolve("bin/jpackage.exe").isFile) {
			"-Pumamo.packagingJavaHome=$configuredPath resolves to '${home.absolutePath}', which is not a JDK with jpackage."
		}
		home.absolutePath
	}

kotlin {
	jvmToolchain(21)

	jvm()

	sourceSets {
		jvmMain {
			dependencies {
				// Direct coordinate for the target Skiko native (`compose.desktop.<target>` is deprecated in CMP 1.11).
				implementation("org.jetbrains.compose.desktop:desktop-jvm-$buildTarget:${libs.versions.composeMultiplatform.get()}")
				// Compose resources: the desktop menu bar localizes against :ui's EN/JA catalogs via
				// stringResource(Res.string.*); :ui exposes it as implementation, so declare it here too.
				implementation(libs.compose.components.resources)
				implementation(project(":ui"))
				implementation(project(":runtime"))
				// Editing core: the per-document EditorSession the desktop host creates and the
				// Selection / EditorMode model the viewport pick reads (used directly in jvmMain).
				implementation(project(":edit"))
				implementation(project(":render"))
				implementation(project(":settings"))
				implementation(project(":storage"))
				// Explicit (also transitive via :runtime) — Document loading calls FormatRegistry/Cmo3 directly.
				implementation(project(":format"))
				// The headless self-check converts an empty puppet to a CMO3 and back (SelfCheck.kt).
				implementation(project(":interop"))

				// JNA: small OS calls - the DWM title-bar caption tint on Windows, and the application delegate and
				// CoreMIDI's device list on macOS.  Already on the runtime classpath via FileKit; declared here so
				// jvmMain compiles against com.sun.jna.* directly.  Every call is OS-guarded.
				implementation(libs.jna)

				// MIDI input: JavaSoundMidiAccess implements ktmidi's MidiAccess over the JDK's javax.sound.midi,
				// which ships in java.desktop.
				implementation(libs.ktmidi)

				// LWJGL GL for the offscreen viewport renderer; BOM keeps module versions aligned.
				implementation(project.dependencies.platform(libs.lwjgl.bom))
				implementation(libs.lwjgl.core)
				implementation(libs.lwjgl.opengl)
				// GLFW: hidden-window GL context for offscreen viewport rendering to an FBO shown as a Compose Image.
				implementation(libs.lwjgl.glfw)
				runtimeOnly("org.lwjgl:lwjgl::$lwjglNatives")
				runtimeOnly("org.lwjgl:lwjgl-opengl::$lwjglNatives")
				runtimeOnly("org.lwjgl:lwjgl-glfw::$lwjglNatives")
			}
		}
		jvmTest {
			dependencies {
				// skipTest and requireSample: a gated test that cannot run ends as SKIPPED.
				implementation(project(":testkit"))
				implementation(kotlin("test"))
			}
		}
	}
}

// Compose Desktop's packaging/run DSL.  `:desktop:run` launches the editor.
compose.desktop {
	application {
		mainClass = "org.umamo.editor.desktop.MainKt"

		if (packagingJavaHome != null) {
			javaHome = packagingJavaHome
		}

		// application.jvmArgs is forwarded to jpackage as --java-options and baked into umamo.cfg,
		// so only shipped-build flags belong here.  Developer overrides go on `:desktop:run` below.
		//
		// Use half of system memory (large exports need gigabytes).  Kept in sync with JAR_HEAP_OPTION,
		// README, RELEASING, and the release workflow (checked by LauncherHeapOptionTest).
		jvmArgs.add("-XX:MaxRAMPercentage=50")
		// Silence native-access and LWJGL memory warnings on JDK 24+ (macOS arm64 bundles 27).
		// JDK 21 accepts both; the `=` form keeps each option on one line of umamo.cfg.
		jvmArgs.add("--enable-native-access=ALL-UNNAMED")
		jvmArgs.add("--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED")
		nativeDistributions {
			// The app image's, launcher's, and cfg's name: Umamo on macOS and Windows, umamo on Linux (see
			// packageBaseName).
			packageName = packageBaseName
			// jpackage rejects prerelease suffixes, so installers get the numeric form; the uber jar
			// keeps the full ProjectInfo string (below).
			packageVersion = umamoVersionNumeric

			// The installer the plugin builds: the DMG, on macOS only.  The MSI, DEB, and RPM are built by
			// packageWindowsMsi, packageLinuxDeb, and packageLinuxRpm below instead - the plugin's own tasks cannot take
			// the WiX template, desktop entry, and RPM spec the project needs.  The plugin checks every listed format's
			// version rules while it configures, on every OS, and the numeric packageVersion meets them.
			targetFormats(TargetFormat.Dmg)

			// Identity metadata. jpackage stamps vendor/description/copyright into the Windows exe
			// version resource and the macOS Info.plist, so even an unsigned build says who made it.  No
			// licenseFile, and no --license-file in packageWindowsMsi: jpackage makes one the DMG's
			// Agree/Disagree dialog and the MSI's "I accept" page, and the GPL asks no one to accept it to run
			// the program (GPLv3 section 9).  The license text ships inside the app image instead
			// (prepareAppResources below).
			vendor = appVendor
			description = appDescription
			copyright = appCopyright

			// Additional jlink modules appended to Compose's default set (traced via `jdeps --list-deps`):
			//   java.instrument   — kotlinx-coroutines AgentPremain transformer.
			//   java.sql          — SQLDelight JdbcSqliteDriver / sqlite-jdbc (CLIP ingest).
			//   java.xml          — JDOM SAX/JAXP path (CMO3 read/write; explicit, not transitive).
			//   jdk.security.auth — dbus-java (FileKit XDG-portal dialogs).
			//   jdk.unsupported   — sun.misc.Unsafe (LWJGL MemoryBackendUnsafe*).
			// Avoid includeAllModules (~50 MB overhead).  Re-run `:desktop:suggestRuntimeModules` after
			// dependency changes (note it misses reflective edges like java.xml).
			modules("java.instrument", "java.sql", "java.xml", "jdk.security.auth", "jdk.unsupported")

			// App icon per OS.  jpackage demands a different container per platform and reads only
			// its own host's file, so all three are committed and each is consumed when packaging on
			// that OS.  These feed createDistributable / the native installers (not the uber jar,
			// which carries no icon).  Regenerate from the mascot with docs/design/appicon/generate.sh.
			//
			// The .uma document type (docs/format/UMA.md § 2).  Where it is registered depends on what is installed:
			//   * macOS: the plugin writes CFBundleDocumentTypes into the app image's own Info.plist, so an
			//     unpacked Umamo.app is already the handler for .uma - the DMG adds nothing.
			//   * Windows: packageWindowsMsi passes it to jpackage as --file-associations (windowsFileAssociation below),
			//     which only an installer applies: the MSI registers it, the zip does not.
			//   * Linux: packageLinuxDeb / packageLinuxRpm pass the same three values (linuxFileAssociation below);
			//     the tarball registers the type per user from the two files under resources/linux.
			// The document reuses the application icon until it has one of its own.
			// The MSI's own settings are packageWindowsMsi's, below.
			windows {
				iconFile.set(project.file("icons/umamo.ico"))
			}
			macOS {
				iconFile.set(project.file("icons/umamo.icns"))
				// The document icon is a file of its own (a copy of the app icon, written by generate.sh): the bundle
				// holds it under its file name in Contents/Resources beside the app icon, which jpackage names
				// Umamo.icns, and macOS's case-insensitive file system reads umamo.icns as that same file.
				fileAssociation(umaMimeType, umaExtension, umaDescription, project.file("icons/umamo-document.icns"))
				// CFBundleIdentifier.  Matches :android's applicationId so one reverse-DNS identity
				// covers the project on both platforms.  Not required for an unsigned app image (the
				// plugin only validates it when signing), but jpackage would otherwise derive one
				// from the main-class package — and macOS keys preferences and TCC permission grants
				// on this string, so changing it later orphans every user's saved state.
				bundleID = "org.umamo.editor"
				// LSMinimumSystemVersion.  11.0 is the floor of the JDK 27 runtime the arm64 app image bundles, which
				// is every Apple silicon Mac; left alone the plugin writes 10.13, a promise the runtime cannot keep.
				minimumSystemVersion = "11.0"
				// Signing is never switched on here.  The release workflow switches it on from the command line
				// (compose.desktop.mac.sign and the Developer ID it names, gradle-package.sh), so a build anywhere
				// else stays ad-hoc signed and needs no certificate.  The entitlements are the plugin's own defaults,
				// kept as a file of the project's so the bundle's re-signing below uses exactly the same set: the
				// hardened runtime notarization requires would otherwise stop the JVM's JIT (allow-jit,
				// allow-unsigned-executable-memory) and the natives LWJGL, sqlite-jdbc, and JNA extract from their
				// jars at run time (disable-library-validation).
				entitlementsFile.set(project.file("packaging/macos/entitlements.plist"))
				runtimeEntitlementsFile.set(project.file("packaging/macos/entitlements.plist"))
			}
			linux {
				iconFile.set(project.file("icons/umamo.png"))
			}

			// Files copied into the app image beside the jars (lib/app/resources on Linux).  resources/linux
			// holds the freedesktop shared-mime-info entry and the desktop entry a rigger installs per user to
			// make the file manager open .uma with an unpacked Umamo.
			appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
		}
	}
}

// The GPL's text goes into the app image beside the appResourcesRootDir files (lib/app/resources/LICENSE on Linux), so
// the archive and every installer made from the image carry it without asking anyone to agree to it.  Matched lazily:
// the plugin registers the task after this script has run.
val projectLicense = rootProject.file("LICENSE")
tasks.withType<Sync>().matching { syncTask -> syncTask.name == "prepareAppResources" }
	.configureEach {
		from(projectLicense)
	}

// Re-sign the macOS bundle after createDistributable when signing is enabled.
// Compose 1.11.1 copies file-association icons after signing (modifyRuntimeOnMacOsIfNeeded), breaking
// the bundle seal.  Only the outer bundle is re-signed (no --deep), preserving runtime/native signatures.
val macSigningSwitchedOn = providers.gradleProperty("compose.desktop.mac.sign").orNull == "true"
val macSigningIdentity = providers.gradleProperty("compose.desktop.mac.signing.identity").orNull
val macSigningKeychain = providers.gradleProperty("compose.desktop.mac.signing.keychain").orNull
tasks.matching { task -> task.name == "createDistributable" }
	.configureEach {
		// Local copies: a task action that read the script's own properties would capture the script object, which the
		// configuration cache cannot store.
		val resealsBundle = macSigningSwitchedOn && System.getProperty("os.name").startsWith("Mac")
		val bundle = layout.buildDirectory.dir("compose/binaries/main/app/$packageBaseName.app").get().asFile
		val entitlements = project.file("packaging/macos/entitlements.plist")
		val identity = macSigningIdentity
		val keychainArguments = macSigningKeychain?.let { keychain -> listOf("--keychain", keychain) }.orEmpty()
		doLast {
			if (!resealsBundle) {
				return@doLast
			}

			checkNotNull(identity) { "compose.desktop.mac.sign is on, but compose.desktop.mac.signing.identity names no identity" }
			val commands =
				listOf(
					listOf("/usr/bin/codesign", "--force", "--timestamp", "--options", "runtime", "--entitlements", entitlements.absolutePath, "--sign", identity) +
						keychainArguments + bundle.absolutePath,
					listOf("/usr/bin/codesign", "--verify", "--deep", "--strict", "--verbose=2", bundle.absolutePath),
				)

			for (command in commands) {
				val process = ProcessBuilder(command).redirectErrorStream(true).start()
				val output = process.inputStream.bufferedReader().readText()
				check(process.waitFor() == 0) { "${command.joinToString(" ")} failed:\n$output" }
				logger.lifecycle(output.trim())
			}
		}
	}

// Run the same JDK's jpackage that built the app image; jpackage rejects images from another version.
val imageJavaHome = compose.desktop.application.javaHome

// Windows per-user MSI built over createDistributable's image (same files as the zip).
// Uses packaging/windows/main.wxs (JDK 21 template + Programs folder removal for WiX ICE64);
// re-diff on packaging JDK upgrades (RELEASING.md).
//
// Identities (never change): the upgrade code (minted 2026-09-26) and install directory.
val windowsUpgradeUuid = "bed289f4-0c1c-41c6-a315-70e44eeede4a"
val windowsInstallDirectory = "Programs\\umamo"
val windowsFileAssociation =
	tasks.register<WriteProperties>("windowsFileAssociation") {
		description = "Writes the .uma file association jpackage reads for the Windows installer."
		destinationFile.set(layout.buildDirectory.file("compose/tmp/windows/uma-file-association.properties"))
		property("mime-type", umaMimeType)
		property("extension", umaExtension)
		property("description", umaDescription)
		property("icon", project.file("icons/umamo.ico").absolutePath)
	}
val isWindowsHost = System.getProperty("os.name").startsWith("Windows")
run {
	val imageDirectory = layout.buildDirectory.dir("compose/binaries/main/app/$packageBaseName").get().asFile
	val destinationDirectory = layout.buildDirectory.dir("compose/binaries/main/msi").get().asFile
	val associationFile = layout.buildDirectory.file("compose/tmp/windows/uma-file-association.properties").get().asFile
	val wixDirectory =
		providers.environmentVariable("WIX_PATH").orElse(rootProject.layout.buildDirectory.dir("wix311").map { directory -> directory.asFile.absolutePath })
	// A local copy: a task action that read the script's own property would capture the script object, which the
	// configuration cache cannot store.
	val buildsOnWindows = isWindowsHost
	tasks.register<Exec>("packageWindowsMsi") {
		group = "compose desktop"
		description = "Builds the Windows .msi installer from createDistributable's app image."
		dependsOn("createDistributable", windowsFileAssociation, rootProject.tasks.matching { rootTask -> rootTask.name == "unzipWix" })
		onlyIf("the Windows installer is built on Windows") { buildsOnWindows }
		inputs.dir(imageDirectory).withPropertyName("appImage")
		inputs.dir("packaging/windows").withPropertyName("packagingTemplates")
		inputs.file(associationFile).withPropertyName("fileAssociation")
		inputs.property("installerVersion", installerVersion)
		outputs.dir(destinationDirectory)
		doFirst {
			// jpackage will not write over an installer that is already there.
			destinationDirectory.deleteRecursively()
			destinationDirectory.mkdirs()
			// jpackage finds WiX on the PATH, as the plugin's own tasks arrange.  Windows spells the variable in any case,
			// so every spelling is replaced by the one.
			val execTask = this as Exec
			val inheritedPath = execTask.environment.entries.firstOrNull { (name, _) -> name.equals("PATH", ignoreCase = true) }?.value
			execTask.environment =
				execTask.environment.filterKeys { name -> !name.equals("PATH", ignoreCase = true) } +
				("PATH" to listOfNotNull(wixDirectory.get(), inheritedPath).joinToString(File.pathSeparator))
		}
		val options =
			listOf(
				"--type" to "msi",
				"--app-image" to imageDirectory.absolutePath,
				"--dest" to destinationDirectory.absolutePath,
				// The name the Start menu and Settings > Apps show.
				"--name" to packageBaseName,
				"--app-version" to installerVersion,
				"--vendor" to appVendor,
				"--description" to appDescription,
				"--copyright" to appCopyright,
				"--about-url" to appAboutUrl,
				"--resource-dir" to project.file("packaging/windows").absolutePath,
				"--file-associations" to associationFile.absolutePath,
				"--install-dir" to windowsInstallDirectory,
				"--win-upgrade-uuid" to windowsUpgradeUuid,
				// A Start-menu entry in an Umamo folder.
				"--win-menu-group" to "Umamo",
			)
		// Per user, so no administrator prompt: riggers on managed or shared machines often have no admin rights, and
		// winget checks a non-admin install.  No folder page and no desktop shortcut: one click is what a per-user
		// install is for.  Verbose, because a WiX failure is otherwise reported only as jpackage's exit code.
		val arguments =
			listOf(File(imageJavaHome, "bin/jpackage.exe").absolutePath) +
				options.flatMap { (option, value) -> listOf(option, value) } +
				listOf("--win-per-user-install", "--win-menu", "--verbose")
		commandLine(arguments)
	}
}

// Linux .deb and .rpm built by jpackage over createDistributable's image with custom templates:
//   * umamo.desktop — derived from resources/linux/umamo.desktop with `%f` so double-clicking .uma opens it.
//   * umamo.spec    — guards %preun on upgrades (JDK-8301856, fixed in JDK 22).
//   * control       — curated Depends for Ubuntu 22.04 and 24.04 (avoids t64-only lists).
//   * postinst/prerm — best-effort xdg-desktop-menu registration.
// Templates are copied from JDK 21; re-diff on packaging JDK upgrades (RELEASING.md).
val linuxFileAssociation =
	tasks.register<WriteProperties>("linuxFileAssociation") {
		description = "Writes the .uma file association jpackage reads for the Linux installers."
		destinationFile.set(layout.buildDirectory.file("compose/tmp/linux/uma-file-association.properties"))
		property("mime-type", umaMimeType)
		property("extension", umaExtension)
		property("description", umaDescription)
		property("icon", project.file("icons/umamo.png").absolutePath)
	}
// Every library the image's native code links from outside it (readelf over the Temurin-built image, 2026-09-26):
// AWT's X11 libraries and the sound library, and Skiko's GL, X11, fontconfig, and C++ runtime - plus EGL, which
// Skiko's arm64 build links and its x64 build does not (2026-09-27).  glibc goes without saying; Temurin carries its
// own freetype.  The .deb's control file names the same set as Debian packages.
val linuxRpmLibraryRequirements =
	listOf(
		"libstdc++.so.6()(64bit)",
		"libGL.so.1()(64bit)",
		"libEGL.so.1()(64bit)",
		"libX11.so.6()(64bit)",
		"libXext.so.6()(64bit)",
		"libXi.so.6()(64bit)",
		"libXrender.so.1()(64bit)",
		"libXtst.so.6()(64bit)",
		"libfontconfig.so.1()(64bit)",
		"libasound.so.2()(64bit)",
	)
// jpackage's resource directory for the Linux installers: the templates, and the tarball's desktop entry with what an
// install knows and an unpacked archive does not.  jpackage fills in the launcher's and the icon's absolute paths
// (APPLICATION_LAUNCHER, APPLICATION_ICON, placeholders it replaces anywhere in the file, comments included), so
// TryExec, which looks the launcher up on the PATH, and the comments, which tell a tarball user how to register the
// entry by hand, go.  A rewrite that stops matching the tarball's entry fails the build instead of installing an entry
// that cannot start the app.
val linuxInstallerResourceDirectory = layout.buildDirectory.dir("compose/tmp/linux/jpackage-resources")
val linuxInstallerResources =
	tasks.register<Sync>("linuxInstallerResources") {
		description = "Assembles jpackage's resource directory for the Linux installers."
		from("packaging/linux")
		from("resources/linux/umamo.desktop") {
			filteringCharset = "UTF-8"
			filter(
				Transformer<String?, String> { line ->
					when {
						line.startsWith("#") || line.startsWith("TryExec=") -> null
						line.startsWith("Exec=umamo ") -> "Exec=APPLICATION_LAUNCHER " + line.removePrefix("Exec=umamo ")
						line == "Icon=umamo" -> "Icon=APPLICATION_ICON"
						else -> line
					}
				},
			)
		}
		into(linuxInstallerResourceDirectory)
		val installedEntry = linuxInstallerResourceDirectory.get().file("umamo.desktop").asFile
		doLast {
			val lines = installedEntry.readLines()
			check("Exec=APPLICATION_LAUNCHER %f" in lines && "Icon=APPLICATION_ICON" in lines) {
				"resources/linux/umamo.desktop no longer has the Exec=umamo %f and Icon=umamo lines the installers' entry is rewritten from"
			}
		}
	}
val isLinuxHost = System.getProperty("os.name").startsWith("Linux")

for (packageType in listOf("deb", "rpm")) {
	val imageDirectory = layout.buildDirectory.dir("compose/binaries/main/app/$packageBaseName").get().asFile
	val destinationDirectory = layout.buildDirectory.dir("compose/binaries/main/$packageType").get().asFile
	val associationFile = layout.buildDirectory.file("compose/tmp/linux/uma-file-association.properties").get().asFile
	// A local copy: a task action that read the script's own property would capture the script object, which the
	// configuration cache cannot store.
	val buildsOnLinux = isLinuxHost
	tasks.register<Exec>("packageLinux" + packageType.replaceFirstChar(Char::uppercaseChar)) {
		group = "compose desktop"
		description = "Builds the Linux .$packageType installer from createDistributable's app image."
		dependsOn("createDistributable", linuxFileAssociation, linuxInstallerResources)
		onlyIf("the Linux installers are built on Linux") { buildsOnLinux }
		inputs.dir(imageDirectory).withPropertyName("appImage")
		inputs.dir(linuxInstallerResourceDirectory).withPropertyName("packagingTemplates")
		inputs.file("icons/umamo.png").withPropertyName("icon")
		inputs.file(associationFile).withPropertyName("fileAssociation")
		inputs.property("installerVersion", installerVersion)
		outputs.dir(destinationDirectory)
		// jpackage will not write over an installer that is already there.
		doFirst {
			destinationDirectory.deleteRecursively()
			destinationDirectory.mkdirs()
		}
		val options =
			mutableListOf(
				"--type" to packageType,
				"--app-image" to imageDirectory.absolutePath,
				"--dest" to destinationDirectory.absolutePath,
				"--name" to "umamo",
				"--app-version" to installerVersion,
				// Without it jpackage puts its own default icon over lib/umamo.png.
				"--icon" to project.file("icons/umamo.png").absolutePath,
				"--vendor" to appVendor,
				"--description" to appDescription,
				"--copyright" to appCopyright,
				"--license-file" to rootProject.file("LICENSE").absolutePath,
				"--about-url" to appAboutUrl,
				"--resource-dir" to linuxInstallerResourceDirectory.get().asFile.absolutePath,
				"--file-associations" to associationFile.absolutePath,
				// Identities: the package name and /opt/umamo, which every later package upgrades in place.
				"--install-dir" to "/opt",
				"--linux-package-name" to "umamo",
				"--linux-deb-maintainer" to "umamo@proton.me",
				"--linux-rpm-license-type" to appLicenseIdentifier,
				"--linux-app-category" to "graphics",
			)

		if (packageType == "rpm") {
			options += "--linux-package-deps" to linuxRpmLibraryRequirements.joinToString(", ")
		}

		val arguments =
			listOf(File(imageJavaHome, "bin/jpackage").absolutePath) +
				options.flatMap { (option, value) -> listOf(option, value) } +
				"--linux-shortcut"
		commandLine(arguments)
	}
}

// External files read directly by packaging tests; declared as Test inputs so edits invalidate UP-TO-DATE.
val filesReadByTests =
	files(
		"resources/linux/umamo-uma.xml",
		"resources/linux/umamo.desktop",
		"packaging/windows/main.wxs",
		"packaging/umamo-signing-key.asc",
		"packaging/macos/entitlements.plist",
		"packaging/linux/umamo.spec",
		"packaging/linux/control",
		"packaging/linux/postinst",
		"packaging/linux/prerm",
		"build.gradle.kts",
		rootProject.file("app/android/src/main/AndroidManifest.xml"),
		rootProject.file("README.md"),
		rootProject.file("gradle.properties"),
		rootProject.file("RELEASING.md"),
		rootProject.file(".github/workflows/release.yml"),
	)
tasks.withType<Test>().configureEach {
	inputs.files(filesReadByTests).withPropertyName("filesReadByTests").withPathSensitivity(PathSensitivity.RELATIVE)
}

// `umamo.testCmo3` opens the local corpus model on `:desktop:run` only (kept out of application.jvmArgs).
// Uses lazy matching because the Compose plugin registers `run` in afterEvaluate, and systemProperty()
// because the plugin's JavaExec.setJvmArgs() replaces jvmArgs.
val runPreviewCmo3Path = rootProject.file("test/corpus/cmo3/EricaTamamo.cmo3").absolutePath
tasks.withType<JavaExec>().matching { execTask -> execTask.name == "run" }
	.configureEach {
		systemProperty("umamo.testCmo3", runPreviewCmo3Path)
	}

// Override the uber jar filename with buildTarget instead of the Compose plugin's host OS token.
// Sets archiveFileName directly because the plugin assigns part-level names in afterEvaluate.
// Keep the order `umamo-<os>-<arch>-<version>.jar` (matched by release tooling).
tasks.withType<Jar>().matching { jarTask -> jarTask.name == "packageUberJarForCurrentOS" }
	.configureEach {
		archiveFileName.set("umamo-$buildTarget-$umamoVersion.jar")
		// What `java -jar` reads from the manifest, beside the Main-Class the plugin adds to the same map.  Without
		// Multi-Release the JVM ignores the version-specific classes of every multi-release jar merged in here -
		// LWJGL's JDK 25 and 27 paths among them.  The other two are the app image launcher's options
		// (application.jvmArgs) in the manifest's spelling, so a jar on JDK 24 or later starts as quietly; JDK 21
		// ignores the attribute it does not know.  A manifest cannot carry a heap size, which is why the jar
		// relaunches itself when it starts with too little (JarRelaunch.kt).  LauncherJvmOptionsTest holds these to
		// the release workflow's check of the built jar.
		manifest.attributes(
			mapOf(
				"Multi-Release" to "true",
				"Add-Exports" to "java.base/jdk.internal.misc",
				"Enable-Native-Access" to "ALL-UNNAMED",
			),
		)
	}