package org.umamo.edit.clipboard

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.Change

/**
 * Whether the selection holds anything a copy takes ([objectCopyOf]).
 *
 * @return Boolean True when it does.
 */
fun EditorSession.canCopyObjects(): Boolean {
	val puppet = model.value

	return selection.value.targets.any { target ->
		when (target) {
			is SelectionTarget.Part -> target.id in puppet.partById
			is SelectionTarget.Drawable -> puppet.drawables.any { drawable -> drawable.id == target.id && drawable.mesh != null }
			is SelectionTarget.Deformer -> target.id in puppet.deformerById
		}
	}
}

/**
 * Commits a paste as one undo step and selects everything it made, so that a following Grab moves all of it.  What a
 * pasted part holds is selected too, since a transform passes over the part itself.
 *
 * @param PastedObjects pasted The session's model with the objects in it.
 * @param Change        change What the step is recorded as.
 */
fun EditorSession.commitObjectsPasted(pasted: PastedObjects, change: Change) {
	val newSelection = Selection(pasted.copies.values.toSet(), pasted.active)
	elementMemory.rememberActiveOwnerOf(pasted.model, newSelection)
	commitStep(change, model = pasted.model, selection = newSelection)
}