package org.umamo.edit.weight

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelectionOps
import org.umamo.edit.MeshTopology
import org.umamo.edit.OperatorParameter
import org.umamo.edit.RowMemory
import org.umamo.edit.SelectionTarget
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.activeVertexGroup
import org.umamo.edit.change.WeightChange
import org.umamo.edit.editTopologyOf
import org.umamo.edit.lockedVertexGroups
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding

/*
 * A drawable's vertex groups, edited through the session: groups added and removed, weights assigned and taken away,
 * the tools over all of a vertex's weights, and a group's members selected.
 *
 * The weight rules themselves are in SkinWeights.kt.  What is here is which drawable, which group, which
 * vertices, and which locks an edit runs with, the one history step it records, and its row on the operation strip.
 * Where a vertex joins a group it needs a place to rest in the group's deformer's space, which takes the evaluator
 * this module cannot see, so an edit that can add members is handed those rests by its caller.  The tools that rework
 * a group's weights are in WeightToolEdits.kt.
 */

/**
 * One drawable's vertices for a weight tool to act on.
 *
 * @property DrawableId drawableId The drawable.
 * @property IntArray   vertices   The vertices, as indices into its mesh.
 */
class WeightTarget(val drawableId: DrawableId, val vertices: IntArray)

/**
 * The drawable [drawableId], or null when the model holds none.
 *
 * @param DrawableId drawableId The drawable.
 * @return Drawable? The drawable.
 */
internal fun PuppetModel.drawableOf(drawableId: DrawableId): Drawable? = drawables.firstOrNull { drawable -> drawable.id == drawableId }

/**
 * This model with one drawable's skin replaced.  A skin left with no group is no skin: the drawable is its parent's
 * alone again.
 *
 * @param DrawableId   drawableId The drawable.
 * @param SkinBinding? skin       Its new skin.
 * @return PuppetModel The model, or this one when the drawable is absent or already holds that skin.
 */
internal fun PuppetModel.withSkin(drawableId: DrawableId, skin: SkinBinding?): PuppetModel {
	val index = drawables.indexOfFirst { drawable -> drawable.id == drawableId }
	val settled = skin?.takeIf { binding -> binding.influences.isNotEmpty() }

	if (index < 0 || drawables[index].skin === settled) {
		return this
	}

	val updated = drawables.toMutableList()
	updated[index] = updated[index].copy(skin = settled)

	return copy(drawables = updated)
}

/**
 * This model with one skinned drawable's skin edited.
 *
 * @param DrawableId drawableId The drawable.
 * @param Function   edit       Gives the edited skin from the drawable, its skin, and its mesh's vertex count.
 * @return PuppetModel The model, or this one when the drawable has no skin or no mesh, or the edit changes nothing.
 */
internal fun PuppetModel.withSkinEdited(drawableId: DrawableId, edit: (drawable: Drawable, skin: SkinBinding, vertexCount: Int) -> SkinBinding?): PuppetModel {
	val drawable = drawableOf(drawableId) ?: return this
	val skin = drawable.skin ?: return this
	val vertexCount = drawable.mesh?.vertexCount ?: return this

	return withSkin(drawableId, edit(drawable, skin, vertexCount))
}

/**
 * The deformers a drawable can be given a vertex group of: every bone and warp but its own parent, which already
 * carries what the groups leave, and the ones it has a group of.
 *
 * @param DrawableId drawableId The drawable.
 * @return List<Deformer> The deformers, in the model's order; empty for a drawable the model lacks or one with no mesh.
 */
fun PuppetModel.vertexGroupCandidates(drawableId: DrawableId): List<Deformer> {
	val drawable = drawableOf(drawableId)?.takeIf { candidate -> candidate.mesh != null } ?: return emptyList()
	val taken = drawable.skin?.influences.orEmpty().mapTo(HashSet()) { influence -> influence.deformerId }

	return deformers.filter { deformer -> deformer.id != drawable.parentDeformerId && deformer.id !in taken }
}

