package org.umamo.render.eval

import org.umamo.runtime.eval.WeightedCell
import org.umamo.runtime.eval.gridCorners
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.SkinBinding

/*
 * A skinned drawable's deform: `world(v) = parentWeight(v) · Parent(local(v) + Δ(v)) + Σᵢ wᵢ(v) · Dᵢ(restᵢ(v) + Δᵢ(v))`.
 *
 * Each term is a deform the evaluator already runs.  The parent's is the drawable's own, and an influence's is the
 * same deform over that influence's members, rest positions, and offset grid, through its deformer's baked world.
 * The world is read only through DeformerWorld.apply, so an influence may be any transform a deformer bakes to: a
 * lattice, or an affine of any shape.  What is new here is the sum.
 */

/**
 * One influence's per-pose deform inputs.
 *
 * @property List<WeightedCell>? corners The active corners of the influence's offset grid, the rest corners for an
 *                                       influence with no grid, or null when the pose is outside the grid's keys.
 * @property DeformerWorld?      world   The deformer's baked world, or null when the pose hides the deformer or an ancestor
 *                                       of it, or the model does not hold it.
 */
internal class InfluenceDeformInputs(
	val corners: List<WeightedCell>?,
	val world: DeformerWorld?,
)

/**
 * A skinned drawable's per-pose deform inputs beside its own.
 *
 * They hold what the pose decides and nothing of where a member rests, so a move of the mesh leaves them standing:
 * the binding itself is read from the drawable whenever they are applied.
 *
 * @property List<InfluenceDeformInputs> influences         One entry per influence, in the binding's order.
 * @property Boolean                     parentKeepsWeight  Whether any vertex leaves the drawable's parent some weight.  With none, the
 *                                                          drawable's own grid and parent place no vertex.
 * @property Boolean                     influencesArePosed Whether every influence with members has its offset grid in range and its
 *                                                          deformer shown at the pose.  An influence with no members moves nothing, so the pose cannot hide the drawable
 *                                                          through it.
 */
internal class SkinDeformInputs(
	val influences: List<InfluenceDeformInputs>,
	val parentKeepsWeight: Boolean,
	val influencesArePosed: Boolean,
)

/**
 * Resolves a skin's per-pose deform inputs: each influence's active corners and its deformer's world.
 *
 * @param SkinBinding binding        The skin.
 * @param Int         vertexCount    The drawable's vertex count.
 * @param Map         deformerWorlds The pose's baked deformer worlds.
 * @param Function    paramValue     Current value for a given parameter id.
 * @return SkinDeformInputs The inputs.
 */
internal fun skinDeformInputs(
	binding: SkinBinding,
	vertexCount: Int,
	deformerWorlds: Map<DeformerId, DeformerWorld>,
	paramValue: (ParameterId) -> Float,
): SkinDeformInputs {
	val influences =
		binding.influences.map { influence ->
			val grid = influence.offsetGrid

			InfluenceDeformInputs(
				corners = if (grid != null) gridCorners(grid, paramValue) else REST_CORNERS,
				world = deformerWorlds[influence.deformerId],
			)
		}

	return SkinDeformInputs(
		influences = influences,
		parentKeepsWeight = binding.parentKeepsWeight(vertexCount),
		influencesArePosed =
			binding.influences.indices.all { influenceIndex ->
				binding.influences[influenceIndex].memberCount == 0 || (influences[influenceIndex].corners != null && influences[influenceIndex].world != null)
			},
	)
}

