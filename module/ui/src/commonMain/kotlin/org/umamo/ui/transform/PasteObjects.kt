package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.clipboard.DroppedReference
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.commitObjectsPasted
import org.umamo.edit.clipboard.pasteLandingFor
import org.umamo.edit.clipboard.withObjectsPasted
import org.umamo.storage.UmamoLog

/**
 * Pastes [objects] where the active object says ([pasteLandingFor]), as one undo step, and selects what that made.  A
 * notice counts them, and says when a link to something deleted could not be kept; the log names each.
 *
 * @param ObjectCopy                            objects   The objects, copied from this session's document.
 * @param Map<SelectionTarget, SelectionTarget> lastPaste What the last paste of them made of each, or empty.
 * @return Map<SelectionTarget, SelectionTarget> What this paste made of each.
 */
internal fun EditorSession.pasteObjects(objects: ObjectCopy, lastPaste: Map<SelectionTarget, SelectionTarget>): Map<SelectionTarget, SelectionTarget> {
	val pasted = model.value.withObjectsPasted(objects, pasteLandingFor(objects, selection.value.active, lastPaste)) { _, unwrapped, _ -> unwrapped }
	commitObjectsPasted(pasted, ClipboardChange.Paste(pasted.copies.values.toList()))
	pasted.droppedReferences.forEach { dropped -> UmamoLog.warn("paste: ${describeDroppedReference(dropped)}") }

	val count = pasted.copies.size.toString()

	if (pasted.droppedReferences.isEmpty()) {
		emitNotice("notice.clipboard.pasted", arguments = listOf(count))
	} else {
		emitNotice("notice.clipboard.pastedWithoutLinks", arguments = listOf(count, pasted.droppedReferences.size.toString()))
	}

	return pasted.copies
}

/**
 * Words a link a paste could not keep, for the log.
 *
 * @param DroppedReference dropped The link.
 * @return String What it was, by id.
 */
private fun describeDroppedReference(dropped: DroppedReference): String =
	when (dropped) {
		is DroppedReference.Mask -> "${describeTarget(dropped.pasted)} is no longer clipped by ${describeTarget(dropped.mask)}, which is not in the document"
		is DroppedReference.Weights -> "drawable '${dropped.pasted.raw}' lost its weights to '${dropped.deformer.raw}', which is not in the document"
	}

/**
 * Words an object for the log.
 *
 * @param SelectionTarget target The object.
 * @return String Its kind and id.
 */
private fun describeTarget(target: SelectionTarget): String =
	when (target) {
		is SelectionTarget.Part -> "part '${target.id.raw}'"
		is SelectionTarget.Drawable -> "drawable '${target.id.raw}'"
		is SelectionTarget.Deformer -> "deformer '${target.id.raw}'"
	}