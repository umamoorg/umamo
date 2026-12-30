// Settings script: declares plugin repositories, dependency repositories, and subprojects.

rootProject.name = "umamo"

// `pluginManagement` controls plugin resolution. google() is required for the
// Android Gradle Plugin; gradlePluginPortal() for community plugins (ktlint).
pluginManagement {
	// Umamo's own convention plugins (umamo.kmp-jvmandroid, umamo.kmp-ios-gate, umamo.test-corpus),
	// as an included build rather than buildSrc: a buildSrc change invalidates the whole build's
	// configuration cache, which is on for this project (see gradle.properties).
	includeBuild("gradle/build-logic")

	repositories {
		google()
		mavenCentral()
		gradlePluginPortal()
	}
}

// Umamo's ktlint rule set is included as a regular build (outside pluginManagement) so it
// substitutes the `org.umamo:ktlint-rules` coordinate named by each module's ktlintRuleset.
includeBuild("gradle/ktlint-rules")

// Centralizes dependency repositories for all modules so none declare their own.
dependencyResolutionManagement {
	repositories {
		google()
		mavenCentral()
	}
}

// Library modules live under module/, applications under app/.  Gradle paths stay flat
// (for example, ":format") independently of their project directories.

/**
 * Includes a module under a flat Gradle path, with its project directory set apart from that path.
 *
 * @param String path The Gradle path, such as `:format`.
 * @param String dir  The module's directory, relative to the repo root.
 */
fun includeAt(path: String, dir: String) {
	include(path)
	project(path).projectDir = file(dir)
}

includeAt(":format", "module/format")
includeAt(":geometry", "module/geometry")
includeAt(":reimport", "module/reimport")
includeAt(":storage", "module/storage")
includeAt(":settings", "module/settings")
includeAt(":render", "module/render")
includeAt(":runtime", "module/runtime")
includeAt(":interop", "module/interop")
includeAt(":edit", "module/edit")
includeAt(":ui", "module/ui")
includeAt(":testkit", "module/testkit")
includeAt(":desktop", "app/desktop")
includeAt(":android", "app/android")
includeAt(":cli", "app/cli")