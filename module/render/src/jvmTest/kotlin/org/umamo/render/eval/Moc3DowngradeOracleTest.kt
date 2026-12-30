package org.umamo.render.eval

import org.junit.Assume
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.ExportNotice
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.runtime.model.RuntimeFeature
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Exports every corpus model at every lower MOC3 version and verifies each output loads in the
 * official core without losing drawables or retaining stripped features.
 *
 * Gated on `relive.dumpModel`, `relive.coreLib`, and `moc3.samples`.
 */
class Moc3DowngradeOracleTest {
	@Test
	fun everyDowngradeLoadsAndDropsWhatItPromised() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val samples =
			System.getProperty("moc3.samples")
				?.let(::File)
				?.takeIf { it.isDirectory }
				?.walkTopDown()
				?.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
				?.sortedBy { it.name }
				?.toList()
				.orEmpty()
		Assume.assumeTrue("[oracle] absent -Dmoc3.samples", samples.isNotEmpty())

		val outputDir = File("build/moc3-downgrade").apply { mkdirs() }
		val failures = ArrayList<String>()
		var exported = 0

		for (mocFile in samples) {
			val source = runCatching { Moc3.decode(MocCodec.read(mocFile.readBytes())) }.getOrNull() ?: continue
			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)
			// Compare against the source's own drawable set (offscreen-only models evaluate none).
			val sourceDrawables = runOracleDump(dumpModel, coreLib, mocFile, emptyMap()).entries.keys

			for (version in MocVersion.entries) {
				if (version.byteValue >= source.version.byteValue) {
					continue
				}

				val (bytes, report) = Moc3Export.write(puppet, version)
				val exportedFile =
					File(outputDir, "${mocFile.nameWithoutExtension}-v${version.byteValue}.moc3")
						.apply { writeBytes(bytes) }
				exported++
				// runOracleDump fails on a non-zero exit if the core rejects the downgraded file.
				val dump = runOracleDump(dumpModel, coreLib, exportedFile, emptyMap())
				val subject = "${mocFile.name} -> v${version.byteValue}"

				val lostDrawables = sourceDrawables - dump.entries.keys

				if (lostDrawables.isNotEmpty()) {
					failures.add("$subject: ${lostDrawables.size} drawables lost, e.g. ${lostDrawables.take(3)}")
				}

				// Offscreen rendering is moc 6; below it every isolated part is demoted to grouped.
				if (dump.offscreens.isNotEmpty()) {
					failures.add("$subject: ${dump.offscreens.size} offscreens survived the downgrade")
				}

				// Per-object multiply/screen color arrived in moc v4; below v4 colors must evaluate to identity.
				if (version.byteValue < 4) {
					for ((drawableId, entry) in dump.entries) {
						if (oracleNeverEvaluated(entry)) {
							continue
						}

						val tinted =
							entry.multiplyRgba.take(3).any { channel -> channel != 1f } ||
								entry.screenRgba.take(3).any { channel -> channel != 0f }

						if (tinted) {
							failures.add(
								"$subject $drawableId: color survived a pre-4.2 downgrade " +
									"(mul=${entry.multiplyRgba.take(3)} scr=${entry.screenRgba.take(3)})",
							)

							break
						}
					}
				}

				// Ensure a v3.0 downgrade reports stripped features when the model uses them.
				if (version == MocVersion.V30 && report.notices.none { it is ExportNotice.FeatureStripped }) {
					val inUse =
						puppet.parameters.isNotEmpty() &&
							(
								puppet.drawables.any { drawable -> drawable.blendShapes.isNotEmpty() } ||
									puppet.parts.any { part -> part.isIsolated }
							)

					if (inUse) {
						failures.add("$subject: features were stripped but nothing was reported")
					}
				}
			}
		}

		assertTrue(exported > 0, "no corpus model has a version below its own")
		println("[downgrade-oracle] $exported downgraded files loaded, ${failures.size} failures")
		assertTrue(
			failures.isEmpty(),
			"downgraded exports are not clean:\n" + failures.take(20).joinToString("\n"),
		)
	}

	/** A stripped feature is named by the report, and every notice names at least one subject. */
	@Test
	fun strippedFeaturesAreNamedInTheReport() {
		val samples =
			System.getProperty("moc3.samples")
				?.let(::File)
				?.takeIf { it.isDirectory }
				?.walkTopDown()
				?.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
				?.sortedBy { it.name }
				?.toList()
				.orEmpty()
		// Use Assume so an absent corpus skips rather than reporting PASSED.
		Assume.assumeTrue("[oracle] absent -Dmoc3.samples", samples.isNotEmpty())
		val failures = ArrayList<String>()
		val seenFeatures = linkedSetOf<RuntimeFeature>()

		for (mocFile in samples) {
			val source = runCatching { Moc3.decode(MocCodec.read(mocFile.readBytes())) }.getOrNull() ?: continue
			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)
			val report = Moc3Export.toMocDocument(puppet, MocVersion.V30).report

			for (notice in report.notices.filterIsInstance<ExportNotice.FeatureStripped>()) {
				seenFeatures.add(notice.feature)

				if (notice.subjects.isEmpty()) {
					failures.add("${mocFile.name}: ${notice.feature} was reported with no subjects")
				}
			}
		}

		println("[downgrade] features stripped somewhere in the corpus at v1: $seenFeatures")
		assertTrue(seenFeatures.isNotEmpty(), "no corpus model exercised any strip")
		assertTrue(failures.isEmpty(), failures.joinToString("\n"))
	}
}