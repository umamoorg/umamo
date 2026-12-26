package org.umamo.edit.weight

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.WeightChange
import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/*
 * Binding drawables to bones through the session: what a bind acts on, its one history step, and its rows on the
 * operation strip.  How the weights are worked out is in BoneBind.kt.  Where the default pose draws the art and the
 * bones takes the evaluator this module cannot see, so the caller measures them.
 */

/**
 * What a bind acts on.
 *
 * @property List<DrawableId> drawableIds The selected drawables with a mesh, in the model's order.
 * @property Set<DeformerId>  deformerIds The selected bones and warps, in the model's order.
 * @property List<DrawableId> withoutMesh The selected drawables with no mesh to weight, in the model's order.
 * @property Boolean          hasBone     Whether a bone is among the deformers.  Art selected with a bone may be meant to be
 *   bound to it as well as put under it; with a warp alone it is nearly always put under it.
 */
class BindTargets(val drawableIds: List<DrawableId>, val deformerIds: Set<DeformerId>, val withoutMesh: List<DrawableId>, val hasBone: Boolean)

/**
 * What a bind would act on where the session stands: the selected drawables, and the selected bones and warps.  Which of
 * them is active does not matter.  With only drawables that have no mesh the targets bind nothing and still name them,
 * so the rigger is told why.
 *
 * @return BindTargets? The targets, or null outside Object mode, or with no drawable or no deformer selected.
 */
fun EditorSession.bindTargets(): BindTargets? {
	if (mode.value != EditorMode.Object) {
		return null
	}

	val current = model.value
	val chosen = selection.value.targets
	val deformers = current.deformers.filter { deformer -> SelectionTarget.Deformer(deformer.id) in chosen }
	val (meshed, withoutMesh) = current.drawables.filter { drawable -> SelectionTarget.Drawable(drawable.id) in chosen }.partition { drawable -> drawable.mesh != null }

	if (deformers.isEmpty() || (meshed.isEmpty() && withoutMesh.isEmpty())) {
		return null
	}

	return BindTargets(meshed.map(Drawable::id), deformers.mapTo(LinkedHashSet(), Deformer::id), withoutMesh.map(Drawable::id), deformers.any { deformer -> deformer is Deformer.Rotation })
}

/**
 * Binds drawables to bones and warps as one undo step, and puts the step on the operation strip with its Weights and
 * Limit rows.  A drawable's locked groups stay as they are at the call.
 *
 * @param List<BindDrawable> drawables   The drawables, each as the default pose draws it.
 * @param Set<DeformerId>    deformerIds The bones and warps.
 * @param BindMethod         method      How the weights are worked out, which the command names.
 * @param Function           envelopeOf  A bone as the default pose draws it, with its envelope around it, or null for a bone it
 *   does not draw; asked for any bone of the model.
 * @param Int                limit       The most deformers a vertex is left weighted to; by default as the rigger last set the
 *   row, and [WEIGHT_LIMIT_DEFAULT] before that.
 * @param String?            areaId      The area the strip shows in, or null.
 * @param SkinShareRule?     rule        What each skin is held to beside the limit, or null for the limit alone.
 * @param Function           reported    Called with what each drawable's bind could not do as asked, once the first run has landed
 *   and again after each run a changed row makes.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.bindToBones(
	drawables: List<BindDrawable>,
	deformerIds: Set<DeformerId>,
	method: BindMethod,
	envelopeOf: (DeformerId) -> WeightEnvelope?,
	limit: Int = weightLimitOf(adjustedRows(AdjustableOperationKind.BindToBones), fallback = WEIGHT_LIMIT_DEFAULT),
	areaId: String? = null,
	rule: SkinShareRule? = null,
	reported: (List<BindFindings>) -> Unit = {},
): Boolean {
	val lockedByDrawable = drawables.associate { drawable -> drawable.drawableId to lockedVertexGroupsOf(drawable.drawableId) }
	var findings = emptyList<BindFindings>()

	/**
	 * The model with the drawables bound, noting what could not be done as asked.
	 *
	 * @param PuppetModel model The model to bind in.
	 * @param BoneBind    bind  What the bind runs with.
	 * @return PuppetModel The model with the drawables' skins.
	 */
	fun bound(model: PuppetModel, bind: BoneBind): PuppetModel {
		val bindings = drawables.mapNotNull { drawable -> model.boundSkinOf(bind, drawable, lockedByDrawable.getValue(drawable.drawableId)) }
		findings = bindings.map { binding -> binding.findings }

		return bindings.fold(model) { edited, binding -> edited.withSkin(binding.findings.drawableId, binding.skin) }
	}

	val recorded =
		commitAdjustable(
			AdjustableOperationKind.BindToBones,
			WeightChange.Bind(drawables.map { drawable -> drawable.drawableId }),
			areaId,
			bindParameters(method, limit),
			{ model -> bound(model, BoneBind(deformerIds, method, limit, envelopeOf, rule)) },
			{ reported(findings) },
		) { model, parameters -> bound(model, BoneBind(deformerIds, bindMethodOf(parameters, method), weightLimitOf(parameters, limit), envelopeOf, rule)) }
	reported(findings)

	return recorded
}