/**
 * The vertex group the weight tools act on for [drawableId] (see [activeVertexGroup]).
 *
 * @param DrawableId drawableId The drawable.
 * @return VertexGroupRef? The active group, or null for a drawable the model lacks or one with no mesh.
 */
fun EditorSession.activeVertexGroupOf(drawableId: DrawableId): VertexGroupRef? =
	model.value.drawableOf(drawableId)?.takeIf { drawable -> drawable.mesh != null }?.activeVertexGroup(vertexGroups.value[drawableId])

/**
 * The deformers whose groups on [drawableId] are locked (see [lockedVertexGroups]).
 *
 * @param DrawableId drawableId The drawable.
 * @return Set<DeformerId> The locked deformers.
 */
fun EditorSession.lockedVertexGroupsOf(drawableId: DrawableId): Set<DeformerId> = model.value.drawableOf(drawableId)?.lockedVertexGroups(vertexGroups.value[drawableId]).orEmpty()

/**
 * How a weight edit on [drawableId] treats a vertex's other weights as the session stands: Auto Normalize, and the
 * drawable's locked groups.
 *
 * @param DrawableId drawableId The drawable.
 * @return WeightEditRules The rules.
 */
fun EditorSession.weightEditRulesOf(drawableId: DrawableId): WeightEditRules = WeightEditRules(autoNormalize.value, lockedVertexGroupsOf(drawableId))

/**
 * Locks or unlocks one of [drawableId]'s vertex groups.
 *
 * @param DrawableId drawableId The drawable.
 * @param DeformerId deformerId The deformer the group is of.
 * @param Boolean    locked     True to lock it.
 */
fun EditorSession.setVertexGroupLocked(drawableId: DrawableId, deformerId: DeformerId, locked: Boolean) {
	val current = lockedVertexGroupsOf(drawableId)
	setLockedVertexGroups(drawableId, if (locked) current + deformerId else current - deformerId)
}

/**
 * Locks every vertex group of [drawableId].
 *
 * @param DrawableId drawableId The drawable.
 */
fun EditorSession.lockAllVertexGroups(drawableId: DrawableId) {
	setLockedVertexGroups(drawableId, groupDeformersOf(drawableId))
}

/**
 * Unlocks every vertex group of [drawableId].
 *
 * @param DrawableId drawableId The drawable.
 */
fun EditorSession.unlockAllVertexGroups(drawableId: DrawableId) {
	setLockedVertexGroups(drawableId, emptySet())
}

/**
 * Locks each unlocked vertex group of [drawableId] and unlocks each locked one.
 *
 * @param DrawableId drawableId The drawable.
 */
fun EditorSession.invertVertexGroupLocks(drawableId: DrawableId) {
	setLockedVertexGroups(drawableId, groupDeformersOf(drawableId) - lockedVertexGroupsOf(drawableId))
}

/**
 * The deformers [drawableId] has a vertex group of, in the skin's order.
 *
 * @param DrawableId drawableId The drawable.
 * @return Set<DeformerId> The deformers.
 */
private fun EditorSession.groupDeformersOf(drawableId: DrawableId): Set<DeformerId> =
	model.value.drawableOf(drawableId)?.skin?.influences.orEmpty().mapTo(LinkedHashSet()) { influence -> influence.deformerId }

/**
 * Gives [drawableId] a vertex group of [deformerId] with no vertex in it, as one undo step, and makes it the active
 * group.  Refused for a drawable with no mesh, a deformer the model lacks, the drawable's own parent, and a deformer
 * the drawable already has a group of.
 *
 * @param DrawableId drawableId The drawable.
 * @param DeformerId deformerId The deformer the group is of.
 * @return Boolean True when the group was added.
 */
fun EditorSession.addVertexGroup(drawableId: DrawableId, deformerId: DeformerId): Boolean {
	if (model.value.vertexGroupCandidates(drawableId).none { deformer -> deformer.id == deformerId }) {
		return false
	}

	mutate(WeightChange.AddGroup(drawableId, deformerId)) { model -> model.withSkin(drawableId, (model.drawableOf(drawableId)?.skin ?: SkinBinding(emptyList())).withGroup(deformerId)) }
	setActiveVertexGroup(drawableId, VertexGroupRef.OfDeformer(deformerId))

	return true
}

