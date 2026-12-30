// Root build script.  Pins plugin versions via `apply false` so subprojects omit versions.

import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.tasks.KtLintCheckTask
import org.jlleitschuh.gradle.ktlint.tasks.KtLintFormatTask

plugins {
	alias(libs.plugins.kotlinMultiplatform) apply false
	alias(libs.plugins.composeCompiler) apply false
	alias(libs.plugins.composeMultiplatform) apply false
	alias(libs.plugins.androidApplication) apply false
	alias(libs.plugins.androidKmpLibrary) apply false
	alias(libs.plugins.ktlint)
	// The end-of-build verification summary and `verifyChanged` (gradle/build-logic).
	id("umamo.verification")
}

// Apply ktlint and Umamo's custom rules (gradle/ktlint-rules) to every subproject using .editorconfig.
// Read once here because `subprojects {}` has no catalog accessor of its own.
val ktlintEngineVersion = libs.versions.ktlintEngine

ktlint {
	version.set(ktlintEngineVersion)
}

dependencies {
	ktlintRuleset("org.umamo:ktlint-rules")
}

// A format and a check asked for in one invocation run in that order, so the check reports what the
// format could not fix rather than what it was about to.  Ordering only: a check asked for alone still
// runs alone.
allprojects {
	tasks.withType<KtLintCheckTask>().configureEach {
		mustRunAfter(tasks.withType<KtLintFormatTask>())
	}
}

subprojects {
	apply(plugin = "org.jlleitschuh.gradle.ktlint")
	// Compose Multiplatform generates Kotlin under build/generated (JetBrains space-indent style); lint
	// our own sources, not generated output (e.g. the resources `Res` collectors).
	configure<KtlintExtension> {
		version.set(ktlintEngineVersion)

		filter {
			exclude { element -> element.file.path.contains("/generated/") }
		}
	}

	dependencies {
		"ktlintRuleset"("org.umamo:ktlint-rules")
	}

	// Log passed, skipped, and failed tests individually so skipped corpus/GL gates are visible in CI,
	// with FULL exception format to preserve failure messages (standard streams stay off).
	tasks.withType<Test>().configureEach {
		testLogging {
			events("passed", "skipped", "failed")
			exceptionFormat = TestExceptionFormat.FULL
		}
	}
}

// Guards commonMain and commonTest against JVM-only APIs on modules that lack a non-JVM compile gate.
// `:format` (and other modules with `umamo.kmp-ios-gate`) also verify this at compile time via iosArm64().
//
// Rules (checked against code lines, including qualified uses without imports):
//   1. No `java.*` or `javax.*` (use jvmAndroidMain, expect/actual, or okio).
//   2. Explicit `import kotlin.jvm.Jvm*` for `@Jvm*` annotations (not default-imported off-JVM).
//   3. No `kotlin.text.Charsets` (use `encodeToByteArray()`/`decodeToString()` for UTF-8 or BinaryText).
val commonSources =
	fileTree(rootDir) {
		include(
			"module/*/src/commonMain/**/*.kt",
			"module/*/src/commonTest/**/*.kt",
			"app/*/src/commonMain/**/*.kt",
			"app/*/src/commonTest/**/*.kt",
		)
	}

