package org.umamo.render.eval

import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel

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
 * read, so one drawable costs its own chain and not the rig.
 *
 * @param PuppetModel model The rig.
 * @param Map parameters Parameter id -> value (partial; the rest default).
 * @param DeformerFormOverrides formOverrides Pending forms by deformer, standing in for those deformers' grid
 *   blends, so a drawable under a posed warp or bone maps where that pose puts it.
 * @param Collection<DrawableId>? drawableIds The drawables to bake for, or null for every deformer.  A drawable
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
				?.mapNotNull { drawableId -> drawableById[drawableId]?.parentDeformerId }
				?.flatMapTo(LinkedHashSet()) { parentId -> ancestorChain(model, parentId) }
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
}