/**
 * Takes [deformerId]'s vertex group off [drawableId] as one undo step: what its members gave it goes back to the
 * parent, and their rest positions and keyed offsets under the deformer go with the group.  A lock does not hold a
 * group against being removed.
 *
 * @param DrawableId drawableId The drawable.
 * @param DeformerId deformerId The deformer the group is of.
 */
fun EditorSession.removeVertexGroup(drawableId: DrawableId, deformerId: DeformerId) {
	mutate(WeightChange.RemoveGroup(drawableId, deformerId)) { model -> model.withSkinEdited(drawableId) { _, skin, _ -> skin.withoutGroup(deformerId) } }
}

/**
 * Takes every vertex group off some drawables as one undo step, so that each is its parent's alone again.  As with
 * [removeVertexGroup], a lock does not hold a group.
 *
 * @param List<DrawableId> drawableIds The drawables.
 */
fun EditorSession.removeAllVertexGroups(drawableIds: List<DrawableId>) {
	mutate(WeightChange.RemoveAllGroups(drawableIds)) { model -> drawableIds.fold(model) { edited, drawableId -> edited.withSkin(drawableId, null) } }
}

/**
 * A model with the weight some vertices of a drawable give one of its groups set.
 *
 * @param PuppetModel     model      The model.
 * @param DrawableId      drawableId The drawable.
 * @param VertexGroupRef  group      The group.
 * @param IntArray        vertices   The vertices.
 * @param Float           weight     The weight.
 * @param FloatArray?     joinRests  Where each mesh vertex rests in the group's deformer's space, or null to set
 *                                   members alone.
 * @param WeightEditRules rules      How each vertex's other weights are treated.
 * @return PuppetModel The edited model, or [model] when nothing changes.
 */
internal fun weightAssigned(model: PuppetModel, drawableId: DrawableId, group: VertexGroupRef, vertices: IntArray, weight: Float, joinRests: FloatArray?, rules: WeightEditRules): PuppetModel =
	model.withSkinEdited(drawableId) { _, skin, vertexCount ->
		when (group) {
			VertexGroupRef.ParentShare -> skin.withParentWeights(vertices, vertexCount, rules.locked) { _, _ -> weight }
			is VertexGroupRef.OfDeformer -> skin.withGroupWeights(group.deformerId, vertices, vertexCount, rules, joinRests) { _, _ -> weight }
		}
	}

/**
 * Sets the weight [vertices] of [drawableId] give [group] (Assign) as one undo step, each vertex's other weights
 * settled by Auto Normalize and the drawable's locks as they stand, and puts the step on the operation strip with its
 * Weight row.  A changed row runs the edit again from where it started and becomes the weight the next Assign gives.
 *
 * Assigning to the parent's share scales the vertex's bone weights to what the parent leaves.  An edit that changes
 * nothing records nothing, and still shows its Weight row.
 *
 * @param DrawableId     drawableId The drawable.
 * @param VertexGroupRef group      The group to set the weight in.
 * @param IntArray       vertices   The vertices.
 * @param Float          weight     The weight, from 0 to 1.
 * @param FloatArray?    joinRests  Where each mesh vertex rests in the group's deformer's space, x then y, for the
 *                                  vertices that join the group; null sets the weight on its members alone.
 * @param String?        areaId     The area the strip shows in, or null.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.assignVertexWeights(drawableId: DrawableId, group: VertexGroupRef, vertices: IntArray, weight: Float, joinRests: FloatArray?, areaId: String? = null): Boolean {
	val rules = weightEditRulesOf(drawableId)

	return commitAdjustable(
		AdjustableOperationKind.AssignWeight,
		WeightChange.Assign(drawableId, group),
		areaId,
		assignParameters(weight),
		{ model -> weightAssigned(model, drawableId, group, vertices, weight, joinRests, rules) },
		{ parameters -> setVertexGroupWeight(assignedWeightOf(parameters, weight)) },
	) { model, parameters -> weightAssigned(model, drawableId, group, vertices, assignedWeightOf(parameters, weight), joinRests, rules) }
}

/**
 * Takes [vertices] of [drawableId] out of [deformerId]'s group as one undo step, each vertex's other weights settled
 * by Auto Normalize and the drawable's locks.  A locked group keeps its members.
 *
 * @param DrawableId drawableId The drawable.
 * @param DeformerId deformerId The deformer the group is of.
 * @param IntArray   vertices   The vertices to take out.
 */
