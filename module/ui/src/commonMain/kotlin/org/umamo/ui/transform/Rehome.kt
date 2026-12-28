package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionTarget
import org.umamo.edit.booleanValue
import org.umamo.edit.change.Change
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.change.RelationChange
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.property.withDrawableParentDeformer
import org.umamo.edit.structure.ParentingTargets
import org.umamo.edit.structure.RehomeParameterKeys
import org.umamo.edit.structure.commitDeletion
import org.umamo.edit.structure.deleteDeformer
import org.umamo.edit.structure.deleteTarget
import org.umamo.edit.structure.deletionTargets
import org.umamo.edit.structure.moveDeformer
import org.umamo.edit.structure.rehomeParameters
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withDeformerMoved
import org.umamo.edit.structure.withDrawablesDeleted
import org.umamo.edit.structure.withPartDeleted
import org.umamo.render.ChildrenRehomed
import org.umamo.render.RehomedChildren
import org.umamo.render.childrenRehomed
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import org.umamo.storage.UmamoLog

/*
 * Re-parenting and deleting without moving art.
 *
 * Whatever lives under a deformer is stored in that deformer's space, so giving it another parent - re-parenting a
 * drawable, re-nesting a deformer, deleting its parent so it falls to the grandparent - would move it.  Each moved
 * child is re-expressed in its new space instead (childrenRehomed), keyed motion included, so it rests where it
 * rested.  The conversion is :render's, which is why this sits in :ui beside the other transform lowerings.
 *
 * A re-parent registers on the operation strip with Keep in Place, so a rigger who wants the item to keep its numbers
 * and follow its new parent unchecks it.  A child that cannot be kept (its new parent folds over or cannot reach it)
 * still moves with the edit, and a notice and the log say so, since its art visibly moves.
 */

/**
 * Binds drawable [id] to [parentDeformerId] (null unbinds) as one undo step, keeping it where it rests - keyed
 * motion included - and registers the binding on the operation strip in [areaId] with Keep in Place.  Binding a
 * drawable to the parent it has changes nothing.
 *
 * @param DrawableId  id               The drawable to rebind.
 * @param DeformerId? parentDeformerId The deformer that deforms it, or null to unbind.
 * @param String?     areaId           The area the strip should show in, or null for nowhere.
 */
internal fun EditorSession.setDrawableParentKeepingRest(id: DrawableId, parentDeformerId: DeformerId?, areaId: String? = null) {
	setDrawablesParentKeepingRest(listOf(id), parentDeformerId, DrawableChange.SetParentDeformer(id, parentDeformerId), areaId)
}

/**
 * Binds every drawable of [ids] to [parentDeformerId] (null unbinds) as one undo step, [change], keeping each where it
 * rests - keyed motion included - and registers the binding on the operation strip in [areaId] with Keep in Place.
 * A drawable already bound there is left out; when every one is, nothing is recorded.
 *
 * @param List<DrawableId> ids              The drawables to rebind.
 * @param DeformerId?      parentDeformerId The deformer that deforms them, or null to unbind.
 * @param Change           change           The edit descriptor.
 * @param String?          areaId           The area the strip should show in, or null for nowhere.
 */
internal fun EditorSession.setDrawablesParentKeepingRest(ids: List<DrawableId>, parentDeformerId: DeformerId?, change: Change, areaId: String? = null) {
	val current = model.value
	val moving = ids.filter { id -> current.drawables.firstOrNull { candidate -> candidate.id == id }?.let { drawable -> drawable.parentDeformerId != parentDeformerId } == true }

	if (moving.isEmpty()) {
		return
	}

	rehomeAdjustable(change, RehomedChildren(drawables = moving), areaId) { base ->
		moving.fold(base) { bound, id -> bound.withDrawableParentDeformer(id, parentDeformerId, localPositions = null) }
	}
}

/**
 * Re-nests every deformer of [ids] under [newParentId] (null for the root), each appended among its new siblings, as
 * one undo step, [change], keeping each where it rests along with everything under it, and registers on the operation
 * strip in [areaId] with Keep in Place.  A deformer already under it is left out, and a move into its own subtree is
 * refused; when nothing moves, nothing is recorded.
 *
 * @param List<DeformerId> ids         The deformers to move.
 * @param DeformerId?      newParentId Their new parent, or null for the root.
 * @param Change           change      The edit descriptor.
 * @param String?          areaId      The area the strip should show in, or null for nowhere.
 */
