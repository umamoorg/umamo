// :android (app/android) — Android entrypoint (Activity + Compose + GLSurfaceView viewport).
// A plain Android application module (not KMP): it consumes the shared KMP libraries.

plugins {
	// AGP 9+ has built-in Kotlin support; applying org.jetbrains.kotlin.android now errors.
	alias(libs.plugins.androidApplication)
	alias(libs.plugins.composeMultiplatform)
	alias(libs.plugins.composeCompiler)
}

// Resolve the application version from ProjectInfo.kt (see gradle/project-version.gradle.kts) so
// versionName never drifts from what the About dialog shows.
apply(from = rootProject.file("gradle/project-version.gradle.kts"))
val umamoVersion = extra["umamoVersion"] as String

android {
	namespace = "org.umamo.editor.android"
	compileSdk = libs.versions.android.compileSdk.get().toInt()

	defaultConfig {
		// applicationId is the permanent Play identity; it intentionally differs from `namespace`
		// so org.umamo stays a clean umbrella for a future viewer app.
		applicationId = "org.umamo.editor"
		minSdk = libs.versions.android.minSdk.get().toInt()
		targetSdk = libs.versions.android.targetSdk.get().toInt()
		// versionCode is Play's monotonic release counter — bumped by hand on release; it cannot be
		// derived from a semver string.
		versionCode = 1
		versionName = umamoVersion
	}

	buildTypes {
		release {
			isMinifyEnabled = false
		}
	}

	// Match Kotlin's JDK 21 target so AGP does not report an inconsistent JVM target for Java sources.
	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_21
		targetCompatibility = JavaVersion.VERSION_21
	}
}

kotlin {
	jvmToolchain(21)
}

dependencies {
	implementation(project(":ui"))
	implementation(project(":runtime"))
	// Editing core (EditorSession / Selection); declared directly for parity with :runtime and :render.
	implementation(project(":edit"))
	implementation(project(":render"))
	// Storage dirs and FileKit (api-exposed by :storage), initialized in MainActivity.
	implementation(project(":storage"))
	// :ui depends on :settings via implementation, so MainActivity needs it directly for Settings access.
	implementation(project(":settings"))

	// setContent { } lives in androidx.activity.compose.
	implementation(libs.androidx.activity.compose)
	// Direct Compose Multiplatform coordinates (the old `compose.*` aliases were deprecated in CMP 1.10/1.11).
	implementation(libs.compose.runtime)
	implementation(libs.compose.foundation)
	implementation(libs.compose.ui)
}