fun EditorSession.removeVerticesFromGroup(drawableId: DrawableId, deformerId: DeformerId, vertices: IntArray) {
	val rules = weightEditRulesOf(drawableId)
	mutate(WeightChange.RemoveFromGroup(drawableId, deformerId)) { model -> model.withSkinEdited(drawableId) { _, skin, vertexCount -> skin.withoutMembers(deformerId, vertices, vertexCount, rules) } }
}

/**
 * Takes each target's vertices out of every group of its drawable that is not locked, as one undo step.
 *
 * @param List<WeightTarget> targets The drawables and their vertices.
 */
fun EditorSession.removeVerticesFromAllGroups(targets: List<WeightTarget>) {
	val lockedByDrawable = targets.associate { target -> target.drawableId to lockedVertexGroupsOf(target.drawableId) }

	mutate(WeightChange.RemoveFromAllGroups(targets.map { target -> target.drawableId })) { model ->
		targets.fold(model) { edited, target ->
			edited.withSkinEdited(target.drawableId) { _, skin, vertexCount -> skin.withoutMembersOfAnyGroup(target.vertices, vertexCount, lockedByDrawable.getValue(target.drawableId)) }
		}
	}
}

/**
 * Brings each target's vertices' bone weights to sum to 1 (Normalize All) as one undo step, so the parent keeps none
 * of them, and puts the step on the operation strip with its Lock Active row.  A locked group's weights stay, and
 * with [lockActive] so do each drawable's active group's.
 *
 * @param List<WeightTarget> targets    The drawables and their vertices.
 * @param Boolean            lockActive Whether each drawable's active group is held as a locked one is; by default as the
 *                                      rigger last set the row, and on before that.
 * @param String?            areaId     The area the strip shows in, or null.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.normalizeAllWeights(
	targets: List<WeightTarget>,
	lockActive: Boolean = lockActiveOf(adjustedRows(AdjustableOperationKind.NormalizeAllWeights), fallback = true),
	areaId: String? = null,
): Boolean {
	val lockedByDrawable = targets.associate { target -> target.drawableId to lockedVertexGroupsOf(target.drawableId) }
	val activeByDrawable = targets.associate { target -> target.drawableId to (activeVertexGroupOf(target.drawableId) as? VertexGroupRef.OfDeformer)?.deformerId }

	/**
	 * The model with the targets normalized.
	 *
	 * @param PuppetModel model      The model to normalize in.
	 * @param Boolean     holdActive Whether each active group is held.
	 * @return PuppetModel The normalized model.
	 */
	fun normalized(model: PuppetModel, holdActive: Boolean): PuppetModel =
		targets.fold(model) { edited, target ->
			val locked = lockedByDrawable.getValue(target.drawableId) + setOfNotNull(activeByDrawable.getValue(target.drawableId).takeIf { holdActive })

			edited.withSkinEdited(target.drawableId) { _, skin, vertexCount -> skin.normalizedAll(target.vertices, vertexCount, locked) }
		}

	return commitAdjustable(
		AdjustableOperationKind.NormalizeAllWeights,
		WeightChange.NormalizeAll(targets.map { target -> target.drawableId }),
		areaId,
		normalizeAllParameters(lockActive),
		{ model -> normalized(model, lockActive) },
	) { model, parameters -> normalized(model, lockActiveOf(parameters, lockActive)) }
}

