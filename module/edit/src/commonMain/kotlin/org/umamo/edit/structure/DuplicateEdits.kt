package org.umamo.edit.structure

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.clipboard.PasteLanding
import org.umamo.edit.clipboard.PastedObjects
import org.umamo.edit.clipboard.commitObjectsPasted
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.withObjectsPasted
import org.umamo.edit.toSelectionTarget
import org.umamo.runtime.model.PuppetModel

/**
 * Duplicates [targets] beside their originals using [objectCopyOf] and [withObjectsPasted],
 * keeping internal links among the copies.
 *
 * @param Collection<SelectionTarget> targets Objects to duplicate, in numbering order.
 * @param SelectionTarget?            active  Target whose copy should become active.
 * @return PastedObjects? The updated model and copy metadata, or null if nothing is copyable.
 */
fun PuppetModel.withObjectsDuplicated(targets: Collection<SelectionTarget>, active: SelectionTarget? = null): PastedObjects? {
	val objects = objectCopyOf(targets, active) ?: return null

	// All originals remain in the model, so no parent needs rehoming.
	return withObjectsPasted(objects, PasteLanding.BesideOriginals()) { _, unwrapped, _ -> unwrapped }
}

/**
 * Duplicates all selected parts, meshed drawables, warps, and bones in Object mode as one undo
 * step, leaving the copies selected.
 *
 * @return List<SelectionTarget> Created copies, or empty if nothing was eligible.
 */
fun EditorSession.duplicateSelectedObjects(): List<SelectionTarget> {
	if (mode.value != EditorMode.Object) {
		return emptyList()
	}

	val selected = selection.value
	val duplicated = model.value.withObjectsDuplicated(selected.targets, selected.active) ?: return emptyList()
	commitObjectsPasted(duplicated, DrawableChange.Duplicate(duplicated.drawableCopies.values.toList(), duplicated.deformerCopies.values.toList(), duplicated.partCopies.values.toList()))

	return duplicated.copies.values.toList()
}

/**
 * Duplicates bones whose head and tail are both selected in Edit mode as one undo step,
 * selecting the copies' points.  Emits a notice when no whole bone is selected.
 *
 * @return Boolean True if copies were made.
 */
fun EditorSession.duplicateSelectedBones(): Boolean {
	val session = meshSelection.value

	if (mode.value != EditorMode.Edit || !session.editsBones) {
		return false
	}

	val duplicated = model.value.withObjectsDuplicated(session.wholeBoneIds.map { boneId -> SelectionTarget.Deformer(boneId) }, session.activeOwner?.toSelectionTarget())

	if (duplicated == null) {
		emitNotice("notice.edit.boneDuplicateNeedsWhole", NoticePlacement.NearCursor)

		return false
	}

	commitObjectsPasted(duplicated, DrawableChange.Duplicate(emptyList(), duplicated.deformerCopies.values.toList()))

	return true
}