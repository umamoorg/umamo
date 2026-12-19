package org.umamo.interop.skinning

import org.umamo.runtime.keyform.MeshDeltaInterpolator
import org.umamo.runtime.keyform.refinedToUnion
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins that every chain lifts, and that lowering the skin with the stored triangle partition gives back
 * its segments and glue bit for bit.  Two figures ride along, measured and not gated: how often assigning
 * triangles by weight picks the editor's segment, which says whether a skin must store its partition, and
 * whether a chain's keyed offsets refine onto one shared grid.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class SkinningRoundTripProbeTest {
	@Test
	fun loweringALiftedChainGivesItBack() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the skinning round-trip probe")
		}

		val report =
			StringBuilder(
				"## Skinning chains, round trip\n\n" +
					"| File | Original | Vertices | Triangles | Stored partition | By weight matches | Ties | Unassignable | Segments with offsets | Offset cells per segment, summed | One offset grid | Union axes (cells) |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		var lifted = 0
		var weightRuleMatches = 0
		var triangleTotal = 0

		for (file in files) {
			val puppet = file.puppet ?: continue
			val nameOf = puppet.drawables.associate { drawable -> drawable.id to drawable.name }

			for (chain in file.survey.chains) {
				val label = "${file.name} / ${chain.original?.drawableId?.let(nameOf::get) ?: chain.segmentIds.first().raw}"
				val outcome = liftChain(checkChain(chain, file.survey, puppet), puppet)

				if (outcome is LiftOutcome.Failed) {
					failures.add("$label: does not lift: ${outcome.violations.first().description}")

					continue
				}

				val skin = (outcome as LiftOutcome.Lifted).skin
				lifted++
				val stored = differencesFrom(lowerSkin(skin, TriangleAssignment.STORED), chain, puppet)
				failures.addAll(stored.map { difference -> "$label: $difference" })
				val byWeight = lowerSkin(skin, TriangleAssignment.BY_WEIGHT)
				val matching = skin.triangleOwner.indices.count { triangleIndex -> byWeight.triangleOwner[triangleIndex] == skin.triangleOwner[triangleIndex] }
				weightRuleMatches += matching
				triangleTotal += skin.triangleOwner.size
				val union = unionOf(skin, puppet)
				report.append(
					"| ${file.name} | ${label.substringAfter(" / ")} | ${skin.vertexCount} | ${skin.triangleOwner.size} | ${if (stored.isEmpty()) "exact" else "${stored.size} differences"} | " +
						"$matching | ${byWeight.tiedTriangles} | ${byWeight.unassignableTriangles} | ${union.keyedCount} of ${skin.influences.size} | ${skin.offsetsByInfluence.sumOf { grid -> grid?.cells?.size ?: 0 }} | ${union.isShared} | ${union.axisCount} (${union.cellCount}) |\n",
				)
			}
		}

		println(report)
		println("## Skinning chains, triangles by weight\n\n- $weightRuleMatches of $triangleTotal triangles go to the editor's segment")
		println("## Skinning chains, round-trip differences\n\n" + failures.joinToString("\n") { line -> "- $line" })

		assertTrue(failures.isEmpty(), "chains the lowering does not give back:\n" + failures.take(FAILURES_SHOWN).joinToString("\n"))

		if (files.map { file -> file.name }.containsAll(SKINNED_MODELS)) {
			assertEquals(17, lifted, "lifted chains")
		}
	}

	/**
	 * What refining a skin's keyed offsets onto the union of their keys gives.
	 *
	 * @property Int keyedCount The influences with keyed offsets.
	 * @property Boolean isShared Whether every refined grid has the same axes and keys.
	 * @property Int axisCount The union's axes.
	 * @property Int cellCount The union's cells.
	 */
	private class UnionFigures(val keyedCount: Int, val isShared: Boolean, val axisCount: Int, val cellCount: Int)

	/**
	 * Refines each influence's keyed offsets onto the union of every influence's keys, the shape one shared
	 * offset grid would take.
	 *
	 * @param LiftedSkin skin The skin.
	 * @param PuppetModel puppet The puppet, for parameter ranges.
	 * @return UnionFigures The figures.
	 */
	private fun unionOf(skin: LiftedSkin, puppet: PuppetModel): UnionFigures {
		val grids = skin.offsetsByInfluence.filterNotNull()

		if (grids.isEmpty()) {
			return UnionFigures(0, isShared = true, axisCount = 0, cellCount = 1)
		}

		val unionKeys = HashMap<ParameterId, MutableSet<Float>>()

		for (grid in grids) {
			for (axis in grid.axes) {
				unionKeys.getOrPut(axis.parameterId) { sortedSetOf() }.addAll(axis.keys.asList())
			}
		}

		val keysByParameter = unionKeys.mapValues { (_, keys) -> keys.toFloatArray() }
		val ranges = puppet.parameters.associate { parameter -> parameter.id to parameter.min..parameter.max }
		val refined = grids.map { grid -> grid.refinedToUnion(keysByParameter, ranges, MeshDeltaInterpolator) }
		val shapes = refined.map(::axisShapeOf).distinct()
		val first = refined.first()

		return UnionFigures(
			keyedCount = grids.size,
			isShared = shapes.size == 1 && refined.all { grid -> grid.cells.size == first.cells.size },
			axisCount = first.axes.size,
			cellCount = first.cells.size,
		)
	}

	/**
	 * A grid's axes as parameter to key list, independent of axis order.
	 *
	 * @param KeyformGrid grid The grid.
	 * @return Map<ParameterId, List<Float>> The keys per parameter.
	 */
	private fun axisShapeOf(grid: KeyformGrid<MeshDeltaForm>): Map<ParameterId, List<Float>> = grid.axes.associate { axis -> axis.parameterId to axis.keys.asList() }

	private companion object {
		/** The five files that hold skinning chains. */
		val SKINNED_MODELS = setOf("EricaTamamo", "modelD", "miku", "miku_verycursed", "modelE")

		/** The differences the failure message lists before it stops. */
		const val FAILURES_SHOWN = 40
	}
}