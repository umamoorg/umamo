package org.umamo.edit.weight

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.change.WeightChange
import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/*
 * Binding drawables to bones through the session, and working out the weights of bound ones again from the groups they
 * have: what each acts on, its one history step, and its rows on the operation strip.  How the weights are worked out is
 * in BoneBind.kt.  Where the default pose draws the art and the bones takes the evaluator this module cannot see, so the
 * caller measures them.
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
): Boolean =
	commitBind(AdjustableOperationKind.BindToBones, WeightChange.Bind(drawables.map(BindDrawable::drawableId)), areaId, drawables, bindParameters(method, limit), reported) { _, rows ->
		BoneBind(deformerIds, bindMethodOf(rows, method), weightLimitOf(rows, limit), envelopeOf, rule)
	}

/**
 * Works out by heat what each drawable's vertices give the groups it has, from where the default pose draws the bones, as
 * one undo step, and puts the step on the operation strip with its Subset and Limit rows.  It is a bind to the deformers
 * the drawable is already bound to: a locked group stays as it is, and a group that is not worked out takes part as it does
 * in a bind.  The drawable's parent takes part while it carries any of the drawable, so that a drawable part way between
 * its parent and its bones is not taken off the parent whole.
 *
 * With [WeightSubset.ActiveGroup] each drawable's own active group is worked out.  Where that is the parent's share, the
 * parent takes what is nearest to it and the groups give way.
 *
 * @param List<BindDrawable> drawables  The drawables and their vertices, each as the default pose draws it.
 * @param Function           envelopeOf A bone as the default pose draws it, with its envelope around it, or null for a bone it
 *   does not draw; asked for any bone of the model.
 * @param WeightSubset       subset     Which of each drawable's groups to work out; by default as the rigger last set the row,
 *   and all of them before that.
 * @param Int                limit      The most deformers a vertex is left weighted to; by default as the rigger last set the
 *   row, and [WEIGHT_LIMIT_DEFAULT] before that.
 * @param String?            areaId     The area the strip shows in, or null.
 * @param SkinShareRule?     rule       What each skin is held to beside the limit, or null for the limit alone.
 * @param Function           reported   Called with what could not be done as asked on each drawable, once the first run has
 *   landed and again after each run a changed row makes.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.runAutomaticWeights(
	drawables: List<BindDrawable>,
	envelopeOf: (DeformerId) -> WeightEnvelope?,
	subset: WeightSubset = weightSubsetOf(adjustedRows(AdjustableOperationKind.AutomaticWeights), fallback = WeightSubset.AllGroups),
	limit: Int = weightLimitOf(adjustedRows(AdjustableOperationKind.AutomaticWeights), fallback = WEIGHT_LIMIT_DEFAULT),
	areaId: String? = null,
	rule: SkinShareRule? = null,
	reported: (List<BindFindings>) -> Unit = {},
): Boolean {
	val activeByDrawable = drawables.associate { art -> art.drawableId to activeVertexGroupOf(art.drawableId) }

	/**
	 * The deformers a drawable's weights are worked out for.
	 *
	 * @param Drawable     drawable  The drawable.
	 * @param WeightSubset workingOn Which of its groups.
	 * @return Set<DeformerId> The deformers.
	 */
	fun chosenOf(drawable: Drawable, workingOn: WeightSubset): Set<DeformerId> =
		when (workingOn) {
			WeightSubset.AllGroups -> {
				drawable.skin?.influences.orEmpty().mapTo(LinkedHashSet()) { influence -> influence.deformerId }
			}

			WeightSubset.ActiveGroup -> {
				when (val active = activeByDrawable.getValue(drawable.id)) {
					is VertexGroupRef.OfDeformer -> setOf(active.deformerId)
					VertexGroupRef.ParentShare -> setOfNotNull(drawable.parentDeformerId)
					null -> emptySet()
				}
			}
		}

	return commitBind(
		AdjustableOperationKind.AutomaticWeights,
		WeightChange.Automatic(drawables.map(BindDrawable::drawableId)),
		areaId,
		drawables,
		automaticWeightsParameters(subset, limit),
		reported,
	) { drawable, rows ->
		val parentTakesPart = drawable.skin?.parentKeepsWeight(drawable.mesh?.vertexCount ?: 0) == true
		BoneBind(chosenOf(drawable, weightSubsetOf(rows, subset)), BindMethod.Automatic, weightLimitOf(rows, limit), envelopeOf, rule, parentTakesPart)
	}
}

/**
 * Commits a bind of some drawables as one undo step and puts it on the operation strip, where a changed row binds them
 * again from the model it started on.  A drawable's locked groups stay as they are at the call.
 *
 * @param AdjustableOperationKind kind       Which command it is.
 * @param WeightChange            change     The edit descriptor.
 * @param String?                 areaId     The area the strip shows in, or null.
 * @param List<BindDrawable>      drawables  The drawables, each as the default pose draws it.
 * @param List                    parameters The strip's rows as the command first ran.
 * @param Function                reported   Called with what each drawable's bind could not do as asked, after every run.
 * @param Function                bindOf     What the bind of one drawable runs with under some rows.
 * @return Boolean True when a step was recorded.
 */
private fun EditorSession.commitBind(
	kind: AdjustableOperationKind,
	change: WeightChange,
	areaId: String?,
	drawables: List<BindDrawable>,
	parameters: List<OperatorParameter>,
	reported: (List<BindFindings>) -> Unit,
	bindOf: (Drawable, List<OperatorParameter>) -> BoneBind,
): Boolean {
	val lockedByDrawable = drawables.associate { art -> art.drawableId to lockedVertexGroupsOf(art.drawableId) }
	var findings = emptyList<BindFindings>()

	/**
	 * The model with the drawables bound, noting what could not be done as asked.
	 *
	 * @param PuppetModel model The model to bind in.
	 * @param List        rows  The strip's rows.
	 * @return PuppetModel The model with the drawables' skins.
	 */
	fun bound(model: PuppetModel, rows: List<OperatorParameter>): PuppetModel {
		val bindings = drawables.mapNotNull { art -> model.drawableOf(art.drawableId)?.let { drawable -> model.boundSkinOf(bindOf(drawable, rows), art, lockedByDrawable.getValue(art.drawableId)) } }
		findings = bindings.map { binding -> binding.findings }

		return bindings.fold(model) { edited, binding -> edited.withSkin(binding.findings.drawableId, binding.skin) }
	}

	val recorded = commitAdjustable(kind, change, areaId, parameters, { model -> bound(model, parameters) }, { reported(findings) }, ::bound)
	reported(findings)

	return recorded
}