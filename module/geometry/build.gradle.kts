// :geometry — pure vector geometry with zero project dependencies: Shewchuk's robust orient2d /
// incircle predicates, the Delaunay triangulation the auto-mesh is built on, and the weights a mesh's
// vertices take from line segments near them.  It knows no pixels, puppets, or formats; :format (the
// alpha contour simplifier), :interop (the mesher), and :edit (mesh tools and bone binding) consume it.

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKmpLibrary)
	// Wires the iosArm64 compiles into `check` (a device target has no runnable test task of its own).
	id("umamo.kmp-ios-gate")
}

kotlin {
	jvmToolchain(21)

	jvm()

	// iPadOS ship target: enforces commonMain purity at compile time (klib only, no Xcode linker).
	// Wired into `check` by `umamo.kmp-ios-gate`.
	iosArm64()

	// Runs commonTest under Kotlin/Native so non-fused multiply-add rounding for the exact
	// predicates is verified on a native target, not only on the JVM.
	linuxX64()

	android {
		namespace = "org.umamo.geometry"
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