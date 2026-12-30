package org.umamo.render.eval

import org.junit.Assume
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Reference-free MOC3 export oracle test: imports each corpus model, exports it without a reference
 * container, and runs both files through the official core to compare evaluated drawables and
 * offscreens.
 *
 * Scoped to v1-v6.  Gated on `relive.dumpModel`, `relive.coreLib`, and `moc3.samples`.
 */
class Moc3ExportOracleTest {
	/** The MOC3 versions covered by export. */
	private val supportedVersions = setOf(1, 2, 3, 4, 5, 6)

	@Test
	fun exportedFilesEvaluateLikeTheirSources() {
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

		val outputDir = File("build/moc3-export").apply { mkdirs() }
		val mismatches = ArrayList<String>()
		var exported = 0
		var comparedDrawables = 0
		var comparedOffscreens = 0

		for (mocFile in samples) {
			val source = runCatching { Moc3.decode(MocCodec.read(mocFile.readBytes())) }.getOrNull() ?: continue

			if (source.version.byteValue !in supportedVersions) {
				continue
			}

			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)
			val (bytes, report) = Moc3Export.write(puppet, source.version)
			val exportedFile = File(outputDir, mocFile.name).apply { writeBytes(bytes) }
			exported++
			println("[export-oracle] ${mocFile.name}: ${bytes.size} bytes, ${report.notices.size} notices")

			// Default pose exercises static sections and grid blending at each parameter's default.
			val sourceDump = runOracleDump(dumpModel, coreLib, mocFile, emptyMap())
			val exportedDump = runOracleDump(dumpModel, coreLib, exportedFile, emptyMap())

			for ((drawableId, expected) in sourceDump.entries) {
				val actual = exportedDump.entries[drawableId]

				if (actual == null) {
					mismatches.add("${mocFile.name}: $drawableId missing from the exported file")

					continue
				}

				if (oracleNeverEvaluated(expected)) {
					continue
				}

				comparedDrawables++

				if (!oracleCloseEnough(expected.vposH, actual.vposH)) {
					mismatches.add("${mocFile.name} $drawableId vposH: ${expected.vposH} vs ${actual.vposH}")
				}

				if (!oracleCloseEnough(expected.vuvH, actual.vuvH)) {
					mismatches.add("${mocFile.name} $drawableId vuvH: ${expected.vuvH} vs ${actual.vuvH}")
				}

				if (!oracleCloseEnough(expected.opacity.toDouble(), actual.opacity.toDouble())) {
					mismatches.add("${mocFile.name} $drawableId op: ${expected.opacity} vs ${actual.opacity}")
				}

				compareOracleChannel(mismatches, mocFile.name, drawableId, "mul", expected.multiplyRgba, actual.multiplyRgba)
				compareOracleChannel(mismatches, mocFile.name, drawableId, "scr", expected.screenRgba, actual.screenRgba)
			}

			// Resolve positional indices to ids before comparing MOC3 v6 offscreens because export reorders objects.
			val expectedOffscreens = sourceDump.offscreens.associateBy { sourceDump.partIds.getOrNull(it.ownerPartIndex) }
			val actualOffscreens =
				exportedDump.offscreens.associateBy { exportedDump.partIds.getOrNull(it.ownerPartIndex) }

			for (ownerId in expectedOffscreens.keys - actualOffscreens.keys) {
				mismatches.add("${mocFile.name}: offscreen owned by $ownerId missing from the exported file")
			}

			for (ownerId in actualOffscreens.keys - expectedOffscreens.keys) {
				mismatches.add("${mocFile.name}: exported an offscreen owned by $ownerId that the source has not")
			}

			for ((ownerId, expected) in expectedOffscreens) {
				val actual = actualOffscreens[ownerId] ?: continue
				comparedOffscreens++
				val subject = "offscreen($ownerId)"
				compareOffscreenStructure(mismatches, mocFile.name, ownerId, expected, actual, sourceDump, exportedDump)

				if (!oracleCloseEnough(expected.opacity.toDouble(), actual.opacity.toDouble())) {
					mismatches.add("${mocFile.name} $subject op: ${expected.opacity} vs ${actual.opacity}")
				}

				compareOracleChannel(mismatches, mocFile.name, subject, "mul", expected.multiplyRgba, actual.multiplyRgba)
				compareOracleChannel(mismatches, mocFile.name, subject, "scr", expected.screenRgba, actual.screenRgba)
			}
		}

		assertTrue(exported > 0, "no corpus model in the export's supported versions")
		println(
			"[export-oracle] $exported models exported and re-evaluated, $comparedDrawables drawables and " +
				"$comparedOffscreens offscreens compared, " +
				"${mismatches.size} mismatches",
		)
		assertTrue(
			mismatches.isEmpty(),
			"exported files do not evaluate like their sources:\n" + mismatches.take(20).joinToString("\n"),
		)
	}

	/**
	 * Compares an offscreen's static fields - blend, flags, and the clip set by drawable id.
	 *
	 * @param ArrayList       mismatches   The shared collector.
	 * @param String          fileName     The model being compared.
	 * @param String?         ownerId      The owner part id.
	 * @param OracleOffscreen expected     The source file's offscreen.
	 * @param OracleOffscreen actual       The exported file's offscreen.
	 * @param OracleDump      sourceDump   The source dump, for its drawable ids.
	 * @param OracleDump      exportedDump The exported dump, for its drawable ids.
	 */
	private fun compareOffscreenStructure(
		mismatches: ArrayList<String>,
		fileName: String,
		ownerId: String?,
		expected: OracleOffscreen,
		actual: OracleOffscreen,
		sourceDump: OracleDump,
		exportedDump: OracleDump,
	) {
		val subject = "offscreen($ownerId)"

		if (expected.blendMode != actual.blendMode) {
			mismatches.add("$fileName $subject blend: ${expected.blendMode} vs ${actual.blendMode}")
		}

		if (expected.constantFlags != actual.constantFlags) {
			mismatches.add("$fileName $subject cflag: ${expected.constantFlags} vs ${actual.constantFlags}")
		}

		val expectedMasks = expected.maskIndices.mapNotNull { sourceDump.drawableIds.getOrNull(it) }
		val actualMasks = actual.maskIndices.mapNotNull { exportedDump.drawableIds.getOrNull(it) }

		// Compare clip masks as sets because export emits them in runtime model order.
		if (expectedMasks.toSet() != actualMasks.toSet()) {
			mismatches.add("$fileName $subject masks: $expectedMasks vs $actualMasks")
		}
	}
}