/**
 * Holds each target's vertices to [limit] deformers each, its drawable's parent counted where a vertex leaves it
 * weight (Limit Total), as one undo step, and puts the step on the operation strip with its Limit row.  A vertex over
 * the limit keeps its largest weights, scaled to sum to 1 ([skinLimitedTo]).  Locks are not read.
 *
 * @param List<WeightTarget> targets     The drawables and their vertices.
 * @param Int                limit       The most deformers a vertex is left weighted to; by default as the rigger last set
 *                                       the row, and [WEIGHT_LIMIT_DEFAULT] before that.
 * @param String?            areaId      The area the strip shows in, or null.
 * @param SkinShareRule?     rule        What each limited skin is held to as well, or null for the limit alone.
 * @param Function           joinRestsOf Where each mesh vertex of a drawable rests in the space of a deformer whose group
 *                                       the rule has a vertex join, x then y, NaN for a vertex that cannot, or null when none can; asked again when a changed
 *                                       row runs the tool again, which may be after the model has moved on.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.limitTotalWeights(
	targets: List<WeightTarget>,
	limit: Int = weightLimitOf(adjustedRows(AdjustableOperationKind.LimitTotalWeights), fallback = WEIGHT_LIMIT_DEFAULT),
	areaId: String? = null,
	rule: SkinShareRule? = null,
	joinRestsOf: (DrawableId, DeformerId) -> FloatArray? = { _, _ -> null },
): Boolean {
	/**
	 * The model with the targets limited.
	 *
	 * @param PuppetModel model The model to limit in.
	 * @param Int         most  The limit.
	 * @return PuppetModel The limited model.
	 */
	fun limited(model: PuppetModel, most: Int): PuppetModel =
		targets.fold(model) { edited, target ->
			edited.withSkinEdited(target.drawableId) { drawable, _, _ -> edited.skinLimitedTo(drawable, target.vertices, most, rule) { deformerId -> joinRestsOf(target.drawableId, deformerId) } }
		}

	return commitAdjustable(
		AdjustableOperationKind.LimitTotalWeights,
		WeightChange.LimitTotal(targets.map { target -> target.drawableId }),
		areaId,
		limitTotalParameters(limit),
		{ model -> limited(model, limit) },
	) { model, parameters -> limited(model, weightLimitOf(parameters, limit)) }
}

/**
 * Commits a weight tool's edit as one undo step and puts it on the operation strip, where a changed row runs the tool
 * again from the model it started on.  An edit that changes nothing records nothing, and its rows show all the same:
 * the rigger sees that the tool ran, and a changed row that does change something records the step then.
 *
 * @param AdjustableOperationKind kind       Which tool it is.
 * @param WeightChange            change     The edit descriptor.
 * @param String?                 areaId     The area the strip shows in, or null.
 * @param List                    parameters The strip's rows as the tool first ran.
 * @param Function                run        The tool as it first ran, over the model.
 * @param Function                adjusted   Called with the rows once a changed row has landed, for a tool that keeps one itself
 *                                           ([RowMemory.OwnStore]).
 * @param Function                rerun      The tool under changed rows, over the model it started on.
 * @return Boolean True when a step was recorded.
 */
internal fun EditorSession.commitAdjustable(
	kind: AdjustableOperationKind,
	change: WeightChange,
	areaId: String?,
	parameters: List<OperatorParameter>,
	run: (PuppetModel) -> PuppetModel,
	adjusted: (List<OperatorParameter>) -> Unit = {},
	rerun: (PuppetModel, List<OperatorParameter>) -> PuppetModel,
): Boolean {
	val before = model.value
	mutate(change, run)
	val recorded = model.value !== before

	/**
	 * Runs the tool again under a record's rows and lands it.
	 *
	 * @param AdjustableOperation record The record with the rows the rigger set.
	 */
	fun adjust(record: AdjustableOperation) {
		if (amendLastCommit(record, rerun(record.baseSnapshot.model, record.parameters))) {
			adjusted(record.parameters)
		}
	}

	if (recorded) {
		registerAdjustableOperation(kind, model.value, areaId, parameters, ::adjust)
	} else {
		registerAdjustableOperationWithNoStep(kind, change, areaId, parameters, ::adjust)
	}

	return recorded
}

