package org.umamo.render.puppet

import org.umamo.render.glsl.MAX_SKIN_SOURCES
import org.umamo.runtime.model.SkinBinding

/**
 * One skinned mesh's per-vertex blend attributes, parallel arrays of four slots per vertex
 * (`MAX_SKIN_SOURCES`).
 *
 * A slot names where the vertex's position under one deformer sits in the mesh's block of the influence store,
 * and that deformer's weight on the vertex.  The slots run parent first, then the influences in the binding's
 * order, which is the order the CPU sums in.  An unused slot has weight 0, which the blend leaves out, as the
 * CPU leaves out a member at weight 0.
 *
 * Two arrays rather than one packed blob, for the reason [GlueVertexAttributes] keeps three: what each vertex
 * sums is shared, and how the bytes sit is the backend's.
 *
 * @property IntArray   sourceIndex  Per slot: the position's index in the mesh's block of the influence store,
 *   counted from the block's start.
 * @property FloatArray sourceWeight Per slot: the weight; 0 for a slot the vertex does not use.
 */
public class SkinVertexAttributes(
	val sourceIndex: IntArray,
	val sourceWeight: FloatArray,
)

/**
 * Where one skinned mesh's positions under each of its deformers sit in the influence store, and how each
 * vertex sums them.
 *
 * The mesh's block holds its parent's region first, every vertex of the mesh, when the parent keeps weight on
 * any; then one region per influence with members, in the binding's order, each holding that influence's
 * members in member order.
 *
 * @property Boolean hasParentRegion Whether the block starts with the mesh's positions through its parent.
 * @property IntArray influenceOffsets Per influence, the first index of its region counted from the block's
 *   start, or -1 for an influence with no members.
 * @property Int blockSize The positions the block holds.
 * @property SkinVertexAttributes attributes What each vertex sums.
 */
internal class SkinBlendPlan(
	val hasParentRegion: Boolean,
	val influenceOffsets: IntArray,
	val blockSize: Int,
	val attributes: SkinVertexAttributes,
)

/**
 * Plans a skinned mesh's blend on the GPU: its block of the influence store and each vertex's sum.
 *
 * Backend-neutral - it decides WHAT each vertex sums, in terms of indices and weights, and nothing about how a
 * GPU stores them.  It reads the weights as the CPU's blend does (`blendSkinWorld`): the parent where its
 * weight on the vertex is above 0, and each influence's member whose weight is not 0.
 *
 * @param SkinBinding binding The skin.
 * @param Int vertexCount The mesh's vertex count.
 * @return SkinBlendPlan? The plan, or null when some vertex sums more than [MAX_SKIN_SOURCES] deformers.
 */
internal fun planSkinBlend(binding: SkinBinding, vertexCount: Int): SkinBlendPlan? {
	val parentWeights = binding.parentWeights(vertexCount)
	var blockSize = if (parentWeights != null) vertexCount else 0
	val influenceOffsets = IntArray(binding.influences.size) { -1 }

	for ((influenceIndex, influence) in binding.influences.withIndex()) {
		if (influence.memberCount > 0) {
			influenceOffsets[influenceIndex] = blockSize
			blockSize += influence.memberCount
		}
	}

	val sourceIndex = IntArray(vertexCount * MAX_SKIN_SOURCES)
	val sourceWeight = FloatArray(vertexCount * MAX_SKIN_SOURCES)
	val usedSlots = IntArray(vertexCount)

	if (parentWeights != null) {
		for (vertexIndex in 0 until vertexCount) {
			if (parentWeights[vertexIndex] > 0f) {
				sourceIndex[vertexIndex * MAX_SKIN_SOURCES] = vertexIndex
				sourceWeight[vertexIndex * MAX_SKIN_SOURCES] = parentWeights[vertexIndex]
				usedSlots[vertexIndex] = 1
			}
		}
	}

	for ((influenceIndex, influence) in binding.influences.withIndex()) {
		for (memberIndex in 0 until influence.memberCount) {
			val vertexIndex = influence.vertices[memberIndex]
			val weight = influence.weights[memberIndex]

			if (vertexIndex !in 0 until vertexCount || weight == 0f) {
				continue
			}

			if (usedSlots[vertexIndex] == MAX_SKIN_SOURCES) {
				return null
			}

			val slot = vertexIndex * MAX_SKIN_SOURCES + usedSlots[vertexIndex]
			sourceIndex[slot] = influenceOffsets[influenceIndex] + memberIndex
			sourceWeight[slot] = weight
			usedSlots[vertexIndex]++
		}
	}

	return SkinBlendPlan(parentWeights != null, influenceOffsets, blockSize, SkinVertexAttributes(sourceIndex, sourceWeight))
}