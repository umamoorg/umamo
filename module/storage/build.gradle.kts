// :storage — multiplatform config/data directories, okio file IO, logging, and native file dialogs.

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKmpLibrary)
}

kotlin {
	jvmToolchain(21)

	jvm()

	android {
		namespace = "org.umamo.storage"
		compileSdk = libs.versions.android.compileSdk.get().toInt()
		minSdk = libs.versions.android.minSdk.get().toInt()
	}

	sourceSets {
		commonMain {
			dependencies {
				// okio's Path and FileSystem appear in AppStorage's public surface.
				api(libs.okio)
				// FileKit's PlatformFile is FilePicker's return type, and apps call FileKit.init.
				api(libs.filekitDialogs)
				// UmamoLog exposes StateFlow in its public surface.
				api(libs.kotlinxCoroutinesCore)
				// Session log file lock; synchronous writes keep crash output on disk before exit.
				implementation(libs.atomicfu)
			}
		}
		commonTest {
			dependencies {
				implementation(kotlin("test"))
				// In-memory FileSystem for disk-free OkioAppStorage tests.
				implementation(libs.okio.fakefilesystem)
				// For runTest in the session log concurrent-writer test.
				implementation(libs.kotlinxCoroutinesTest)
			}
		}
	}
}