package org.umamo.editor.desktop.packaging

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies that `LICENSE` ships inside the app image and that neither the DMG nor the MSI prompts
 * the user to accept it.  DEB and RPM pass `--license-file` only to install copyright metadata.
 */
class ShippedLicenseTest {
	/** Gradle runs a module's tests from the module directory, which is what these paths are relative to. */
	private val buildScript = File("build.gradle.kts")

	@Test
	fun theLicenseShipsInsideTheAppImage() {
		assertTrue(
			"syncTask.name == \"prepareAppResources\" }\n\t.configureEach {\n\t\tfrom(projectLicense)\n\t}" in buildScript.readText(),
			"the app image's resources carry LICENSE",
		)
	}

	@Test
	fun noInstallerAsksForAgreement() {
		assertFalse(
			Regex("""licenseFile\s*(\.set\(|=)""").containsMatchIn(buildScript.readText()),
			"the plugin's licenseFile would put an agreement on the DMG",
		)
	}

	@Test
	fun theMsiShowsNoLicensePage() {
		val script = buildScript.readText()
		val taskStart = script.indexOf("tasks.register<Exec>(\"packageWindowsMsi\") {")
		assertTrue(taskStart >= 0, "packageWindowsMsi is registered where this test looks for it")
		val taskEnd = script.indexOf("commandLine(arguments)", taskStart)
		assertTrue(taskEnd > taskStart, "packageWindowsMsi ends in the commandLine this test reads up to")

		assertFalse(
			Regex(""""--license-file"\s+to""").containsMatchIn(script.substring(taskStart, taskEnd)),
			"--license-file would put an \"I accept\" page in the MSI",
		)
	}
}