val checkCommonSourcePurity =
	tasks.register("checkCommonSourcePurity") {
		group = "verification"
		description = "Fails if any module's commonMain/commonTest uses a JVM-only API, which would break a future Kotlin/Native target."
		inputs.files(commonSources).withPropertyName("commonSources")
		// A marker output, so a green run stays UP-TO-DATE instead of re-reading every common source
		// file on every `check`.  The task's real product is the failure, not the file.
		val report = layout.buildDirectory.file("reports/commonSourcePurity.txt")
		outputs.file(report).withPropertyName("report")
		val sourceFiles = commonSources
		val repositoryRoot = rootDir
		doLast {
			val jvmImport = Regex("""^import (java|javax)\.""")
			// Qualified use with no import: `catch (_: java.util.zip.DataFormatException)`.  The
			// lookbehind keeps `org.foo.java.Bar` and an identifier ending in "java" from matching.
			val jvmQualifiedUse = Regex("""(?<![A-Za-z0-9_.$])(java|javax)\.[a-z][A-Za-z0-9_]*\.""")
			val jvmAnnotationUse = Regex("""@(Jvm[A-Za-z]+)""")
			val jvmAnnotationImport = Regex("""^import kotlin\.jvm\.(Jvm[A-Za-z]+)""")
			val charsetsUse = Regex("""\bCharsets\.""")
			val violations = mutableListOf<String>()

			for (sourceFile in sourceFiles.files.sortedBy { it.path }) {
				val lines = sourceFile.readLines()
				val relativePath = sourceFile.relativeTo(repositoryRoot).path
				val importedJvmAnnotations =
					lines.mapNotNull { line ->
						jvmAnnotationImport.find(line.trim())?.groupValues?.get(1)
					}.toSet()
				lines.forEachIndexed { lineIndex, line ->
					val trimmed = line.trim()

					if (jvmImport.containsMatchIn(trimmed)) {
						violations += "$relativePath:${lineIndex + 1}: a common source set must not import a JVM-only API -> $trimmed"

						return@forEachIndexed
					}

					// Only flag real code, not prose in comments or docblocks.
					if (!trimmed.startsWith("*") && !trimmed.startsWith("//") && !trimmed.startsWith("/*")) {
						if (jvmQualifiedUse.containsMatchIn(line)) {
							violations +=
								"$relativePath:${lineIndex + 1}: a common source set must not reference a JVM-only API, even fully " +
								"qualified (a qualified use needs no import, so rule 1 alone would miss it) -> $trimmed"
						}

						jvmAnnotationUse.findAll(line).forEach { match ->
							val annotation = match.groupValues[1]

							if (annotation !in importedJvmAnnotations) {
								violations +=
									"$relativePath:${lineIndex + 1}: @$annotation needs an explicit `import kotlin.jvm.$annotation` " +
									"(kotlin.jvm.* is a default import only on JVM targets)"
							}
						}

						if (charsetsUse.containsMatchIn(line)) {
							violations +=
								"$relativePath:${lineIndex + 1}: Charsets is JVM-only (kotlin.text.Charsets); use " +
								"encodeToByteArray()/decodeToString() when the bytes are UTF-8, else " +
								"org.umamo.format.binary.decodeAscii / encodeUtf16Be -> $trimmed"
						}
					}
				}
			}

			if (violations.isNotEmpty()) {
				throw GradleException(
					"common-source purity check failed (${violations.size} violation(s)):\n" +
						violations.joinToString("\n") { "  $it" },
				)
			}

			val reportFile = report.get().asFile
			reportFile.parentFile.mkdirs()
			reportFile.writeText("common-source purity: ${sourceFiles.files.size} file(s) checked, no violations.\n")
		}
	}

// Wire into `check` so the guard runs with the normal verification lifecycle rather than needing to be
// remembered.  Gradle runs the task once however many subprojects depend on it.
//
// The tests of the two included builds ride the same lifecycle: an included build's tests never run under
// the root's `build` on their own, and a rule that silently stopped matching would pass every ktlintCheck.
// The rule set's tests are also the lint of both included builds, which no ktlint task here reads.
val ktlintRuleTests = gradle.includedBuild("ktlint-rules").task(":test")
val buildLogicTests = gradle.includedBuild("build-logic").task(":test")

// The module-graph guard (gradle/module-dependencies.txt) rides it as well.
val checkModuleBoundaries = tasks.named("checkModuleBoundaries")

subprojects {
	tasks.matching { task -> task.name == "check" }.configureEach {
		dependsOn(checkCommonSourcePurity)
		dependsOn(checkModuleBoundaries)
		dependsOn(ktlintRuleTests)
		dependsOn(buildLogicTests)
	}
}