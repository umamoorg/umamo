package org.umamo.edit.weight

import org.umamo.edit.EditorSession
import org.umamo.edit.ElementTopology
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.edit.change.WeightChange
import org.umamo.edit.operationKind
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/*
 * The tools that rework the weights a vertex group already gives (Normalize, Invert, Clean, Quantize, Levels, and
 * Smooth), run through the session.  What each does to a weight is in SkinWeightTools.kt; what is here is
 * which groups, vertices, and locks it runs with, its one history step, and its rows on the operation strip.
 */

/**
 * Runs a weight tool over each target's vertices as one undo step, and puts it on the operation strip with its Subset
 * row and its settings.  A vertex's other weights are settled by Auto Normalize and its drawable's locks as they stand
 * at the call, and a locked group is passed over.
 *
 * With [WeightSubset.ActiveGroup] each drawable's own active group is worked on.  Where that is the parent's share, the
 * tool reworks what the bones leave and the bones are scaled around it.
 *
 * @param List<WeightTarget> targets     The drawables and their vertices.
 * @param WeightTool         tool        The tool with its settings.
 * @param WeightSubset       subset      Which of each drawable's groups it works on.
 * @param String?            areaId      The area the strip shows in, or null.
 * @param Function           joinRestsOf Where each mesh vertex of a drawable rests in the space of a deformer whose group
 *                                       a vertex is to join, x then y, NaN for a vertex that cannot, or null when none can; asked again when a changed row
 *                                       runs the tool again, which may be after the model has moved on.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.runWeightTool(
	targets: List<WeightTarget>,
	tool: WeightTool,
	subset: WeightSubset = WeightSubset.ActiveGroup,
	areaId: String? = null,
	joinRestsOf: (DrawableId, DeformerId) -> FloatArray?,
): Boolean {
	val rulesByDrawable = targets.associate { target -> target.drawableId to weightEditRulesOf(target.drawableId) }
	val activeByDrawable = targets.associate { target -> target.drawableId to activeVertexGroupOf(target.drawableId) }

	/**
	 * The model with the tool run over the targets.
	 *
	 * @param PuppetModel  model     The model to run it in.
	 * @param WeightTool   running   The tool with its settings.
	 * @param WeightSubset workingOn The groups it works on.
	 * @return PuppetModel The edited model.
	 */
	fun reworked(model: PuppetModel, running: WeightTool, workingOn: WeightSubset): PuppetModel =
		targets.fold(model) { edited, target ->
			edited.withSkinEdited(target.drawableId) { drawable, skin, vertexCount ->
				val rules = rulesByDrawable.getValue(target.drawableId)
				val neighbors = drawable.mesh?.takeIf { running is WeightTool.Smooth }?.let { mesh -> ElementTopology.ofMesh(mesh).adjacency }.orEmpty()
				val active = activeByDrawable.getValue(target.drawableId)

				if (workingOn == WeightSubset.ActiveGroup && active == VertexGroupRef.ParentShare) {
					skin.withWeightToolOnParent(running, target.vertices, vertexCount, neighbors, rules.locked)
				} else {
					val deformerIds =
						when (workingOn) {
							WeightSubset.ActiveGroup -> setOfNotNull((active as? VertexGroupRef.OfDeformer)?.deformerId)
							WeightSubset.AllGroups -> skin.influences.mapTo(LinkedHashSet()) { influence -> influence.deformerId }
						}

					skin.withWeightTool(running, deformerIds, target.vertices, vertexCount, neighbors, rules) { deformerId -> joinRestsOf(target.drawableId, deformerId) }
				}
			}
		}

	return commitAdjustable(
		tool.operationKind,
		WeightChange.Rework(targets.map { target -> target.drawableId }, tool),
		areaId,
		weightToolParameters(tool, subset),
		{ model -> reworked(model, tool, subset) },
	) { model, parameters -> reworked(model, weightToolOf(parameters, tool), weightSubsetOf(parameters, subset)) }
}