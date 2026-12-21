package org.umamo.interop.skinning

import org.umamo.runtime.model.skinProblems
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins preview parity for skins, against both forms a Cubism file gives them.  At the rest pose and at keyed poses,
 * the evaluator's skin deform over a file imported with its chains lifted lands every vertex where its result over
 * the file's own segments and glue does, within bounded ULP.  And it lands every vertex where its result over the
 * segments and glue the lowering writes for the same skins does, which is what makes a lowered export the skin it
 * was made from.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class SkinningPreviewParityProbeTest {
	/**
	 * The lowering's own segments and glue, made with no file at hand, move as the skin does.  Each skin is lowered by
	 * the rule alone, as a `.uma` saved from the document is, and the evaluator's result over the lowered puppet is
	 * set beside its result over the skins, copy by copy.
	 */
	@Test
	fun theSkinDeformMatchesItsLoweredSegmentsAndGlue() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the lowering's parity probe")
		}

		val report =
			StringBuilder(
				"## Skins against their lowered segments and glue\n\n" +
					"| File | Chains | Poses | Copies compared | Worst ULP, pre-weld scale | Worst px | Over the bound | One-bone vertices off by a bit | Shown on one side only |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		var overallWorstUlp = 0.0

		for (file in files) {
			val puppet = file.puppet ?: continue
			val lift = file.lifted ?: continue
			val lowered = lowerSkins(lift.puppet)
			// The record a comparison reads, made from the lowering's: each segment's vertices in the skinned mesh.
			val records = lowered.chains.map { chain -> LiftedChain(chain.drawableId, chain.segmentIds, chain.segmentVertices, chain.originalId, null, emptyList(), emptySet()) }
			val poses = probePoses(puppet, drivingKeys(puppet, file.survey.chains.flatMap { chain -> chain.segmentIds }), RANDOM_POSES, RANDOM_SEED)
			val parity = skinParityOf(lowered.puppet, lift.puppet, records, poses, PARITY_ULPS)
			overallWorstUlp = maxOf(overallWorstUlp, parity.worstUlp)
			report.append(
				"| ${file.name} | ${lowered.chains.size} | ${poses.size} | ${parity.compared} | ${"%.2f".format(parity.worstUlp)} | ${parity.worstPixels} | ${parity.overBound} | ${parity.oneBoneBitMismatches} | ${parity.oneSided} |\n",
			)

			if (parity.overBound > 0 || parity.oneBoneBitMismatches > 0 || parity.oneSided > 0) {
				failures.add("${file.name}: ${parity.overBound} coordinates over $PARITY_ULPS ULP, ${parity.oneBoneBitMismatches} one-bone coordinates off by a bit, ${parity.oneSided} copies shown on one side only")
			}

			if (parity.compared == 0) {
				failures.add("${file.name}: no copy was compared")
			}
		}

		println(report)
		println("## Skins against their lowered segments and glue, worst parity\n\n- ${"%.2f".format(overallWorstUlp)} ULP against a bound of $PARITY_ULPS")

		assertTrue(failures.isEmpty(), "the lowered segments and glue:\n" + failures.joinToString("\n"))
		assertEquals(true, overallWorstUlp <= PARITY_ULPS, "worst parity in ULP")
	}

	/**
	 * The evaluator's skin deform, run over the import that lifts every chain into one skinned drawable, lands each
	 * vertex where the segments and glue put its copies: within the bound for a vertex two bones share, and on the
	 * same bits for a vertex one bone carries whole.
	 */
	@Test
	fun theEvaluatorsSkinDeformMatchesTheSegmentsAndGlue() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the evaluator's skinning parity probe")
		}

		val report =
			StringBuilder(
				"## Skinning chains, the evaluator's skin deform\n\n" +
					"| File | Chains | Poses | Copies compared | Worst ULP, pre-weld scale | Worst px | Over the bound | One-bone vertices off by a bit | Shown on one side only | Skin problems |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		var overallWorstUlp = 0.0
		var chainCount = 0

		for (file in files) {
			val puppet = file.puppet ?: continue
			val chains = file.survey.chains
			val lift = file.lifted ?: continue

			if (lift.refusedChains.isNotEmpty()) {
				failures.add("${file.name}: ${lift.refusedChains.size} chains do not lift, first ${lift.refusedChains.first().violations.take(3).map { violation -> violation.description }}")

				continue
			}

			val merged = lift.puppet
			val skinProblems = merged.drawables.sumOf { drawable -> drawable.skinProblems().size }
			val poses = probePoses(puppet, drivingKeys(puppet, chains.flatMap { chain -> chain.segmentIds }), RANDOM_POSES, RANDOM_SEED)
			val parity = skinParityOf(puppet, merged, lift.liftedChains, poses, PARITY_ULPS)
			val compared = parity.compared
			val overBound = parity.overBound
			val oneBoneBitMismatches = parity.oneBoneBitMismatches
			val oneSided = parity.oneSided
			val worstUlp = parity.worstUlp
			val worstPixels = parity.worstPixels
			chainCount += chains.size

			overallWorstUlp = maxOf(overallWorstUlp, worstUlp)
			report.append("| ${file.name} | ${chains.size} | ${poses.size} | $compared | ${"%.2f".format(worstUlp)} | $worstPixels | $overBound | $oneBoneBitMismatches | $oneSided | $skinProblems |\n")

			if (overBound > 0 || oneBoneBitMismatches > 0 || oneSided > 0 || skinProblems > 0) {
				failures.add("${file.name}: $overBound coordinates over $PARITY_ULPS ULP, $oneBoneBitMismatches one-bone coordinates off by a bit, $oneSided copies shown on one side only, $skinProblems skin problems")
			}

			if (compared == 0) {
				failures.add("${file.name}: no copy was compared")
			}
		}

		println(report)
		println("## Skinning chains, the evaluator's worst parity\n\n- ${"%.2f".format(overallWorstUlp)} ULP against a bound of $PARITY_ULPS, over $chainCount chains")

		assertTrue(failures.isEmpty(), "the evaluator's skin deform:\n" + failures.joinToString("\n"))
		assertEquals(true, overallWorstUlp <= PARITY_ULPS, "worst parity in ULP")
	}

	private companion object {
		/** The bound, in units in the last place of the larger pre-weld copy, a skin vertex may sit from each welded copy. */
		const val PARITY_ULPS = 4.0

		/** The random poses added to the keyed ones. */
		const val RANDOM_POSES = 8

		/** The random poses' seed, fixed so a run repeats. */
		const val RANDOM_SEED = 0x5EED
	}
}