/**
 * Deforms a skinned drawable to world positions: the parent's result where the parent keeps weight, and each
 * influence's over its members, blended by weight ([blendSkinWorld]).
 *
 * @param Drawable            drawable    The drawable.
 * @param DrawableMesh        mesh        Its mesh.
 * @param SkinBinding         binding     Its skin, as the model holds it now.
 * @param List<WeightedCell>? ownCorners  The active corners of the drawable's own grid, read only where the parent
 *                                        keeps weight.
 * @param DeformerWorld?      parentWorld The baked parent transform, or null for a drawable with no parent.
 * @param MeshBlendState?     blend       The pose's resolved blend-shape state, or null.
 * @param SkinDeformInputs    skinInputs  Its skin's per-pose inputs.
 * @return FloatArray World positions (interleaved x,y).
 * @pre The drawable produces geometry at the pose ([DrawableDeformInputs.producesGeometry]).
 */
internal fun deformSkinnedMeshWorld(
	drawable: Drawable,
	mesh: DrawableMesh,
	binding: SkinBinding,
	ownCorners: List<WeightedCell>?,
	parentWorld: DeformerWorld?,
	blend: MeshBlendState?,
	skinInputs: SkinDeformInputs,
): FloatArray {
	val parentPositions =
		if (skinInputs.parentKeepsWeight && ownCorners != null) {
			deformMeshWorldFromCorners(drawable.geometryGrid, mesh.localPositions, ownCorners, parentWorld, blend)
		} else {
			null
		}
	val influencePositions =
		binding.influences.mapIndexed { influenceIndex, influence ->
			val influenceInputs = skinInputs.influences.getOrNull(influenceIndex)
			val corners = influenceInputs?.corners
			val world = influenceInputs?.world

			// A null world is a hidden deformer here, never the pass-through deformMeshWorldFromCorners reads it as.
			if (influence.memberCount == 0 || corners == null || world == null) {
				null
			} else {
				deformMeshWorldFromCorners(influence.offsetGrid, influence.restPositions, corners, world)
			}
		}

	return blendSkinWorld(mesh.vertexCount, binding, parentPositions, influencePositions)
}

/**
 * Sums each vertex's parent and influence positions weighted by influence, skipping zero weights and assigning
 * the first term directly so single-deformer vertices keep exact floats.
 *
 * @param Int               vertexCount        The mesh's vertex count.
 * @param SkinBinding       binding            The skin.
 * @param FloatArray?       parentPositions    Every vertex's world position through the drawable's parent (interleaved x,y),
 *                                             or null when the parent keeps no weight.
 * @param List<FloatArray?> influencePositions Per influence, its members' world positions through its deformer
 *                                             (interleaved x,y, in member order), or null for an influence that places nothing.
 * @return FloatArray World positions (interleaved x,y).
 */
internal fun blendSkinWorld(vertexCount: Int, binding: SkinBinding, parentPositions: FloatArray?, influencePositions: List<FloatArray?>): FloatArray {
	val world = FloatArray(vertexCount * 2)
	val placed = BooleanArray(vertexCount)

	if (parentPositions != null) {
		for (vertexIndex in 0 until vertexCount) {
			val weight = binding.parentWeightAt(vertexIndex)

			if (weight > 0f) {
				world[vertexIndex * 2] = weight * parentPositions[vertexIndex * 2]
				world[vertexIndex * 2 + 1] = weight * parentPositions[vertexIndex * 2 + 1]
				placed[vertexIndex] = true
			}
		}
	}

	for ((influenceIndex, influence) in binding.influences.withIndex()) {
		val positions = influencePositions.getOrNull(influenceIndex) ?: continue

		for (memberIndex in 0 until influence.memberCount) {
			val vertexIndex = influence.vertices[memberIndex]
			val weight = influence.weights[memberIndex]

			if (vertexIndex !in 0 until vertexCount || weight == 0f) {
				continue
			}

			val weightedX = weight * positions[memberIndex * 2]
			val weightedY = weight * positions[memberIndex * 2 + 1]

			if (placed[vertexIndex]) {
				world[vertexIndex * 2] += weightedX
				world[vertexIndex * 2 + 1] += weightedY
			} else {
				world[vertexIndex * 2] = weightedX
				world[vertexIndex * 2 + 1] = weightedY
				placed[vertexIndex] = true
			}
		}
	}

	return world
}