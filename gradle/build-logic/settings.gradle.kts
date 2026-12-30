// Settings for the build-logic included build, pulled in by the root settings via
// `pluginManagement { includeBuild("gradle/build-logic") }`.  As a separate build, it re-declares
// repositories and points at the root version catalog explicitly.

rootProject.name = "build-logic"

dependencyResolutionManagement {
	repositories {
		mavenCentral()
		// The Kotlin Gradle Plugin publishes to both; the portal is what resolves plugin markers.
		gradlePluginPortal()
	}

	// Explicit path because Gradle resolves default catalog discovery relative to gradle/build-logic.
	versionCatalogs {
		create("libs") {
			from(files("../libs.versions.toml"))
		}
	}
}