// :runtime — immutable PuppetModel, typed ids, keyform grid algebra, and sampling eval.
// Zero format knowledge; CMO3/MOC3 conversion lives in :interop, and deformation eval lives in :render.

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKmpLibrary)
	// Wires the iosArm64 compiles into `check` (a device target has no runnable test task of its own).
	id("umamo.kmp-ios-gate")
}

kotlin {
	jvmToolchain(21)

	jvm()

	// Compiles commonMain for iOS (klib only, no Xcode linker) so compiler checks enforce purity and
	// :render can expose :runtime in its iOS target.
	iosArm64()

	android {
		namespace = "org.umamo.runtime"
		compileSdk = libs.versions.android.compileSdk.get().toInt()
		minSdk = libs.versions.android.minSdk.get().toInt()
	}

	sourceSets {
		commonTest {
			dependencies {
				implementation(kotlin("test"))
			}
		}
	}
}