package org.umamo.editor.desktop.packaging

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Verifies that the JVM launch options and uber-jar manifest attributes declared in `build.gradle.kts`
 * match what `.github/workflows/release.yml` checks on packaged builds.
 */
class LauncherJvmOptionsTest {
	/** Gradle runs a module's tests from the module directory, which is what these paths are relative to. */
	private val buildScript = File("build.gradle.kts")
	private val releaseWorkflow = File("../../.github/workflows/release.yml")

	/** Launcher JVM options in `=` form so each occupies one line in `umamo.cfg`. */
	private val launcherOptions =
		listOf(
			"--enable-native-access=ALL-UNNAMED",
			"--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
		)

	/** Manifest attributes required on the uber jar. */
	private val manifestAttributes =
		listOf(
			"Multi-Release" to "true",
			"Add-Exports" to "java.base/jdk.internal.misc",
			"Enable-Native-Access" to "ALL-UNNAMED",
		)

	@Test
	fun theLauncherCarriesEachOption() {
		val script = buildScript.readText()

		for (option in launcherOptions) {
			assertTrue(script.contains("jvmArgs.add(\"$option\")"), "the installed launcher starts with $option")
		}
	}

	@Test
	fun theReleaseChecksEachOptionInThePackagedCfg() {
		val workflow = releaseWorkflow.readText()

		for (option in launcherOptions) {
			assertTrue(workflow.contains("java-options=$option"), "the release workflow checks umamo.cfg for $option")
		}
	}

	@Test
	fun theUberJarsManifestCarriesEachAttribute() {
		val script = buildScript.readText()

		for ((attribute, value) in manifestAttributes) {
			assertTrue(script.contains("\"$attribute\" to \"$value\""), "the uber jar's manifest carries $attribute: $value")
		}
	}

	@Test
	fun theReleaseChecksEachAttributeInTheBuiltJar() {
		val workflow = releaseWorkflow.readText()

		for ((attribute, value) in manifestAttributes) {
			assertTrue(workflow.contains("'$attribute: $value'"), "the release workflow checks the uber jar for $attribute: $value")
		}
	}
}