/**
 * The drawable whose vertex groups Assign, Remove, Select, and Deselect act on: the active mesh of an Edit session
 * over meshes, the one kind of session that holds a mesh.
 *
 * @return DrawableId? The drawable, or null outside such a session.
 */
fun EditorSession.weightEditDrawableId(): DrawableId? {
	val selection = meshSelection.value

	return if (selection.editsMeshes) selection.activeDrawableId else null
}

/**
 * The drawable whose vertex groups a panel lists and the group commands with no vertex to act on read, such as the
 * locks: the Edit session's active mesh, else the object selection's active drawable where it has a mesh.
 *
 * @return DrawableId? The drawable, or null when neither names one.
 */
fun EditorSession.vertexGroupDrawableId(): DrawableId? =
	weightEditDrawableId() ?: (selection.value.active as? SelectionTarget.Drawable)?.id?.takeIf { drawableId -> model.value.drawableOf(drawableId)?.mesh != null }

/**
 * One mesh and the group of it that Assign, Remove, Select, and Deselect act on.
 *
 * @property DrawableId     drawableId The mesh.
 * @property VertexGroupRef group      Its active group.
 */
class VertexGroupTarget(val drawableId: DrawableId, val group: VertexGroupRef)

/**
 * What Assign, Remove, Select, and Deselect act on where the session stands: the Edit session's active mesh and that
 * mesh's active group.  The one place that says so, for the commands and for whatever shows them.
 *
 * @return VertexGroupTarget? The mesh and its group, or null outside an Edit session over meshes.
 */
fun EditorSession.vertexGroupTarget(): VertexGroupTarget? {
	val drawableId = weightEditDrawableId() ?: return null
	val group = activeVertexGroupOf(drawableId) ?: return null

	return VertexGroupTarget(drawableId, group)
}

/**
 * Whether Assign has a group to set a weight in: a deformer's group that is not locked, or the parent's share of a
 * mesh that has a group for its bones to give way in.
 *
 * @return Boolean True when Assign applies.
 */
fun EditorSession.canAssignToVertexGroup(): Boolean {
	val target = vertexGroupTarget() ?: return false

	return when (val group = target.group) {
		VertexGroupRef.ParentShare -> model.value.drawableOf(target.drawableId)?.skin != null
		is VertexGroupRef.OfDeformer -> group.deformerId !in lockedVertexGroupsOf(target.drawableId)
	}
}

/**
 * Whether Remove has a group to take vertices out of: a deformer's group that is not locked.  The parent's share is
 * what is left, and has no members to take out.
 *
 * @return Boolean True when Remove applies.
 */
fun EditorSession.canRemoveFromVertexGroup(): Boolean {
	val target = vertexGroupTarget() ?: return false
	val group = target.group as? VertexGroupRef.OfDeformer ?: return false

	return group.deformerId !in lockedVertexGroupsOf(target.drawableId)
}

/**
 * Takes the active mesh's selected vertices out of its active group (Remove).
 */
fun EditorSession.removeSelectedFromVertexGroup() {
	val target = vertexGroupTarget() ?: return
	val group = target.group as? VertexGroupRef.OfDeformer ?: return

	removeVerticesFromGroup(target.drawableId, group.deformerId, selectedVerticesOf(target.drawableId))
}

/**
 * Adds the vertices in the active mesh's active group to the selection (Select).
 */
fun EditorSession.selectActiveVertexGroup() {
	vertexGroupTarget()?.let { target -> selectVertexGroup(target.drawableId, target.group) }
}

/**
 * Takes the vertices in the active mesh's active group out of the selection (Deselect).
 */
fun EditorSession.deselectActiveVertexGroup() {
	vertexGroupTarget()?.let { target -> deselectVertexGroup(target.drawableId, target.group) }
}

