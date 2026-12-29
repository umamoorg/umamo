package org.umamo.edit.clipboard

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.change.Change
import org.umamo.edit.mesh.commitMeshTopology
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel

/**
 * Commits a paste as one undo step and selects everything it made, so that a following Grab moves all of it.  What a
 * pasted part holds is selected too, since a transform passes over the part itself.
 *
 * @param PastedObjects pasted   What the paste made.
 * @param Change        change   What the step is recorded as.
 * @param PuppetModel   newModel The session's model with the objects in it: the one [pasted] holds, or that one with
 *   its art packed.
 */
fun EditorSession.commitObjectsPasted(pasted: PastedObjects, change: Change, newModel: PuppetModel = pasted.model) {
	val newSelection = Selection(pasted.copies.values.toSet(), pasted.active)
	elementMemory.rememberActiveOwnerOf(newModel, newSelection)
	commitStep(change, model = newModel, selection = newSelection)
}

/**
 * Commits a paste of vertices as one undo step and selects them.
 *
 * @param VertexPaste paste       The paste.
 * @param Function    joinRestsOf The rests [paste] was worked out with.
 * @param Function    place       Given the model with the pasted vertices in the mesh, and the index of the first of them,
 *   the model with each where it is to be drawn.
 * @return Boolean True when the step was recorded.
 */
fun EditorSession.commitVerticesPasted(
	paste: VertexPaste,
	joinRestsOf: (DeformerId) -> FloatArray? = { null },
	place: (edited: PuppetModel, firstPasted: Int) -> PuppetModel,
): Boolean = commitMeshTopology("change.mesh.paste", paste.drawableId, paste.result, joinRestsOf, placed = { edited -> place(edited, paste.firstPasted) })