internal fun EditorSession.moveDeformersKeepingRest(ids: List<DeformerId>, newParentId: DeformerId?, change: Change, areaId: String? = null) {
	val current = model.value
	val moving = ids.filter { id -> current.deformerById[id]?.let { deformer -> deformer.parent != newParentId } == true }

	if (moving.isEmpty()) {
		return
	}

	rehomeAdjustable(change, RehomedChildren(deformers = moving), areaId) { base ->
		moving.fold(base) { moved, id -> moved.withDeformerMoved(id, newParentId, null) }
	}
}

/**
 * Re-nests deformer [id] under [newParentId] (null for the root), before [beforeId] among its new siblings, as one
 * undo step.  A move to another parent keeps the deformer where it rests - its lattice or pivot, its keyed motion, and
 * so everything under it - and registers on the operation strip in [areaId] with Keep in Place; a reorder among its
 * siblings moves nothing and registers nothing.  A move into its own subtree is refused.
 *
 * @param DeformerId  id          The deformer to move.
 * @param DeformerId? newParentId Its new parent, or null for the root.
 * @param DeformerId? beforeId    The sibling it lands before, or null for the end.
 * @param String?     areaId      The area the strip should show in, or null for nowhere.
 */
internal fun EditorSession.moveDeformerKeepingRest(id: DeformerId, newParentId: DeformerId?, beforeId: DeformerId?, areaId: String? = null) {
	val deformer = model.value.deformerById[id] ?: return

	if (deformer.parent == newParentId) {
		moveDeformer(id, newParentId, beforeId)

		return
	}

	rehomeAdjustable(DeformerChange.Move(id, newParentId, beforeId), RehomedChildren(deformers = listOf(id)), areaId) { current ->
		current.withDeformerMoved(id, newParentId, beforeId)
	}
}

/**
 * Deletes the entity [target] names as one undo step (see deleteTarget).  A deleted deformer's direct children - its
 * drawables, warps, and rotations - fall to its parent kept where they rest, keyed motion included; one the parent
 * cannot keep in place still falls, and a notice and the log say how many moved.
 *
 * @param SelectionTarget target  The entity to delete.
 * @param Boolean         cascade For a part, true to delete the subtree, false to ungroup; ignored otherwise.
 */
internal fun EditorSession.deleteTargetKeepingRest(target: SelectionTarget, cascade: Boolean) {
	if (target !is SelectionTarget.Deformer) {
		deleteTarget(target, cascade) { unwrapped -> unwrapped }

		return
	}

	val before = model.value
	val children = before.childrenLeftBy(target.id)
	var rehome: ChildrenRehomed? = null
	deleteDeformer(target.id) { unwrapped -> childrenRehomed(before, unwrapped, children).also { kept -> rehome = kept }.model }
	rehome?.let { kept -> reportRehome(before, kept, "deleted ${target.id.raw}") }
}

/**
 * Deletes what the session's selection holds of drawables, warps, and bones as ONE undo step
 * ([EditorSession.deletionTargets]).  A deleted deformer's direct children fall to its parent kept where they rest,
 * keyed motion included, as when one is deleted from its Outliner row.  A child that cannot be kept still falls, and a
 * notice and the log say how many moved.
 *
 * @return Boolean True when a step was recorded.
 */
internal fun EditorSession.deleteSelectionKeepingRest(): Boolean {
	val targets = deletionTargets() ?: return false

	return deleteObjects(partIds = emptyList(), cascade = false, targets.drawableIds, targets.deformerIds)
}

/**
 * Deletes every entity of [targets] as ONE undo step, for an Outliner row's delete, which takes parts too.  What a
 * deleted deformer carried is kept in place as in [deleteTargetKeepingRest].
 *
 * @param Set<SelectionTarget> targets The entities to delete.
 * @param Boolean              cascade For the parts, true to delete each with its subtree, false to ungroup; the rest ignore it.
 */
internal fun EditorSession.deleteTargetsKeepingRest(targets: Set<SelectionTarget>, cascade: Boolean) {
	val single = targets.singleOrNull()

	if (single != null) {
		deleteTargetKeepingRest(single, cascade)

		return
	}

	val current = model.value
	deleteObjects(
		partIds = current.parts.map { part -> part.id }.filter { partId -> SelectionTarget.Part(partId) in targets },
		cascade = cascade,
		drawableIds = current.drawables.map { drawable -> drawable.id }.filter { drawableId -> SelectionTarget.Drawable(drawableId) in targets },
		deformerIds = current.deformers.map { deformer -> deformer.id }.filter { deformerId -> SelectionTarget.Deformer(deformerId) in targets },
	)
}

