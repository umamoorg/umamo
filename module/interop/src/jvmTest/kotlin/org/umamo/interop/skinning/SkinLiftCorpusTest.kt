package org.umamo.interop.skinning

import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.skinProblems
import org.umamo.testkit.skipTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The lift over every skinning chain of the corpus: each merges into one skinned drawable, as its hidden original
 * wherever that original still matches its segments, and what the puppet holds beside the chains is left as it was.
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class SkinLiftCorpusTest {
	@Test
	fun everyCorpusChainLifts() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the corpus lift")
		}

		val report =
			StringBuilder(
				"## Lifted chains, per file\n\n" +
					"| File | Chains | As the original | As the root segment | Parts taken out | Parts kept | Drawables | Glues | Parts |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		val rootSegmentChains = ArrayList<String>()
		var chainCount = 0
		var partsTakenOut = 0

		for (file in files) {
			val puppet = file.puppet ?: continue
			val lift = liftSkinningChains(puppet, segmentChainsOf(file.survey, puppet))
			val again = liftSkinningChains(puppet, segmentChainsOf(file.survey, puppet))
			val lifted = lift.puppet
			val nameOf = puppet.drawables.associate { drawable -> drawable.id to drawable.name }
			val segmentCount = file.survey.chains.sumOf { chain -> chain.segments.size }
			val asOriginal = lift.lifted.count { chain -> chain.originalId != null }
			val takenOut = lift.lifted.count { chain -> chain.removedPartId != null }
			chainCount += lift.lifted.size
			partsTakenOut += takenOut
			rootSegmentChains.addAll(lift.lifted.filter { chain -> chain.originalId == null }.map { chain -> "${file.name} / ${nameOf[chain.drawableId]}" })
			report.append(
				"| ${file.name} | ${lift.lifted.size} | $asOriginal | ${lift.lifted.size - asOriginal} | $takenOut | ${lift.lifted.size - takenOut} | " +
					"${puppet.drawables.size} -> ${lifted.drawables.size} | ${puppet.glues.size} -> ${lifted.glues.size} | ${puppet.parts.size} -> ${lifted.parts.size} |\n",
			)

			for (refused in lift.refused) {
				failures.add("${file.name}: ${refused.segmentIds.first().raw} does not lift: ${refused.violations.take(3).map { violation -> violation.description }}")
			}

			val problems = lifted.drawables.flatMap { drawable -> drawable.skinProblems() }

			if (problems.isNotEmpty()) {
				failures.add("${file.name}: ${problems.size} skin problems, first ${problems.first()}")
			}

			// Every segment leaves, and each chain's drawable is either its original or its root segment.
			val expectedDrawables = puppet.drawables.size - segmentCount + (lift.lifted.size - asOriginal)

			if (lifted.drawables.size != expectedDrawables) {
				failures.add("${file.name}: ${lifted.drawables.size} drawables after the lift, expected $expectedDrawables")
			}

			if (lifted.glues.size != file.survey.handPlacedGlues.size) {
				failures.add("${file.name}: ${lifted.glues.size} glues after the lift against ${file.survey.handPlacedGlues.size} hand-placed ones")
			}

			if (lifted.parts.size != puppet.parts.size - takenOut) {
				failures.add("${file.name}: ${lifted.parts.size} parts after the lift, expected ${puppet.parts.size - takenOut}")
			}

			val partIds = lifted.parts.mapTo(HashSet()) { part -> part.id }
			val drawableIds = lifted.drawables.mapTo(HashSet()) { drawable -> drawable.id }
			val placed = (lifted.parts.flatMap { part -> part.children } + lifted.rootChildren).filterIsInstance<OrgChild.Drawable>().map { child -> child.id }

			if (lifted.deformers.any { deformer -> deformer.partId != null && deformer.partId !in partIds }) {
				failures.add("${file.name}: a deformer is filed under a part that was taken out")
			}

			if (placed.toSet() != drawableIds || placed.size != drawableIds.size) {
				failures.add("${file.name}: the part tree places ${placed.size} drawables, ${placed.toSet().size} distinct, of ${drawableIds.size}")
			}

			if (lifted.drawables.any { drawable -> drawable.maskedBy.any { maskId -> maskId !in drawableIds } }) {
				failures.add("${file.name}: a mask names a drawable that left")
			}

			if (!diffPuppetModels(lifted, again.puppet).isEmpty) {
				failures.add("${file.name}: two lifts of one import differ")
			}
		}

		println(report)
		assertTrue(failures.isEmpty(), "the corpus lift:\n" + failures.joinToString("\n"))

		if (!files.map { file -> file.name }.containsAll(SKINNED_MODELS)) {
			skipTest("cmo3.probe lacks some of the skinned models; the per-file checks passed, the corpus totals were not checked")
		}

		assertEquals(17, chainCount, "lifted chains")
		// One hidden original is out of step with its segments, so that chain is its root segment.
		assertEquals(listOf("modelE / Side Hair L[0]"), rootSegmentChains, "chains that are not their hidden original")
		// Two of the 17 parts the Skinning command made also file deformers, so they stay.
		assertEquals(15, partsTakenOut, "parts taken out")
	}

	private companion object {
		/** The five files that hold skinning chains. */
		val SKINNED_MODELS = setOf("EricaTamamo", "modelD", "miku", "miku_verycursed", "modelE")
	}
}