package org.umamo.render.puppet

import org.umamo.render.eval.DeformerWorld
import org.umamo.render.eval.MeshBlendState
import org.umamo.render.eval.SkinDeformInputs
import org.umamo.runtime.eval.WeightedCell
import org.umamo.runtime.eval.cellsByLinearIndex
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.SkinBinding
import kotlin.math.max
import kotlin.math.min

/*
 * Per-pose drawable world bounds used to build the composite scissor rectangle.
 *
 * Evaluates the same vertex deform as the shader (`base + Sigma w_i * delta_i`, blend-shape deltas,
 * parent deformer, and Y negation) because a warp deformer's out-of-lattice extrapolation is piecewise
 * and has no conservative closed-form bound.  A skinned drawable's bound is the union of its parts'
 * bounds ([skinnedWorldBounds]), which is conservative.
 */

/** An axis-aligned bounding rectangle in the renderer's post-Y-negation world space. */
internal class PosedAabb(
	val minX: Float,
	val minY: Float,
	val maxX: Float,
	val maxY: Float,
)

/**
 * Computes the deformed-world AABB of one drawable at the current pose, mirroring
 * `deformMeshWorldFromCorners` component for component.
 *
 * @param FloatArray                           base        The mesh's rest positions, interleaved x,y.
 * @param Map<Int, KeyformCell<MeshDeltaForm>> cells       The grid's cells by linear index (precomputed once).
 * @param List<WeightedCell>                   corners     The pose's active keyform corners and weights.
 * @param DeformerWorld?                       parentWorld The baked parent transform, or null for a direct mesh.
 * @param MeshBlendState?                      blend       The pose's resolved blend-shape state, or null.
 * @return PosedAabb? The world bounds, or null when the mesh is empty or a vertex is non-finite.
 */
internal fun deformedWorldBounds(
	base: FloatArray,
	cells: Map<Int, KeyformCell<MeshDeltaForm>>,
	corners: List<WeightedCell>,
	parentWorld: DeformerWorld?,
	blend: MeshBlendState?,
): PosedAabb? {
	val vertexCount = base.size / 2

	if (vertexCount == 0) {
		return null
	}

	var minX = Float.POSITIVE_INFINITY
	var minY = Float.POSITIVE_INFINITY
	var maxX = Float.NEGATIVE_INFINITY
	var maxY = Float.NEGATIVE_INFINITY
	val scratch = FloatArray(2)

	for (vertexIndex in 0 until vertexCount) {
		val componentX = vertexIndex * 2
		val componentY = componentX + 1
		var localX = base[componentX]
		var localY = base[componentY]

		// The multilinear keyform blend: base + Sigma w_i * delta_i (a missing cell or short delta
		// array contributes zero, exactly as buildDeltaTexels and blendLocalFromCorners treat it).
		for ((linearIndex, weight) in corners) {
			val deltas = cells[linearIndex]?.form?.positionDeltas ?: continue

			if (componentY < deltas.size) {
				localX += weight * deltas[componentX]
				localY += weight * deltas[componentY]
			}
		}

		// Blend shapes: additive per-vertex deltas relative to the grid-at-default reference, on top
		// of the grid blend, before the parent transform - the exact deformMeshWorldFromCorners loop.
		if (blend != null) {
			for (contribution in blend.contributions) {
				val deltas = contribution.form.positionDeltas

				if (componentY < deltas.size) {
					val referenceX = blend.referenceDeltas?.getOrNull(componentX) ?: 0f
					val referenceY = blend.referenceDeltas?.getOrNull(componentY) ?: 0f
					localX += contribution.weight * (deltas[componentX] - referenceX)
					localY += contribution.weight * (deltas[componentY] - referenceY)
				}
			}
		}

		val worldX: Float
		var worldZ: Float

		if (parentWorld != null) {
			parentWorld.apply(localX, localY, scratch, 0)
			worldX = scratch[0]
			worldZ = scratch[1]
		} else {
			worldX = localX
			worldZ = localY
		}

		worldZ = -worldZ // the renderer's final Y negation
		minX = min(minX, worldX)
		minY = min(minY, worldZ)
		maxX = max(maxX, worldX)
		maxY = max(maxY, worldZ)
	}

	// Non-finite extents are unusable for scissoring; return null so the renderer falls back to full viewport.
	if (!minX.isFinite() || !minY.isFinite() || !maxX.isFinite() || !maxY.isFinite()) {
		return null
	}

	return PosedAabb(minX, minY, maxX, maxY)
}

/**
 * Computes conservative world bounds for a skinned drawable as the union of its parent's bounds
 * (when the parent keeps weight) and each influence's member bounds.
 *
 * @param SkinBinding      binding      The skin, as the model holds it now.
 * @param SkinDeformInputs skinInputs   The skin's per-pose inputs.
 * @param PosedAabb?       parentBounds The drawable's bounds through its parent ([deformedWorldBounds] over its own base),
 *                                      read only where the parent keeps weight.
 * @return PosedAabb? The world bounds, or null when a part that places vertices has none: an influence the pose
 *                    does not place, or one with a non-finite extent.
 */
internal fun skinnedWorldBounds(binding: SkinBinding, skinInputs: SkinDeformInputs, parentBounds: PosedAabb?): PosedAabb? {
	var bounds: PosedAabb? = null

	if (skinInputs.parentKeepsWeight) {
		bounds = parentBounds ?: return null
	}

	for ((influenceIndex, influence) in binding.influences.withIndex()) {
		if (influence.memberCount == 0) {
			continue
		}

		val inputs = skinInputs.influences.getOrNull(influenceIndex)
		val corners = inputs?.corners ?: return null
		val world = inputs.world ?: return null
		val cells = influence.offsetGrid?.let(::cellsByLinearIndex) ?: emptyMap()
		val influenceBounds = deformedWorldBounds(influence.restPositions, cells, corners, world, blend = null) ?: return null
		bounds = bounds?.let { soFar -> unionBounds(soFar, influenceBounds) } ?: influenceBounds
	}

	return bounds
}

/**
 * The union of two bounds.
 *
 * @param PosedAabb first  One bounds.
 * @param PosedAabb second The other.
 * @return PosedAabb The smallest bounds that hold both.
 */
internal fun unionBounds(first: PosedAabb, second: PosedAabb): PosedAabb =
	PosedAabb(
		min(first.minX, second.minX),
		min(first.minY, second.minY),
		max(first.maxX, second.maxX),
		max(first.maxY, second.maxY),
	)