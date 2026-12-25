package org.umamo.interop.skinning

import org.umamo.render.eval.CpuDeformationEvaluator
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.abs

/**
 * How a puppet with its chains merged into skinned drawables compares with the puppet as imported, over a set of
 * poses: each segment's copy of a vertex against the merged drawable's vertex.
 *
 * @property Int    compared             The copies compared.
 * @property Int    overBound            The coordinates further from their copy than the bound.
 * @property Int    oneBoneBitMismatches The coordinates of a vertex one bone carries whole that are not their copy's bits.
 * @property Int    oneSided             The copies whose segment and merged drawable are not both shown, or both hidden, at a pose.
 * @property Double worstUlp             The worst distance, in units in the last place of the larger pre-weld copy.
 * @property Float  worstPixels          The worst distance in pixels.
 */
class SkinParity(
	val compared: Int,
	val overBound: Int,
	val oneBoneBitMismatches: Int,
	val oneSided: Int,
	val worstUlp: Double,
	val worstPixels: Float,
)

/**
 * Compares the evaluator's result over [skinned], a puppet whose chains are lifted ([liftSkinningChains]), with its
 * result over [original]'s segments and glue, at each pose.
 *
 * A distance is measured in units in the last place of the vertex's larger coordinate across its copies before the
 * weld: the scale the weld and the blend both round at.  A blend of copies far apart can land near zero, where the
 * result's own unit is far finer than the rounding that produced it.
 *
 * @param PuppetModel                   original  The puppet as imported, with its segments and glue.
 * @param PuppetModel                   skinned   The puppet with each chain merged into one skinned drawable.
 * @param List<LiftedChain>             lifted    The record of each lifted chain.
 * @param List<Map<ParameterId, Float>> poses     The poses to compare at.
 * @param Double                        boundUlps The distance a coordinate may sit from its copy, in units in the last place.
 * @return SkinParity The comparison.
 */
fun skinParityOf(
	original: PuppetModel,
	skinned: PuppetModel,
	lifted: List<LiftedChain>,
	poses: List<Map<ParameterId, Float>>,
	boundUlps: Double,
): SkinParity {
	val evaluator = CpuDeformationEvaluator()
	val unglued = original.copy(glues = emptyList())
	val vertexCountById = skinned.drawables.associate { drawable -> drawable.id to (drawable.mesh?.vertexCount ?: 0) }
	var compared = 0
	var overBound = 0
	var oneBoneBitMismatches = 0
	var oneSided = 0
	var worstUlp = 0.0
	var worstPixels = 0f

	for (pose in poses) {
		val welded = evaluator.evaluate(original, pose).worldPositions
		val preWeld = evaluator.evaluate(unglued, pose).worldPositions
		val blended = evaluator.evaluate(skinned, pose).worldPositions

		for (chain in lifted) {
			val skinWorld = blended[chain.drawableId]
			val vertexCount = vertexCountById.getValue(chain.drawableId)
			val magnitude = FloatArray(vertexCount * 2)
			val segmentsHolding = IntArray(vertexCount)

			for (vertices in chain.segmentVertices) {
				for (mergedIndex in vertices) {
					segmentsHolding[mergedIndex]++
				}
			}

			for ((segmentIndex, segmentId) in chain.segmentIds.withIndex()) {
				val positions = preWeld[segmentId] ?: continue

				for ((vertexIndex, mergedIndex) in chain.segmentVertices[segmentIndex].withIndex()) {
					for (axis in 0..1) {
						magnitude[mergedIndex * 2 + axis] = maxOf(magnitude[mergedIndex * 2 + axis], abs(positions[vertexIndex * 2 + axis]))
					}
				}
			}

			for ((segmentIndex, segmentId) in chain.segmentIds.withIndex()) {
				val positions = welded[segmentId]
				val vertices = chain.segmentVertices[segmentIndex]

				if ((positions != null) != (skinWorld != null)) {
					oneSided += vertices.size

					continue
				}

				if (positions == null || skinWorld == null) {
					continue
				}

				for ((vertexIndex, mergedIndex) in vertices.withIndex()) {
					val onOneBone = segmentsHolding[mergedIndex] == 1
					compared++

					for (axis in 0..1) {
						val copy = positions[vertexIndex * 2 + axis]
						val blend = skinWorld[mergedIndex * 2 + axis]
						val difference = abs(blend - copy)
						val ulps = difference / Math.ulp(magnitude[mergedIndex * 2 + axis]).toDouble()
						worstUlp = maxOf(worstUlp, ulps)
						worstPixels = maxOf(worstPixels, difference)

						if (ulps > boundUlps) {
							overBound++
						}

						if (onOneBone && blend.toRawBits() != copy.toRawBits()) {
							oneBoneBitMismatches++
						}
					}
				}
			}
		}
	}

	return SkinParity(compared, overBound, oneBoneBitMismatches, oneSided, worstUlp, worstPixels)
}