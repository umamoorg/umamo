package org.umamo.render.eval

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.testkit.requireSample
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every corpus model exports at every version ABOVE its own, and each file passes the runtime's
 * consistency check and evaluates like its source.
 *
 * With `Moc3ExportOracleTest` (each model at its own version) and `Moc3DowngradeOracleTest` (every
 * version below), this completes the version matrix.  An upgrade is the path a document with no
 * runtime target takes, since it bakes at the newest version, and it writes shapes no corpus file
 * has: color tables on a model with neither blend shapes nor offscreens, or a v6 table set on a model
 * with no offscreen.
 *
 * Nothing is stripped going up, so the evaluated result has to match the source drawable for drawable.
 *
 * Gated on `relive.dumpModel` + `relive.coreLib` + `moc3.samples`.
 */
class Moc3UpgradeOracleTest {
	/**
	 * Upgrades the runtime's consistency check rejects, by `<file> -> <version>`.
	 *
	 * Both carry a part with more than one keyform that owns no offscreen: LimeBirb's parameter-driven
	 * part draw orders, modelC's part blend shape.  On MOC3 v6 the check rejects such a part however its
	 * values are set, while the same file at v5 passes.  Every multi-keyform part in the corpus's v6
	 * files owns an offscreen, so what the editor writes for one that does not is unknown.  These are
	 * still evaluated, and the test fails when one starts passing so its entry is removed.
	 */
	private val knownConsistencyRejections = setOf("LimeBirb.moc3 -> V53", "modelC.moc3 -> V53")

	@Test
	fun upgradedFilesPassTheConsistencyCheckAndEvaluateLikeTheirSources() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val samples = corpusMocs()

		if (samples.isEmpty()) {
			skipTest("absent -Dmoc3.samples")
		}

		val outputDir = File("build/moc3-upgrade").apply { mkdirs() }
		val mismatches = ArrayList<String>()
		val exercisedRejections = HashSet<String>()
		val stillRejected = HashSet<String>()
		var exported = 0
		var comparedDrawables = 0

		for (mocFile in samples) {
			val source = Moc3.decode(MocCodec.read(mocFile.readBytes()))
			val newerVersions = MocVersion.entries.filter { version -> version.byteValue > source.version.byteValue }

			if (newerVersions.isEmpty()) {
				continue
			}

			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)
			val sourceDump = runOracleDump(dumpModel, coreLib, mocFile, emptyMap())

			for (version in newerVersions) {
				val label = "${mocFile.name} -> ${version.name}"
				val (bytes, _) = Moc3Export.write(puppet, version)
				val exportedFile = File(outputDir, "${mocFile.nameWithoutExtension}-${version.name}.moc3").apply { writeBytes(bytes) }
				val knownRejection = label in knownConsistencyRejections
				exported++

				if (knownRejection) {
					exercisedRejections.add(label)

					if (!runOracleConsistencyCheck(dumpModel, coreLib, exportedFile)) {
						stillRejected.add(label)
					}
				}

				val exportedDump = runOracleDump(dumpModel, coreLib, exportedFile, emptyMap(), checkConsistency = !knownRejection)

				for ((drawableId, expected) in sourceDump.entries) {
					val actual = exportedDump.entries[drawableId]

					if (actual == null) {
						mismatches.add("$label: $drawableId missing from the exported file")

						continue
					}

					if (oracleNeverEvaluated(expected)) {
						continue
					}

					comparedDrawables++

					if (!oracleCloseEnough(expected.vposH, actual.vposH)) {
						mismatches.add("$label $drawableId vposH: ${expected.vposH} vs ${actual.vposH}")
					}

					if (!oracleCloseEnough(expected.vuvH, actual.vuvH)) {
						mismatches.add("$label $drawableId vuvH: ${expected.vuvH} vs ${actual.vuvH}")
					}

					if (!oracleCloseEnough(expected.opacity.toDouble(), actual.opacity.toDouble())) {
						mismatches.add("$label $drawableId op: ${expected.opacity} vs ${actual.opacity}")
					}

					compareOracleChannel(mismatches, label, drawableId, "mul", expected.multiplyRgba, actual.multiplyRgba)
					compareOracleChannel(mismatches, label, drawableId, "scr", expected.screenRgba, actual.screenRgba)
				}
			}
		}

		assertTrue(exported > 0, "no corpus model below the newest version")
		println(
			"[upgrade-oracle] $exported upgrades exported and re-evaluated, $comparedDrawables drawables compared, " +
				"${stillRejected.size} known consistency rejections, ${mismatches.size} mismatches",
		)

		// Only the upgrades this run made count: the corpus is local, and an absent model is not a fixed one.
		val fixed = exercisedRejections - stillRejected
		assertTrue(fixed.isEmpty(), "now passing the consistency check, remove from knownConsistencyRejections: $fixed")
		assertTrue(
			mismatches.isEmpty(),
			"upgraded files do not evaluate like their sources:\n" + mismatches.take(20).joinToString("\n"),
		)
	}
}