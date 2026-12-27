package org.umamo.edit.structure

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.Change
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel

/*
 * The commit side of creating a deformer over the selection, a warp or a bone.  Building it - placed in its parent's
 * space, the wrapped items kept in place under it - needs the evaluator, which :edit cannot see, so the caller computes
 * the created model and this records it.
 */

/**
 * Commits a created deformer as ONE undo step with the deformer alone selected and active, as a new object becomes
 * the selection.  A model that changed nothing records nothing.
 *
 * @param Change      change     The edit descriptor.
 * @param PuppetModel created    The model with the deformer created and the wrapped items kept in place under it.
 * @param DeformerId  deformerId The new deformer.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.commitDeformerCreation(change: Change, created: PuppetModel, deformerId: DeformerId): Boolean {
	if (created === model.value) {
		return false
	}

	val deformer = SelectionTarget.Deformer(deformerId)
	commitStep(change, model = created, selection = Selection(setOf(deformer), deformer))

	return true
}