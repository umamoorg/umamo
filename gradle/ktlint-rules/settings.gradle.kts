// Settings for the ktlint-rules included build (Umamo's custom ktlint rule set).
// Included as a regular build so `org.umamo:ktlint-rules` substitutes to this project's jar.

rootProject.name = "ktlint-rules"

dependencyResolutionManagement {
	repositories {
		mavenCentral()
	}

	versionCatalogs {
		create("libs") {
			from(files("../libs.versions.toml"))
		}
	}
}

pluginManagement {
	repositories {
		mavenCentral()
		gradlePluginPortal()
	}
}