/**
 * Whether [drawableId] has a vertex group for a lock to hold.
 *
 * @param DrawableId drawableId The drawable.
 * @return Boolean True when it has at least one group.
 */
fun EditorSession.hasVertexGroups(drawableId: DrawableId): Boolean = model.value.drawableOf(drawableId)?.skin?.influences?.isNotEmpty() == true

/**
 * The skinned drawables the session stands on: an Edit session's skinned meshes, or the selected skinned drawables in
 * Object mode.
 *
 * @return List<Drawable> The drawables, in the model's order.
 */
fun EditorSession.selectedSkinnedDrawables(): List<Drawable> {
	val elementSelection = meshSelection.value
	val chosen: Set<DrawableId> =
		when {
			elementSelection.editsMeshes -> elementSelection.drawableIds.toSet()
			mode.value == EditorMode.Object -> selection.value.targets.mapNotNullTo(HashSet()) { target -> (target as? SelectionTarget.Drawable)?.id }
			else -> emptySet()
		}

	return if (chosen.isEmpty()) emptyList() else model.value.drawables.filter { drawable -> drawable.skin != null && drawable.id in chosen }
}

/**
 * Whether the tools over all of a vertex's weights have a skinned drawable to act on where the session stands.  It does
 * not ask whether a vertex is selected, so a menu can answer it without gathering any.
 *
 * @return Boolean True when [weightTargets] could name a drawable.
 */
fun EditorSession.hasWeightTargets(): Boolean = selectedSkinnedDrawables().isNotEmpty()

/**
 * The vertices of [drawableId] the Edit session's selection covers, whichever select mode it is in: a selected edge
 * covers its ends and a selected face its corners.
 *
 * @param DrawableId drawableId The drawable.
 * @return IntArray The vertices, in no set order; empty for a drawable the session does not edit.
 */
fun EditorSession.selectedVerticesOf(drawableId: DrawableId): IntArray {
	val owner = ElementOwner.Drawable(drawableId)
	val elements = meshSelection.value.elementsByOwner[owner].orEmpty()
	val topology = model.value.editTopologyOf(owner) ?: return IntArray(0)

	return MeshTopology.coveredVertexIndices(elements, topology).toIntArray()
}

/**
 * What the tools over all of a vertex's weights act on where the session stands.  In Edit mode over meshes: the
 * selected vertices of each skinned mesh in the session.  In Object mode: every vertex of each selected skinned
 * drawable.  A drawable with no skin, and one with no vertex to act on, is left out.
 *
 * @return List<WeightTarget> The targets, in the model's order.
 */
fun EditorSession.weightTargets(): List<WeightTarget> {
	val editsVertices = meshSelection.value.editsMeshes

	return selectedSkinnedDrawables()
		.map { drawable -> WeightTarget(drawable.id, if (editsVertices) selectedVerticesOf(drawable.id) else IntArray(drawable.mesh?.vertexCount ?: 0) { vertexIndex -> vertexIndex }) }
		.filter { target -> target.vertices.isNotEmpty() }
}

/**
 * The vertices in one of a drawable's groups: a deformer's members at any weight, 0 included, or for the parent's
 * share the vertices that leave the parent weight.
 *
 * @param Drawable       drawable The drawable.
 * @param VertexGroupRef group    The group.
 * @return Set<Int> The vertices.
 */
private fun membersOf(drawable: Drawable, group: VertexGroupRef): Set<Int> {
	val vertexCount = drawable.mesh?.vertexCount ?: return emptySet()
	val skin = drawable.skin

	return when (group) {
		VertexGroupRef.ParentShare -> (0 until vertexCount).filterTo(LinkedHashSet()) { vertexIndex -> skin == null || skin.parentWeightAt(vertexIndex) > 0f }
		is VertexGroupRef.OfDeformer -> skin?.influenceOf(group.deformerId)?.vertices?.filterTo(LinkedHashSet()) { vertexIndex -> vertexIndex in 0 until vertexCount }.orEmpty()
	}
}

