package org.umamo.edit.clipboard

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.AdjustableOperation
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.WHOLE_BONE
import org.umamo.edit.change.Change
import org.umamo.edit.isSessionOwner
import org.umamo.edit.mesh.commitMeshTopology
import org.umamo.edit.mesh.topologyEdited
import org.umamo.edit.toSelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel

/**
 * Commits a paste as one undo step and selects everything it made, so that a following Grab moves all of it.  What a
 * pasted part holds is selected too, since a transform passes over the part itself.
 *
 * While bones are edited, what it made joins them with head and tail selected, and what was selected before stays part of
 * the object selection.  A bone the default pose does not draw cannot be edited, so that one is only added to the model.
 *
 * @param PastedObjects pasted   What the paste made.
 * @param Change        change   What the step is recorded as.
 * @param PuppetModel   newModel The session's model with the objects in it: the one [pasted] holds, or that one with
 *   its art packed.
 */
fun EditorSession.commitObjectsPasted(pasted: PastedObjects, change: Change, newModel: PuppetModel = pasted.model) {
	val editedBefore = meshSelection.value

	if (mode.value != EditorMode.Edit || !editedBefore.editsBones) {
		val newSelection = Selection(pasted.copies.values.toSet(), pasted.active)
		elementMemory.rememberActiveOwnerOf(newModel, newSelection)
		commitStep(change, model = newModel, selection = newSelection)

		return
	}

	val joining = pasted.deformerCopies.values.map { boneId -> ElementOwner.Bone(boneId) }.filter { owner -> isSessionOwner(newModel, owner, EditorMode.Edit, pose.value) }
	val activeBone = joining.firstOrNull { owner -> owner.toSelectionTarget() == pasted.active } ?: joining.lastOrNull()

	if (activeBone == null) {
		commitStep(change, model = newModel)

		return
	}

	val newSelection = Selection(selection.value.targets + joining.map { owner -> owner.toSelectionTarget() }, activeBone.toSelectionTarget())
	elementMemory.rememberActiveOwnerOf(newModel, newSelection)
	commitStep(
		change,
		model = newModel,
		selection = newSelection,
		meshSelection =
			MeshSelection(
				owners = editedBefore.owners + joining,
				activeOwner = activeBone,
				selectMode = MeshSelectMode.Vertex,
				elementsByOwner = joining.associateWith { WHOLE_BONE },
				activeElement = ActiveMeshElement(activeBone, MeshElement.Vertex(BONE_TAIL_VERTEX)),
			),
	)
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

/**
 * Lands a paste of vertices that a changed row of the strip had worked out again, over the step of the first one, and
 * selects them.
 *
 * @param AdjustableOperation record      The record of the first paste.
 * @param VertexPaste         paste       The paste, into the model that one started from.
 * @param Function            joinRestsOf The rests [paste] was worked out with.
 * @param Function            place       Puts the pasted vertices where they are to be drawn, as in [commitVerticesPasted].
 * @return Boolean True when it landed.
 */
fun EditorSession.amendVerticesPasted(
	record: AdjustableOperation,
	paste: VertexPaste,
	joinRestsOf: (DeformerId) -> FloatArray? = { null },
	place: (edited: PuppetModel, firstPasted: Int) -> PuppetModel,
): Boolean {
	val (newModel, newSelection) = topologyEdited(record.baseSnapshot.model, paste.drawableId, paste.result, joinRestsOf) { edited -> place(edited, paste.firstPasted) } ?: return false

	return amendLastCommit(record, newModel, meshSelection = newSelection)
}