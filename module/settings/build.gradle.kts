// :settings — JSON settings engine over :storage (bundled defaults overlaid with user overrides).

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKmpLibrary)
	alias(libs.plugins.kotlinSerialization)
}

kotlin {
	jvmToolchain(21)

	jvm()

	android {
		namespace = "org.umamo.settings"
		compileSdk = libs.versions.android.compileSdk.get().toInt()
		minSdk = libs.versions.android.minSdk.get().toInt()
	}

	sourceSets {
		commonMain {
			dependencies {
				// Exposed in the Settings public surface.
				api(project(":storage"))
				api(libs.kotlinxSerializationJson)
				implementation(libs.kotlinxCoroutinesCore)
			}
		}
		commonTest {
			dependencies {
				implementation(kotlin("test"))
				// In-memory FileSystem for disk-free settings tests.
				implementation(libs.okio.fakefilesystem)
				// For runTest in change-event Flow tests.
				implementation(libs.kotlinxCoroutinesTest)
			}
		}
	}
}