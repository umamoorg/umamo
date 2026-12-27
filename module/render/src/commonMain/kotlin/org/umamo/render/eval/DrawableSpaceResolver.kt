package org.umamo.render.eval

import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.carryingDeformers

/**
 * Resolves the local<->world mappings and the posed local shapes of MANY drawables at one (model,
 * pose), sharing everything that is a property of the pair rather than of a drawable.  With no pending forms,
 * the answers per drawable are exactly what [drawableSpaceMapping] and [drawableLocalPosed] give: both halves
 * run the same code ([mappingOver], [localPosedOver]) over worlds from the same [buildDeformerWorlds] call, so
 * a batch cannot answer differently from a single call.
 *
 * One resolver per batch is the whole point.  A loop over the single functions rebakes every deformer
 * world per drawable - 1330 x 623 on modelF, seconds per Edit-mode commit or Object-mode latch over
 * everything - where a resolver bakes them once.  A resolver made for named drawables bakes less still:
 * the union of the deformer chains over those drawables ([ancestorChain]), which is all their mappings
 * read, so one drawable costs its own chain and not the rig.  A skinned drawable's chains are its parent's
 * and each of its influences'.
 *
 * @param PuppetModel             model         The rig.
 * @param Map                     parameters    Parameter id -> value (partial; the rest default).
 * @param DeformerFormOverrides   formOverrides Pending forms by deformer, standing in for those deformers' grid
 *   blends, so a drawable under a posed warp or bone maps where that pose puts it.
 * @param Collection<DrawableId>? drawableIds   The drawables to bake for, or null for every deformer.  A drawable
 *   the resolver was not made for is mapped only when a named drawable's chain holds its parent.
 */
class DrawableSpaceResolver(
	private val model: PuppetModel,
	parameters: Map<ParameterId, Float>,
	private val formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty,
	private val drawableIds: Collection<DrawableId>? = null,
) {
	private val pose = PoseParameters(model, parameters)
	private val drawableById: Map<DrawableId, Drawable> = model.drawables.associateBy { drawable -> drawable.id }

	// Baked on the first parented request, so a batch of direct drawables never pays for the chain.  Each chain is
	// root first and a shared ancestor joins once, so the bake builds the union in about one pass.
	private val deformerWorlds: Map<DeformerId, DeformerWorld> by lazy {
		val deformers =
			drawableIds
				?.flatMap { drawableId -> drawableById[drawableId]?.carryingDeformers().orEmpty() }
				?.flatMapTo(LinkedHashSet()) { deformerId -> ancestorChain(model, deformerId) }
				?.toList()
				?: model.deformers
		buildDeformerWorlds(deformers, pose.paramValue, pose.defaultValue, formOverrides = formOverrides)
	}

	/**
	 * The drawable behind an id, or null when the model does not carry it.
	 *
	 * @param DrawableId drawableId The drawable.
	 * @return Drawable? The drawable, or null.
	 */
	fun drawable(drawableId: DrawableId): Drawable? = drawableById[drawableId]

	/**
	 * The local<->world mapping for [drawableId] at this pose, with the pending forms in place.
	 *
	 * @param DrawableId drawableId The drawable to map.
	 * @return ParentSpaceMapping? The mapping, or null when the drawable is absent or unmappable (a
	 *   hidden ancestor, a parent the model does not carry, or a parent outside the chains this resolver bakes).
	 */
	fun mapping(drawableId: DrawableId): ParentSpaceMapping? {
		val drawable = drawableById[drawableId] ?: return null

		return mappingOver(drawable) { parentDeformerId -> deformerWorlds[parentDeformerId] }
	}

	/**
	 * The drawable's blended LOCAL posed positions at this pose: what [drawableLocalPosed] answers.
	 *
	 * @param DrawableId drawableId The drawable to sample.
	 * @return FloatArray? The interleaved local posed positions, or null when the drawable or its mesh
	 *   is missing or the pose hides it (out of range).
	 */
	fun localPosed(drawableId: DrawableId): FloatArray? {
		val drawable = drawableById[drawableId] ?: return null

		return localPosedOver(drawable, pose.paramValue)
	}

	/**
	 * The drawable's world positions at this pose, with the pending forms in place: its posed local shape through
	 * its parent's mapping, and under a skin that result blended with each influence's by weight.
	 *
	 * @param DrawableId drawableId The drawable to place.
	 * @return FloatArray? The interleaved world positions, or null when the drawable or its mesh is missing or the
	 *   pose hides it.
	 */
	fun worldPosed(drawableId: DrawableId): FloatArray? {
		val drawable = drawableById[drawableId] ?: return null
		val mesh = drawable.mesh ?: return null
		val binding = drawable.skin
		val parentKeepsWeight = binding == null || binding.parentKeepsWeight(mesh.vertexCount)
		val parentPositions =
			if (parentKeepsWeight) {
				val local = localPosedOver(drawable, pose.paramValue) ?: return null

				(mapping(drawableId) ?: return null).localToWorld(local)
			} else {
				null
			}

		if (binding == null) {
			return parentPositions
		}

		val influencePositions =
			binding.influences.map { influence ->
				if (influence.memberCount == 0) {
					null
				} else {
					val world = deformerWorlds[influence.deformerId] ?: return null
					val local = localPosedOf(influence) ?: return null

					ParentSpaceMapping(world).localToWorld(local)
				}
			}

		return blendSkinWorld(mesh.vertexCount, binding, parentPositions, influencePositions)
	}

	/**
	 * The local<->world mapping of one influence of a skinned drawable at this pose: the space that influence's
	 * rest positions and offsets are stored in.
	 *
	 * @param DrawableId drawableId The skinned drawable.
	 * @param DeformerId deformerId The influence's deformer.
	 * @return ParentSpaceMapping? The mapping, or null when the drawable has no such influence or the pose hides
	 *   the deformer.
	 */
	fun influenceMapping(drawableId: DrawableId, deformerId: DeformerId): ParentSpaceMapping? {
		if (drawableById[drawableId]?.skin?.influenceOf(deformerId) == null) {
			return null
		}

		return deformerWorlds[deformerId]?.let(::ParentSpaceMapping)
	}

	/**
	 * The members of one influence of a skinned drawable where this pose puts them in the influence's deformer's
	 * space: their rest positions plus the blend of their keyed offsets, which [influenceMapping] takes to world.
	 *
	 * @param DrawableId drawableId The skinned drawable.
	 * @param DeformerId deformerId The influence's deformer.
	 * @return FloatArray? The interleaved positions in member order, never to be written, or null when the drawable
	 *   has no such influence or the pose is outside its offsets' keys.
	 */
	fun influenceLocalPosed(drawableId: DrawableId, deformerId: DeformerId): FloatArray? = drawableById[drawableId]?.skin?.influenceOf(deformerId)?.let(::localPosedOf)

	/**
	 * An influence's members at this pose in its deformer's space: the rest positions themselves for unkeyed members.
	 *
	 * @param SkinInfluence influence The influence.
	 * @return FloatArray? The interleaved positions, or null when the pose is outside the offsets' keys.
	 */
	private fun localPosedOf(influence: SkinInfluence): FloatArray? {
		val grid = influence.offsetGrid ?: return influence.restPositions

		return sampleMeshLocal(grid, influence.restPositions, pose.paramValue)
	}
}