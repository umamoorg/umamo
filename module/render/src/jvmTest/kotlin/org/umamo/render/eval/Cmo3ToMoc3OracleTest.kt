package org.umamo.render.eval

import org.junit.Assume
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.interop.cmo3.import.Cmo3Import
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.testkit.requireSample
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * End-to-end oracle test comparing Umamo's CMO3-to-MOC3 export against the official Cubism Editor's
 * bake by running both through the official core.
 *
 * Requires every baked drawable to load with matching vertex count and opacity, and requires the
 * fraction of drawables matching geometry tolerance to stay at or above [GEOMETRY_FLOOR].
 * Gated on `relive.dumpModel`, `relive.coreLib`, `cmo3.probe`, and `moc3.samples`.
 */
class Cmo3ToMoc3OracleTest {
	@Test
	fun exportedProjectsEvaluateLikeTheEditorsBake() {
		val dumpModel = requireSample("relive.dumpModel")
		val coreLib = requireSample("relive.coreLib")
		val twins = corpusTwins()
		Assume.assumeTrue("[oracle] no cmo3/moc3 twins", twins.isNotEmpty())

		val outputDir = File("build/cmo3-to-moc3").apply { mkdirs() }
		val failures = ArrayList<String>()
		var comparedModels = 0
		var comparedDrawables = 0
		var geometryMatches = 0
		val perModel = ArrayList<String>()

		for ((name, cmo3File, moc3File) in twins) {
			val baked = Moc3.decode(MocCodec.read(moc3File.readBytes()))
			val root = Cmo3.read(cmo3File).root as? CModelSource ?: continue
			val puppet = Cmo3Import.fromModelSource(root)
			val (bytes, _) =
				runCatching { Moc3Export.write(puppet, baked.version) }.getOrElse { failure ->
					failures.add("$name: the CMO3 would not lower to a moc ($failure)")

					continue
				}
			val exportedFile = File(outputDir, "$name.moc3").apply { writeBytes(bytes) }

			val bakedDump = runOracleDump(dumpModel, coreLib, moc3File, emptyMap())
			val ourDump = runOracleDump(dumpModel, coreLib, exportedFile, emptyMap())
			// Skip twin pairs baked from different revisions of the same project.
			val shared = bakedDump.entries.keys.intersect(ourDump.entries.keys)

			if (shared.size < bakedDump.entries.size * 9 / 10) {
				continue
			}

			comparedModels++
			var modelCompared = 0
			var modelMatches = 0

			for (drawableId in shared) {
				val expected = bakedDump.entries.getValue(drawableId)
				val actual = ourDump.entries.getValue(drawableId)

				if (oracleNeverEvaluated(expected)) {
					continue
				}

				comparedDrawables++

				if (expected.vtx != actual.vtx) {
					failures.add("$name $drawableId: ${expected.vtx} vertices in the bake, ${actual.vtx} in ours")

					continue
				}

				// Opacity is independent of coordinate derivation, so compare directly.
				if (!oracleCloseEnough(expected.opacity.toDouble(), actual.opacity.toDouble())) {
					failures.add("$name $drawableId op: ${expected.opacity} vs ${actual.opacity}")
				}

				modelCompared++

				if (oracleCloseEnough(expected.vposH, actual.vposH)) {
					geometryMatches++
					modelMatches++
				}
			}

			if (modelCompared > 0 && modelMatches < modelCompared) {
				// Track per-model match ratios to distinguish spread-out authoring skew from a single outlier.
				perModel.add("$name $modelMatches/$modelCompared")
			}
		}

		assertTrue(comparedModels > 0, "no twin pair could be compared")
		val geometryRatio = if (comparedDrawables == 0) 0.0 else geometryMatches.toDouble() / comparedDrawables
		println(
			"[cross-oracle] $comparedModels twins, $comparedDrawables drawables compared, " +
				"$geometryMatches within the oracle's geometry tolerance " +
				"(${(geometryRatio * 100).toInt()}%), ${failures.size} failures" +
				(if (perModel.isEmpty()) "" else "; below par: $perModel"),
		)
		assertTrue(failures.isEmpty(), "exported projects do not evaluate like the bake:\n" + failures.take(15).joinToString("\n"))
		assertTrue(
			geometryRatio >= GEOMETRY_FLOOR,
			"only ${(geometryRatio * 100).toInt()}% of drawables land on the bake's geometry, floor is " +
				"${(GEOMETRY_FLOOR * 100).toInt()}% - a lowering regression looks exactly like this",
		)
	}

	private companion object {
		/**
		 * Minimum share of drawables whose evaluated geometry matches the editor's bake (measured at
		 * 89% across 1046 drawables in 21 twins due to authoring skew).
		 */
		const val GEOMETRY_FLOOR: Double = 0.85
	}
}