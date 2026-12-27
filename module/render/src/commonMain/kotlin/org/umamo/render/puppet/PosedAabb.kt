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
 * Exact per-pose drawable world bounds - the screen rectangle the composite scissor is built from.
 *
 * The renderer confines a composite layer's clear, destination snapshot, and composite draw to the
 * isolated subtree's screen rect, so an isolated group costs fill proportional to its own extent
 * rather than the whole viewport.  Conservatism is the whole contract: an undersized bound clips
 * rendered pixels (a head-top or an arm past its warp lattice would vanish), so this evaluates the
 * SAME deform the shader does - `base + Sigma w_i * delta_i`, plus blend-shape deltas, through the
 * parent deformer, then the Y negation - and takes the true AABB of the deformed vertices.  A cheap
 * analytic lattice bound was tried and abandoned: a warp deformer's out-of-lattice extrapolation is
 * piecewise and does not decompose into a conservative closed form, so it undersized at the extremes.
 * A skinned drawable's bound is the union of its parts' bounds ([skinnedWorldBounds]), which can exceed the
 * drawn mesh but never falls short of it.
 *
 * The per-vertex walk is allocation-free (a running min/max plus a 2-float transform scratch) and the
 * cells map is precomputed once at upload, so it costs only the composited drawables' vertices per
 * pose - a fraction of a full CPU deform, and dwarfed by the fill it saves.
 */

/** An axis-aligned bounding rectangle in the renderer's post-Y-negation world space. */
internal class PosedAabb(
	val minX: Float,
	val minY: Float,
	val maxX: Float,
	val maxY: Float,
)

/**
 * The exact deformed-world AABB of one drawable at the current pose: the keyform-blended local
 * vertices (plus blend-shape deltas) pushed through [parentWorld] and Y-negated, min/maxed.  Mirrors
 * `deformMeshWorldFromCorners` component for component so the bound can never disagree with the
 * rendered geometry.  Returns null when the mesh is empty.
 *
 * @param FloatArray                           base        The mesh's rest positions, interleaved x,y.
 * @param Map<Int, KeyformCell<MeshDeltaForm>> cells       The grid's cells by linear index (precomputed once).
 * @param List<WeightedCell>                   corners     The pose's active keyform corners and weights.
 * @param DeformerWorld?                       parentWorld The baked parent transform, or null for a direct mesh.
 * @param MeshBlendState?                      blend       The pose's resolved blend-shape state, or null.
 * @return PosedAabb? The world bounds, or null when the mesh has no vertices or a vertex deforms to a
 *   non-finite position (an unusable bound the renderer treats as "no bound", keeping the full-viewport path).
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

	// A non-finite extent (a warp-extrapolated vertex divided by a degenerate cell, or corrupt control
	// points) is NOT a usable bound: publish none, so the renderer keeps the safe full-viewport path
	// rather than deriving a garbage scissor rect that would clip the whole subtree.
	if (!minX.isFinite() || !minY.isFinite() || !maxX.isFinite() || !maxY.isFinite()) {
		return null
	}

	return PosedAabb(minX, minY, maxX, maxY)
}

/**
 * The world bounds of a skinned drawable at the current pose, exact or larger: the union of its bounds through its
 * parent, where the parent keeps weight, and of each influence's members through that influence's deformer.
 *
 * A blended vertex is a sum of its positions under the deformers that move it, weighted by numbers from 0 to 1 that
 * sum to 1, so it lies between those positions and inside the union of their bounds.  The union can be larger than
 * the drawn mesh, never smaller.
 *
 * @param SkinBinding      binding      The skin, as the model holds it now.
 * @param SkinDeformInputs skinInputs   The skin's per-pose inputs.
 * @param PosedAabb?       parentBounds The drawable's bounds through its parent ([deformedWorldBounds] over its own base),
 *   read only where the parent keeps weight.
 * @return PosedAabb? The world bounds, or null when a part that places vertices has none: an influence the pose
 *   does not place, or one with a non-finite extent.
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