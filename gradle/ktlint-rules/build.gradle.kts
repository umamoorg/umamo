// Build script for Umamo's ktlint rule set.
//
// The jar runs on the ktlint engine's classpath, so stdlib and rule APIs are compile-only and the
// Kotlin API/language level matches the engine's embedded Kotlin version.

import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
	alias(libs.plugins.kotlinJvm)
}

// Matches the root build's `ktlintRuleset("org.umamo:ktlint-rules")` substitution.
group = "org.umamo"

kotlin {
	jvmToolchain(21)

	compilerOptions {
		// ktlint 1.8.0 embeds Kotlin 2.2.
		apiVersion.set(KotlinVersion.KOTLIN_2_2)
		languageVersion.set(KotlinVersion.KOTLIN_2_2)
	}
}

dependencies {
	compileOnly(kotlin("stdlib"))
	compileOnly(libs.ktlintRuleEngineCore)
	compileOnly(libs.ktlintCliRulesetCore)

	testImplementation(kotlin("test"))
	testImplementation(libs.ktlintRuleEngine)
	testImplementation(libs.ktlintCliRulesetCore)
	testImplementation(libs.ktlintRulesetStandard)
	testRuntimeOnly(libs.slf4jNop)
}

tasks.test {
	useJUnitPlatform()

	// IncludedBuildSourcesLintTest reads these sources as text, so declare them as task inputs.
	inputs
		.files(fileTree("src"), fileTree("../build-logic") { include("src/**", "*.gradle.kts") }, "build.gradle.kts", "settings.gradle.kts", "../../.editorconfig")
		.withPropertyName("lintedSources")
		.withPathSensitivity(PathSensitivity.RELATIVE)

	testLogging {
		events("passed", "skipped", "failed")
		exceptionFormat = TestExceptionFormat.FULL
	}
}