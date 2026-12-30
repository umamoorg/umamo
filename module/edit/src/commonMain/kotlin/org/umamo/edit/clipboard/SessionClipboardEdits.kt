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
 * Commits pasted objects as one undo step and selects the created items (or joins pasted editable bones while in bone
 * edit mode).
 *
 * @param PastedObjects pasted   Result of the paste operation.
 * @param Change        change   Undo history label.
 * @param PuppetModel   newModel Resulting model, optionally with newly packed art.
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
 * Commits pasted vertices as one undo step and selects them.
 *
 * @param VertexPaste paste       Prepared vertex paste.
 * @param Function    joinRestsOf Rest-position provider used to build [paste].
 * @param Function    place       Maps the edited model and first pasted vertex index to the placed model.
 * @return Boolean Whether the step was recorded.
 */
fun EditorSession.commitVerticesPasted(
	paste: VertexPaste,
	joinRestsOf: (DeformerId) -> FloatArray? = { null },
	place: (edited: PuppetModel, firstPasted: Int) -> PuppetModel,
): Boolean = commitMeshTopology("change.mesh.paste", paste.drawableId, paste.result, joinRestsOf, placed = { edited -> place(edited, paste.firstPasted) })

/**
 * Amends the previous vertex-paste step with an updated result from the operation settings strip.
 *
 * @param AdjustableOperation record      Record of the original paste step.
 * @param VertexPaste         paste       Updated paste built from [record]'s base snapshot.
 * @param Function            joinRestsOf Rest-position provider used to build [paste].
 * @param Function            place       Maps the edited model and first pasted vertex index to the placed model.
 * @return Boolean Whether the amendment succeeded.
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