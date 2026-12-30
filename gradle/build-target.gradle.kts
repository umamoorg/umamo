// Shared build-target resolution for modules bundling LWJGL natives (:desktop and :render).
// Resolves `<os>-<arch>` (defaulting to the host; override with -Pumamo.target=<os>-<arch> to
// cross-bundle natives for a portable uber-jar; native installers must still be built on the target OS).
//
// Exposes two extra properties:
//   umamoBuildTarget  — resolved `<os>-<arch>` (e.g. "windows-x64")
//   umamoLwjglNatives — matching LWJGL classifier (e.g. "natives-windows")
//
// Kept in one place so :desktop and :render cannot bundle mismatched natives.

val osName = System.getProperty("os.name").lowercase()
val osArch = System.getProperty("os.arch").lowercase()
val hostOs =
	when {
		osName.contains("linux") -> "linux"
		osName.contains("mac") || osName.contains("darwin") -> "macos"
		else -> "windows"
	}
val hostArch =
	when {
		osArch.contains("aarch64") || osArch.contains("arm64") -> "arm64"
		else -> "x64"
	}
// Skiko/Compose ships no windows-arm64 build; Windows-on-ARM runs the x64 artifact emulated.
val hostTarget =
	if (hostOs == "windows" && hostArch == "arm64") {
		"windows-x64"
	} else {
		"$hostOs-$hostArch"
	}

// `findProperty` reads a Gradle project property (`-Pkey=value` on the command line, or a line in
// gradle.properties); it returns null when unset, so `?:` falls back to the host. The override wins.
val requestedTarget = (findProperty("umamo.target") as String?)?.lowercase()?.trim()
val resolvedTarget = requestedTarget ?: hostTarget

val recognizedTargets = listOf("linux-x64", "linux-arm64", "windows-x64", "macos-x64", "macos-arm64")
require(resolvedTarget in recognizedTargets) {
	"Unknown -Pumamo.target='$resolvedTarget'. Recognized: ${recognizedTargets.joinToString(", ")}."
}
if (requestedTarget != null) {
	logger.lifecycle("[${project.path}] resolving natives for $resolvedTarget (build host is $hostTarget)")
}

// Release packaging sets -Pumamo.requireTargetIsHost=true so a jpackage app image (which jlinks the
// host JDK) fails if -Pumamo.target does not match the build host.
val requireTargetIsHost = (findProperty("umamo.requireTargetIsHost") as String?).toBoolean()
require(!requireTargetIsHost || resolvedTarget == hostTarget) {
	"-Pumamo.requireTargetIsHost=true, but -Pumamo.target='$resolvedTarget' is not the build host " +
		"'$hostTarget'. An app image jlinks the host JDK, so cross-resolving natives here produces " +
		"an artifact that runs nowhere."
}

// LWJGL publishes its per-platform natives under these classifiers (org.lwjgl:lwjgl::natives-windows, …).
val lwjglNativesClassifier =
	when (resolvedTarget) {
		"linux-x64" -> "natives-linux"
		"linux-arm64" -> "natives-linux-arm64"
		"windows-x64" -> "natives-windows"
		"macos-x64" -> "natives-macos"
		"macos-arm64" -> "natives-macos-arm64"
		else -> error("unreachable: resolvedTarget validated above")
	}

// `extra` is Gradle's per-project untyped property bag; the applying module reads these back with
// `extra["umamoBuildTarget"] as String`. This is how an `apply(from =)` script returns values.
extra["umamoBuildTarget"] = resolvedTarget
extra["umamoLwjglNatives"] = lwjglNativesClassifier
