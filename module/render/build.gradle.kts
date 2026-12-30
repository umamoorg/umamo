// :render — CPU deformation eval, backend-neutral PuppetRenderer, and morph-blend shaders over
// RenderDevice.  Only device implementations live outside commonMain (GlRenderDevice in jvmMain;
// GLES/Metal stubs in androidMain/iosMain).  Zero expect/actual.

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKmpLibrary)
	// Convention plugins: iosArm64 compile gate and corpus/-D forwarding (no jvmAndroidMain here).
	id("umamo.kmp-ios-gate")
	id("umamo.test-corpus")
}

// LWJGL natives for the build target (default: host; -Pumamo.target=<os>-<arch> cross-resolves).
// Shared with :desktop via gradle/build-target.gradle.kts.  Desktop only; Android uses GLES.
apply(from = rootProject.file("gradle/build-target.gradle.kts"))
val lwjglNatives = extra["umamoLwjglNatives"] as String

kotlin {
	jvmToolchain(21)

	jvm()

	// iPadOS target (klib only, no Xcode linker).  Enforces commonMain purity via umamo.kmp-ios-gate.
	iosArm64()

	android {
		namespace = "org.umamo.render"
		compileSdk = libs.versions.android.compileSdk.get().toInt()
		minSdk = libs.versions.android.minSdk.get().toInt()
	}

	sourceSets {
		commonMain {
			dependencies {
				// Exposed via `api` because :runtime types appear in the public eval/render surface.
				api(project(":runtime"))
				// Exposed via `api` because :format types (RasterImage, PngCodec, CMO3/MOC3 graph nodes)
				// appear in the public RenderDevice and adapter signatures.
				api(project(":format"))
			}
		}
		jvmMain {
			dependencies {
				// BOM aligns every LWJGL module to one version; the `::classifier` (empty
				// version) coordinate inherits that version while adding the host natives.
				implementation(project.dependencies.platform(libs.lwjgl.bom))
				implementation(libs.lwjgl.core)
				implementation(libs.lwjgl.opengl)
				runtimeOnly("org.lwjgl:lwjgl::$lwjglNatives")
				runtimeOnly("org.lwjgl:lwjgl-opengl::$lwjglNatives")
			}
		}
		commonTest {
			dependencies {
				implementation(kotlin("test"))
			}
		}
		jvmTest {
			dependencies {
				// skipTest and requireSample: a gated test that cannot run ends as SKIPPED.
				implementation(project(":testkit"))
				// The oracle/parity tests ingest corpus models through :interop's Cmo3Import/Moc3Import.
				implementation(project(":interop"))
				// Headless GL (GLFW hidden window) for the GPU-vs-CPU transform-feedback validation test.
				// `implementation` here (not inherited from jvmMain's `implementation`) so the test sources
				// compile against the GL/GLFW bindings; natives are pulled for the host.
				implementation(project.dependencies.platform(libs.lwjgl.bom))
				implementation(libs.lwjgl.core)
				implementation(libs.lwjgl.opengl)
				implementation(libs.lwjgl.glfw)
				runtimeOnly("org.lwjgl:lwjgl::$lwjglNatives")
				runtimeOnly("org.lwjgl:lwjgl-opengl::$lwjglNatives")
				runtimeOnly("org.lwjgl:lwjgl-glfw::$lwjglNatives")
			}
		}
	}
}

// Corpus and oracle paths forwarded via `umamo.test-corpus`.
// `cmo3.sample`, `cmo3.probe`, and `moc3.samples` have corpus defaults in build-logic so the deform
// and corpus tests run automatically when test/corpus is present, and skip when it is absent (CI).
// `umamo.requireGl` turns a missing-GL skip into a failure on CI.
umamoTestCorpus {
	maxHeap("4g")
	sample("cmo3.sample", "cmo3.probe", "moc3.sample", "moc3.samples", "moc3.perfSample", "relive.dumpModel", "relive.coreLib")
	flag("umamo.requireGl")
}