/**
 * Deletes the objects named as one undo step, and says which of what stays could not be kept in place.
 *
 * @param List<PartId>     partIds     The parts to delete.
 * @param Boolean          cascade     True to delete each part with its subtree, false to ungroup it.
 * @param List<DrawableId> drawableIds The drawables to delete.
 * @param List<DeformerId> deformerIds The warps and bones to delete.
 * @return Boolean True when a step was recorded.
 */
private fun EditorSession.deleteObjects(partIds: List<PartId>, cascade: Boolean, drawableIds: List<DrawableId>, deformerIds: List<DeformerId>): Boolean {
	val before = model.value
	val deleted = before.withObjectsDeletedKeepingRest(partIds, cascade, drawableIds, deformerIds)

	if (!commitDeletion(DrawableChange.DeleteObjects(drawableIds, deformerIds, partIds), deleted.model)) {
		return false
	}

	reportRehome(before, deleted, "deleted ${partIds.size} part(s), ${deformerIds.size} deformer(s), and ${drawableIds.size} drawable(s)")

	return true
}

/**
 * Takes out of the document everything [objects] holds, and nothing else, as one undo step.  A notice counts them.
 * What a cut deformer carried and was not cut stays where it rests, as in [deleteSelectionKeepingRest].
 *
 * @param ObjectCopy objects A copy of what is cut, taken from this session's current model.
 */
internal fun EditorSession.cutObjects(objects: ObjectCopy) {
	val before = model.value
	val cut = before.withObjectsDeletedKeepingRest(objects.model.parts.map { part -> part.id }, cascade = true, objects.model.drawables.map { drawable -> drawable.id }, objects.deformerIds)

	if (!commitDeletion(ClipboardChange.Cut(objects.targets.toList()), cut.model)) {
		return
	}

	emitNotice("notice.clipboard.cut", arguments = listOf(objects.targets.size.toString()))
	// Last, since a new notice takes the place of the one before: art that moved matters more than the count.
	reportRehome(before, cut, "cut ${objects.targets.size} object(s)")
}

/**
 * This model without the objects named, what a deleted deformer carried falling to its parent and kept where it rests.
 *
 * @param List<PartId>     partIds     The parts to delete.
 * @param Boolean          cascade     True to delete each part with everything in it, false to ungroup it.
 * @param List<DrawableId> drawableIds The drawables to delete.
 * @param List<DeformerId> deformerIds The warps and bones to delete.
 * @return ChildrenRehomed The model, and which of what stays could not be kept in place.
 */
private fun PuppetModel.withObjectsDeletedKeepingRest(partIds: List<PartId>, cascade: Boolean, drawableIds: List<DrawableId>, deformerIds: List<DeformerId>): ChildrenRehomed {
	val unconvertedDrawables = LinkedHashSet<DrawableId>()
	val unconvertedDeformers = LinkedHashSet<DeformerId>()
	// The art goes first, and then the deformers with the deepest first, by depth and not by the list's order, which a
	// re-parented deformer is at the end of.  Whatever a deformer still carries at its turn is then staying, so nothing
	// that is going away is re-expressed or counted among what could not be kept, and nothing that stays is measured
	// through a deformer that could not be.
	var current = partIds.fold(this) { model, partId -> model.withPartDeleted(partId, cascade) }.withDrawablesDeleted(drawableIds.toSet())

	for (deformerId in deformerIds.sortedByDescending { deformerId -> deformerChain(deformerId).size }) {
		val kept = childrenRehomed(current, current.withDeformerDeleted(deformerId, emptyMap()), current.childrenLeftBy(deformerId))
		unconvertedDrawables.addAll(kept.unconvertedDrawables)
		unconvertedDeformers.addAll(kept.unconvertedDeformers)
		current = kept.model
	}

	return ChildrenRehomed(current, unconvertedDrawables.toList(), unconvertedDeformers.toList())
}

/**
 * What falls to another parent when a deformer is deleted: its direct children.  The weights other drawables have on it
 * are not among them, since those go with it.
 *
 * @param DeformerId deformerId The deformer to be deleted.
 * @return RehomedChildren Its drawables that have a mesh, and its deformers.
 */
