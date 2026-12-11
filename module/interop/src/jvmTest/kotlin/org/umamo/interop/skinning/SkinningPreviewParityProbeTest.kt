package org.umamo.interop.skinning

import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.runtime.model.skinProblems
import org.umamo.testkit.skipTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins preview parity for lifted skins.  At the rest pose and at keyed poses, the skin eval
 * ([evaluateSkin], which reads only the lifted skin) lands every vertex where the evaluator's result over
 * the segments and glue does, within bounded ULP; and the puppet rebuilt over the lowered chains evaluates
 * bit for bit like the original, so an eval that runs a skin as virtual per-influence copies is exact.  The
 * evaluator's own skin deform is held to the same bound, over each chain merged into one skinned drawable
 * ([withChainsMerged]).
 *
 * Corpus-gated: skips when `cmo3.probe` lists no skinned sample.
 */
class SkinningPreviewParityProbeTest {
	@Test
	fun theSkinEvalMatchesTheSegmentsAndGlue() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the skinning preview parity probe")
		}

		val evaluator = CpuDeformationEvaluator()
		val report =
			StringBuilder(
				"## Skinning chains, preview parity\n\n" +
					"| File | Poses | Copies compared | Worst ULP, pre-weld scale | Worst ULP, welded scale | Worst px | Over the bound | Shown on one side only | Lowered form, bit mismatches |\n" +
					"| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n",
			)
		val failures = ArrayList<String>()
		var overallWorstUlp = 0.0

		for (file in files) {
			val puppet = file.puppet ?: continue
			val chains = file.survey.chains
			val skins = chains.map { chain -> liftChain(checkChain(chain, file.survey, puppet), puppet) }

			if (skins.any { outcome -> outcome is LiftOutcome.Failed }) {
				failures.add("${file.name}: a chain does not lift")

				continue
			}

			val lifted = skins.map { outcome -> (outcome as LiftOutcome.Lifted).skin }
			val lowered = lifted.map { skin -> lowerSkin(skin, TriangleAssignment.STORED) }
			val scratch = chains.indices.fold(puppet) { model, chainIndex -> withLoweredChain(model, chains[chainIndex], lowered[chainIndex]) }
			val unglued = puppet.copy(glues = emptyList())
			val poses = probePoses(puppet, drivingKeys(puppet, chains.flatMap { chain -> chain.segmentIds }), RANDOM_POSES, RANDOM_SEED)
			var compared = 0
			var overBound = 0
			var oneSided = 0
			var loweredMismatches = 0
			var worstUlp = 0.0
			var worstWeldedUlp = 0.0
			var worstPixels = 0f

			for (pose in poses) {
				val original = evaluator.evaluate(puppet, pose).worldPositions
				val rebuilt = evaluator.evaluate(scratch, pose).worldPositions
				val preWeld = evaluator.evaluate(unglued, pose).worldPositions

				for ((chainIndex, chain) in chains.withIndex()) {
					val skin = lifted[chainIndex]
					val skinWorld = evaluateSkin(skin, puppet, pose)
					val mergedIndexOf = skin.uids.withIndex().associate { (vertexIndex, uid) -> uid to vertexIndex }
					// Per merged vertex, the largest coordinate across its copies before the weld: the scale the
					// weld and the blend both round at.  A blend of copies far apart can land near zero, where the
					// result's own ULP is far finer than the rounding that produced it.
					val magnitude = FloatArray(skin.vertexCount * 2)
					val weldedMagnitude = FloatArray(skin.vertexCount * 2)

					for (segment in chain.segments) {
						val positions = preWeld[segment.drawableId] ?: continue
						val welded = original[segment.drawableId] ?: continue

						for ((vertexIndex, uid) in segment.uids.withIndex()) {
							val mergedIndex = mergedIndexOf.getValue(uid)

							for (axis in 0..1) {
								magnitude[mergedIndex * 2 + axis] = maxOf(magnitude[mergedIndex * 2 + axis], abs(positions[vertexIndex * 2 + axis]))
								weldedMagnitude[mergedIndex * 2 + axis] = maxOf(weldedMagnitude[mergedIndex * 2 + axis], abs(welded[vertexIndex * 2 + axis]))
							}
						}
					}

					for ((segmentIndex, segment) in chain.segments.withIndex()) {
						val positions = original[segment.drawableId]
						val rebuiltPositions = rebuilt[segment.drawableId]
						val loweredIndexOf = lowered[chainIndex].segments[segmentIndex].uids.withIndex().associate { (localIndex, uid) -> uid to localIndex }

						for ((vertexIndex, uid) in segment.uids.withIndex()) {
							val mergedIndex = mergedIndexOf.getValue(uid)
							val skinShown = !skinWorld[mergedIndex * 2].isNaN()

							if ((positions != null) != skinShown || (positions != null) != (rebuiltPositions != null)) {
								oneSided++

								continue
							}

							if (positions == null || rebuiltPositions == null) {
								continue
							}

							compared++
							val localIndex = loweredIndexOf.getValue(uid)

							for (axis in 0..1) {
								val copy = positions[vertexIndex * 2 + axis]
								val difference = abs(skinWorld[mergedIndex * 2 + axis] - copy)
								val ulps = difference / Math.ulp(magnitude[mergedIndex * 2 + axis]).toDouble()
								worstUlp = maxOf(worstUlp, ulps)
								worstWeldedUlp = maxOf(worstWeldedUlp, difference / Math.ulp(weldedMagnitude[mergedIndex * 2 + axis]).toDouble())
								worstPixels = maxOf(worstPixels, difference)

								if (ulps > PARITY_ULPS) {
									overBound++
								}

								if (rebuiltPositions[localIndex * 2 + axis].toRawBits() != copy.toRawBits()) {
									loweredMismatches++
								}
							}
						}
					}
				}
			}

			overallWorstUlp = maxOf(overallWorstUlp, worstUlp)
			report.append("| ${file.name} | ${poses.size} | $compared | ${"%.2f".format(worstUlp)} | ${"%.2f".format(worstWeldedUlp)} | $worstPixels | $overBound | $oneSided | $loweredMismatches |\n")

			if (overBound > 0 || oneSided > 0 || loweredMismatches > 0) {
				failures.add("${file.name}: $overBound coordinates over $PARITY_ULPS ULP, $oneSided copies shown on one side only, $loweredMismatches lowered-form mismatches")
			}

			if (compared == 0) {
				failures.add("${file.name}: no copy was compared")
			}
		}

		println(report)
		println("## Skinning chains, worst parity\n\n- ${"%.2f".format(overallWorstUlp)} ULP against a bound of $PARITY_ULPS")

		assertTrue(failures.isEmpty(), "preview parity:\n" + failures.joinToString("\n"))
		assertEquals(true, overallWorstUlp <= PARITY_ULPS, "worst parity in ULP")
	}

	/**
	 * The evaluator's skin deform, run over every chain merged into one skinned drawable, lands each vertex where
	 * the segments and glue put its copies: within the bound for a vertex two bones share, and on the same bits for
	 * a vertex one bone carries whole.
	 */
	@Test
	fun theEvaluatorsSkinDeformMatchesTheSegmentsAndGlue() {
		val files = SkinningCorpus.skinnedFiles

		if (files.isEmpty()) {
			skipTest("cmo3.probe lists no skinned sample; skipping the evaluator's skinning parity probe")
		}

		val evaluator = CpuDeformationEvaluator()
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
			val outcomes = chains.map { chain -> liftChain(checkChain(chain, file.survey, puppet), puppet) }

			if (outcomes.any { outcome -> outcome is LiftOutcome.Failed }) {
				failures.add("${file.name}: a chain does not lift")

				continue
			}

			val lifted = outcomes.map { outcome -> (outcome as LiftOutcome.Lifted).skin }
			val merged = withChainsMerged(puppet, chains, lifted)
			val skinProblems = merged.drawables.sumOf { drawable -> drawable.skinProblems().size }
			val unglued = puppet.copy(glues = emptyList())
			val poses = probePoses(puppet, drivingKeys(puppet, chains.flatMap { chain -> chain.segmentIds }), RANDOM_POSES, RANDOM_SEED)
			var compared = 0
			var overBound = 0
			var oneBoneBitMismatches = 0
			var oneSided = 0
			var worstUlp = 0.0
			var worstPixels = 0f
			chainCount += chains.size

			for (pose in poses) {
				val original = evaluator.evaluate(puppet, pose).worldPositions
				val preWeld = evaluator.evaluate(unglued, pose).worldPositions
				val skinned = evaluator.evaluate(merged, pose).worldPositions

				for ((chainIndex, chain) in chains.withIndex()) {
					val skin = lifted[chainIndex]
					val skinWorld = skinned[mergedDrawableIdOf(chain)]
					val mergedIndexOf = skin.uids.withIndex().associate { (vertexIndex, uid) -> uid to vertexIndex }
					// The scale the weld and the blend both round at, as in the test above.
					val magnitude = FloatArray(skin.vertexCount * 2)

					for (segment in chain.segments) {
						val positions = preWeld[segment.drawableId] ?: continue

						for ((vertexIndex, uid) in segment.uids.withIndex()) {
							val mergedIndex = mergedIndexOf.getValue(uid)

							for (axis in 0..1) {
								magnitude[mergedIndex * 2 + axis] = maxOf(magnitude[mergedIndex * 2 + axis], abs(positions[vertexIndex * 2 + axis]))
							}
						}
					}

					for (segment in chain.segments) {
						val positions = original[segment.drawableId]

						if ((positions != null) != (skinWorld != null)) {
							oneSided += segment.uids.size

							continue
						}

						if (positions == null || skinWorld == null) {
							continue
						}

						for ((vertexIndex, uid) in segment.uids.withIndex()) {
							val mergedIndex = mergedIndexOf.getValue(uid)
							val onOneBone = skin.slotInfluence[mergedIndex * 2 + 1] < 0
							compared++

							for (axis in 0..1) {
								val copy = positions[vertexIndex * 2 + axis]
								val blended = skinWorld[mergedIndex * 2 + axis]
								val difference = abs(blended - copy)
								val ulps = difference / Math.ulp(magnitude[mergedIndex * 2 + axis]).toDouble()
								worstUlp = maxOf(worstUlp, ulps)
								worstPixels = maxOf(worstPixels, difference)

								if (ulps > PARITY_ULPS) {
									overBound++
								}

								if (onOneBone && blended.toRawBits() != copy.toRawBits()) {
									oneBoneBitMismatches++
								}
							}
						}
					}
				}
			}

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