/**
 * Adds the vertices in [group] to the Edit session's selection on [drawableId], as one undo step.  In edge or face
 * select mode an edge or a face joins once every vertex of it is selected or in the group.
 *
 * @param DrawableId     drawableId The drawable, a mesh of the Edit session.
 * @param VertexGroupRef group      The group whose vertices to select.
 */
fun EditorSession.selectVertexGroup(drawableId: DrawableId, group: VertexGroupRef) {
	val owner = ElementOwner.Drawable(drawableId)
	val selection = meshSelection.value

	if (owner !in selection.owners) {
		return
	}

	val drawable = model.value.drawableOf(drawableId) ?: return
	val topology = model.value.editTopologyOf(owner) ?: return
	val members = membersOf(drawable, group)
	val covered = MeshTopology.coveredVertexIndices(selection.elementsByOwner[owner].orEmpty(), topology) + members
	val elements: Set<MeshElement> =
		when (selection.selectMode) {
			MeshSelectMode.Vertex -> members.mapTo(LinkedHashSet()) { vertexIndex -> MeshElement.Vertex(vertexIndex) }
			MeshSelectMode.Edge -> MeshTopology.edgesWithBothEndpointsSelected(topology, covered)
			MeshSelectMode.Face -> MeshTopology.facesWithAllVerticesSelected(topology, covered)
		}

	setMeshSelection(MeshSelectionOps.box(selection, mapOf(owner to elements), additive = true))
}

/**
 * Adds every element at [vertices] to the Edit session's selection on [drawableId], as one undo step: the vertices
 * themselves, or in edge or face select mode every edge or face that has one of them, so none is left out for standing
 * alone.
 *
 * @param DrawableId drawableId The drawable, a mesh of the Edit session.
 * @param Set<Int>   vertices   The vertices, as indices into its mesh.
 */
fun EditorSession.selectElementsAt(drawableId: DrawableId, vertices: Set<Int>) {
	val owner = ElementOwner.Drawable(drawableId)
	val selection = meshSelection.value

	if (owner !in selection.owners) {
		return
	}

	val topology = model.value.editTopologyOf(owner) ?: return
	val elements: Set<MeshElement> =
		when (selection.selectMode) {
			MeshSelectMode.Vertex -> {
				vertices.mapTo(LinkedHashSet()) { vertexIndex -> MeshElement.Vertex(vertexIndex) }
			}

			MeshSelectMode.Edge -> {
				topology.edges.filterTo(LinkedHashSet()) { edge -> edge.endpointLow in vertices || edge.endpointHigh in vertices }
			}

			MeshSelectMode.Face -> {
				(0 until topology.faceCount)
					.filter { faceIndex -> topology.verticesOfFace(faceIndex).any { vertexIndex -> vertexIndex in vertices } }
					.mapTo(LinkedHashSet()) { faceIndex -> MeshElement.Face(faceIndex) }
			}
		}

	setMeshSelection(MeshSelectionOps.box(selection, mapOf(owner to elements), additive = true))
}

/**
 * Takes the vertices in [group] out of the Edit session's selection on [drawableId], as one undo step.  In edge or
 * face select mode an edge or a face leaves once any vertex of it is in the group.
 *
 * @param DrawableId     drawableId The drawable, a mesh of the Edit session.
 * @param VertexGroupRef group      The group whose vertices to deselect.
 */
fun EditorSession.deselectVertexGroup(drawableId: DrawableId, group: VertexGroupRef) {
	val owner = ElementOwner.Drawable(drawableId)
	val selection = meshSelection.value

	if (owner !in selection.owners) {
		return
	}

	val drawable = model.value.drawableOf(drawableId) ?: return
	val topology = model.value.editTopologyOf(owner) ?: return
	val members = membersOf(drawable, group)
	val leaving = selection.elementsByOwner[owner].orEmpty().filterTo(LinkedHashSet()) { element -> MeshTopology.coveredVertexIndices(setOf(element), topology).any { vertexIndex -> vertexIndex in members } }

	setMeshSelection(MeshSelectionOps.remove(selection, mapOf(owner to leaving)))
}