private fun PuppetModel.childrenLeftBy(deformerId: DeformerId): RehomedChildren =
	RehomedChildren(
		drawables = drawables.filter { drawable -> drawable.parentDeformerId == deformerId && drawable.mesh != null }.map { drawable -> drawable.id },
		deformers = deformers.filter { deformer -> deformer.parent == deformerId }.map { deformer -> deformer.id },
	)

/**
 * Puts the objects of [targets] under the parent it names, or at the root for none, as one undo step, each kept where
 * it rests with everything under it, and registers the step on the operation strip in [areaId] with Keep in Place.
 * Says near the cursor how many deformers were held back because the new parent sits inside them; with nothing else
 * to move that is all it does, and no step is recorded.
 *
 * @param ParentingTargets targets What moves, and where to ([EditorSession.setParentTargets],
 *   [EditorSession.clearParentTargets]).
 * @param String?          areaId  The area the strip should show in, or null for nowhere.
 */
internal fun EditorSession.setParentKeepingRest(targets: ParentingTargets, areaId: String?) {
	rehomeAdjustable(RelationChange.SetParent(targets.parentId, targets.targets), RehomedChildren(targets.drawableIds, targets.deformerIds), areaId) { base ->
		val withDrawables = targets.drawableIds.fold(base) { bound, drawableId -> bound.withDrawableParentDeformer(drawableId, targets.parentId, localPositions = null) }

		targets.deformerIds.fold(withDrawables) { moved, deformerId -> moved.withDeformerMoved(deformerId, targets.parentId, null) }
	}

	if (targets.heldBack > 0) {
		emitNotice("notice.parent.heldBack", NoticePlacement.NearCursor, listOf(targets.heldBack.toString()))
	}
}

/**
 * Commits a re-parent as one undo step with [children] kept where they rest, and registers it on the operation strip
 * in [areaId] with Keep in Place: a rerun from the step's base lands the conversion again, or the plain move when it
 * is unchecked.  A move [moved] refuses (answers its model back) records nothing.
 *
 * @param Change          change   The edit descriptor.
 * @param RehomedChildren children The items the move re-parents.
 * @param String?         areaId   The area the strip should show in, or null for nowhere.
 * @param Function        moved    The model with the move made and the moved items' numbers untouched.
 */
private fun EditorSession.rehomeAdjustable(change: Change, children: RehomedChildren, areaId: String?, moved: (PuppetModel) -> PuppetModel) {
	val before = model.value
	val unconverted = moved(before)

	if (unconverted === before) {
		return
	}

	val rehome = childrenRehomed(before, unconverted, children)
	mutate(change) { rehome.model }
	reportRehome(before, rehome, "re-parented")
	registerAdjustableOperation(AdjustableOperationKind.Reparent, model.value, areaId, rehomeParameters(keepInPlace = true)) { record ->
		val base = record.baseSnapshot.model
		val rerunMoved = moved(base)
		val landed =
			if (record.parameters.booleanValue(RehomeParameterKeys.KEEP_IN_PLACE, true)) {
				childrenRehomed(base, rerunMoved, children).also { kept -> reportRehome(base, kept, "re-parented") }.model
			} else {
				rerunMoved
			}
		amendLastCommit(record, landed)
	}
}

/**
 * Tells the rigger, near the cursor and in the log, which re-homed items could not be kept in place: one by its name,
 * several by their count.  Says nothing when every item was kept.
 *
 * @param PuppetModel     before The model the items were re-homed from, which names them.
 * @param ChildrenRehomed rehome The rehome.
 * @param String          action What re-homed them, for the log.
 */
internal fun EditorSession.reportRehome(before: PuppetModel, rehome: ChildrenRehomed, action: String) {
	val names =
		rehome.unconvertedDrawables.map { drawableId -> before.drawables.firstOrNull { drawable -> drawable.id == drawableId }?.name ?: drawableId.raw } +
			rehome.unconvertedDeformers.map { deformerId -> before.deformerById[deformerId]?.name ?: deformerId.raw }

	if (names.isEmpty()) {
		return
	}

	UmamoLog.warn("$action; ${names.size} item(s) re-homed without keeping their place: " + names.joinToString())

	if (names.size == 1) {
		emitNotice("notice.reparent.placeNotKept", arguments = listOf(names.single()))
	} else {
		emitNotice("notice.reparent.placesNotKept", arguments = listOf(names.size.toString()))
	}
}