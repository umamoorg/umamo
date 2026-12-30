// :format — Cubism file family + art I/O.  KMP library shared by desktop (JVM) and Android.

plugins {
	alias(libs.plugins.kotlinMultiplatform)
	alias(libs.plugins.androidKmpLibrary)
	alias(libs.plugins.kotlinSerialization)
	// Generates the typed CLIP database from module/format/src/commonMain/sqldelight/*.sq.
	alias(libs.plugins.sqldelight)
	// Umamo's own conventions (gradle/build-logic): the shared jvmAndroidMain source-set group, the
	// iosArm64 → `check` wiring, and the corpus/-D forwarding configured by `umamoTestCorpus` below.
	id("umamo.kmp-jvmandroid")
	id("umamo.kmp-ios-gate")
	id("umamo.test-corpus")
}

kotlin {
	// One toolchain for every target.  Pinned to JDK 21 (LTS) — the build JVM and the
	// bytecode level.  `jvmToolchain` replaces hand-set sourceCompatibility/targetCompatibility.
	jvmToolchain(21)

	// Do not re-add `-Xexpect-actual-classes`: the only remaining expect is the top-level fun `useClipDatabase`.

	// `jvmAndroidMain` hosts the CMO3 codec (JDOM + Kotlin-reflection XML serializer, see docs/format/CMO3.md).
	// commonMain purity is compiler-enforced here by the iosArm64() target below.

	jvm()

	// Compile-only non-JVM target (wired into `check` by `umamo.kmp-ios-gate`) to enforce commonMain
	// purity and Apple dependency availability on Linux CI without Xcode.
	iosArm64()

	// New AGP KMP-aware Android target, declared inside `kotlin {}` (not a separate
	// `com.android.library` module). namespace = R class package root.
	android {
		namespace = "org.umamo.format"
		compileSdk = libs.versions.android.compileSdk.get().toInt()
		minSdk = libs.versions.android.minSdk.get().toInt()
	}

	sourceSets {
		// The `umamo.kmp-jvmandroid` convention plugin creates this group and wires androidMain onto it;
		// it is not a well-known source-set name, so it has no generated accessor and is looked up here.
		val jvmAndroidMain = getByName("jvmAndroidMain")
		val androidMain = getByName("androidMain")

		commonMain.dependencies {
			// `api`, not `implementation`: the UMA entry schemas (`uma/puppet/`) are public @Serializable
			// classes whose generated companions return KSerializer, so the library is part of this
			// module's public surface.
			api(libs.kotlinxSerializationJson)
			// :geometry: the alpha contour simplifier is its Douglas-Peucker.  `implementation`, not
			// `api`: no :geometry type appears in :format's public surface.
			implementation(project(":geometry"))
			// okio: DEFLATE (its zlibMain source set reaches every target we build, iosArm64 included)
			// and Buffer, the growable byte sink the codecs assemble output into.  `implementation`,
			// not `api`: no okio type appears in :format's public surface.
			implementation(libs.okio)
			// kotlinx-datetime: the local wall clock CaffZip stamps into the CAFF zip timestamp, to
			// match what the official editor writes.  The stdlib's common Clock has no time zone and a
			// DOS timestamp is local, so this closes the gap without an expect/actual.
			implementation(libs.kotlinxDatetime)
		}

		// Shared by desktop JVM + Android: the CMO3 CAFF/XML codec.  JDOM lives here (not jvmMain)
		// because the editor's XML serializer must round-trip on both targets — AGENTS.md keeps
		// CMO3 read/write available on Android.  JDOM 1.x works on Android via the platform's JAXP.
		jvmAndroidMain.dependencies {
			implementation(libs.jdom)
			// The CMO3 serializer is reflection-driven (declaredMemberProperties, findAnnotation,
			// javaField) — those kotlin.reflect.full/.jvm extensions live in kotlin-reflect, not
			// the stdlib.  Available on Android too, so it stays in the shared source set.
			implementation(kotlin("reflect"))
		}
		jvmMain {
			dependencies {
				// Driver for CLIP's embedded SQLite database.
				implementation(libs.sqldelightSqliteDriver)
			}
		}
		androidMain.dependencies {
			// Driver for CLIP's embedded SQLite database.
			implementation(libs.sqldelightAndroidDriver)
		}
		// nativeMain, not iosArm64Main: the default hierarchy makes it the parent of appleMain, so the
		// actual here already covers any further Apple target (a simulator, say) without moving.
		nativeMain.dependencies {
			// Driver for CLIP's embedded SQLite database (SQLiter under the hood).
			implementation(libs.sqldelightNativeDriver)
			// The native actual writes the extracted database to a temp file; okio is the only
			// filesystem the common source sets have.
			implementation(libs.okio)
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
				// The synthetic CLIP fixture (ClipSyntheticReaderTest) drives the JDBC driver directly
				// to generate its database.  jvmMain already carries the driver, but the test's use is
				// its own - declared here so it survives the driver ever moving out of jvmMain.
				implementation(libs.sqldelightSqliteDriver)
			}
		}
	}
}

// Generates a typed ClipDatabase from src/commonMain/sqldelight/.../Clip.sq using SQLDelight.
sqldelight {
	databases {
		create("ClipDatabase") {
			packageName.set("org.umamo.format.clip.db")
		}
	}
}

// Corpus wiring for sample-gated tests (`umamo.test-corpus`).  Explicit `-D` wins, else the local
// golden corpus is used, else tests self-skip.  Art readers also auto-discover test/corpus, so their
// entries exist for `-D` overrides.
umamoTestCorpus {
	maxHeap("4g")
	sample(
		"cmo3.sample",
		// Used by AllVersionsGateTest.
		"cmo3.probe",
		// Used by MOC3 decode, lowering, bake, and probe gates.
		"moc3.samples",
		"kra.sample",
		"clip.sample",
		"psd.sample",
		"png.sample",
		"tiff.sample",
		"webp.sample",
		"jpeg.sample",
		// ModelGenerator input set (defaults to the whole cmo3/ corpus).
		"cmo3.gensample",
		// Cmo3ResaveDumpTest input list (explicit-only so resave dumps do not flood build/).
		"cmo3.resave",
	)
	// ModelGenerator's boolean switch (uses `flag` to skip the file-existence check).
	flag("cmo3.generate")
}