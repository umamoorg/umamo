// :interop — format↔runtime conversion (CMO3/MOC3 ingest, CMO3 reconcile export, MOC3 lowering,
// model diff, and RuntimeTarget↔version mapping).  Depends on :format and :runtime so neither
// references the other.

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKmpLibrary)
	// Shared jvmAndroidMain group, iosArm64 check wiring, and corpus/-D property forwarding.
	id("umamo.kmp-jvmandroid")
	id("umamo.kmp-ios-gate")
	id("umamo.test-corpus")
}

kotlin {
	jvmToolchain(21)

	// Cmo3Export mutates :format's JDOM-backed Cmo3Model graph, which lives in jvmAndroidMain.

	jvm()

	// Compile-check commonMain conversions against iOS (klib only; umamo.kmp-ios-gate wires check).
	iosArm64()

	android {
		namespace = "org.umamo.interop"
		compileSdk = libs.versions.android.compileSdk.get().toInt()
		minSdk = libs.versions.android.minSdk.get().toInt()
	}

	sourceSets {
		commonMain {
			dependencies {
				// Exposed transitively because conversion signatures reference :format and :runtime types.
				api(project(":format"))
				api(project(":runtime"))
				// `api` as well: the art mesher (art/mesh) returns :geometry's PlanarTriangleMesh.
				api(project(":geometry"))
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
				// The skeleton gate compares emitted XML structure against the corpus blank; JDOM is
				// :format's own (implementation-scoped) backend, so the test declares it directly.
				implementation(libs.jdom)
				// Test-only: mirrors the app loader normalizing rest meshes through :render's evaluator.
				implementation(project(":render"))
			}
		}
	}
}

// Corpus wiring for the gated tests (the `umamo.test-corpus` convention plugin):
// `./gradlew :interop:jvmTest -Dcmo3.sample=… -Dmoc3.sample=… -Dmoc3.samples=…`.
//
// cmo3.sample and cmo3.probe take the shared corpus defaults, so Cmo3ImportTest's probe loop exercises
// the whole corpus by default when the local (gitignored) corpus is present; moc3.samples points at the
// whole moc3 tree, which CompositeImportTest joins against ingested CMO3s and the MOC3 export/downgrade
// round-trip gates walk in full. moc3.sample (singular, read by Moc3ImportTest's golden-count test) has
// no default and only takes effect when passed as -D.
umamoTestCorpus {
	// modelF (57.8 MB, ~6.5M keyform vertex positions) OOMs at 4g in Cmo3ConversionRoundTripTest
	// while holding both PuppetModel and the synthesized JDOM graph; 8g is required.
	maxHeap("8g")
	sample("cmo3.sample", "cmo3.probe", "moc3.sample", "moc3.samples")
}