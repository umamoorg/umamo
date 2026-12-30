package org.umamo.edit

import org.umamo.edit.change.EditorStateChange
import org.umamo.runtime.eval.boneDrawnAt
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.meshOf

/*
 * Selection operations on [EditorSession].  None modifies the document or marks it dirty.
 */

/**
 * Switches element select mode as one undo step, converting the selection via
 * [MeshSelectionOps.changeSelectMode].  No-op outside element-editing modes or when editing bones.
 *
 * @param MeshSelectMode selectMode The new select mode.
 */
fun EditorSession.setMeshSelectMode(selectMode: MeshSelectMode) {
	if (!mode.value.editsElements || meshSelection.value.editsBones) {
		return
	}

	val current = meshSelection.value
	val model = model.value
	val converted =
		MeshSelectionOps.changeSelectMode(current, selectMode) { owner ->
			model.editTopologyOf(owner)
		}

	if (converted == current) {
		return
	}

	commitStep(EditorStateChange.MeshSelectModeChanged(selectMode), meshSelection = converted)
}

/**
 * Selects every element of every session owner in the current select mode as one undo step.
 * No-op outside element-editing modes or with no owners.
 */
fun EditorSession.selectAllMeshElements() {
	if (!mode.value.editsElements) {
		return
	}

	val current = meshSelection.value
	val model = model.value
	setMeshSelection(MeshSelectionOps.selectAll(current) { owner -> model.editTopologyOf(owner) })
}

/**
 * Inverts every session owner's element selection in the current select mode as one undo step.
 * No-op outside element-editing modes or with no owners.
 */
fun EditorSession.invertMeshSelection() {
	if (!mode.value.editsElements) {
		return
	}

	val current = meshSelection.value
	val model = model.value
	setMeshSelection(MeshSelectionOps.invert(current) { owner -> model.editTopologyOf(owner) })
}

/** Whether the session currently selects whole objects ([EditorMode.selectsObjects]). */
val EditorSession.selectsObjects: Boolean get() = mode.value.selectsObjects(meshSelection.value)

/**
 * Returns the deformers currently posed in Pose mode (session warp lattices, or selected drawn bones
 * when [selectsObjects] is true).  Empty outside Pose mode.
 *
 * @return List<DeformerId> The posed deformers, in session or selection order.
 */
fun EditorSession.posedDeformerIds(): List<DeformerId> {
	if (mode.value != EditorMode.Pose) {
		return emptyList()
	}

	if (!selectsObjects) {
		return meshSelection.value.deformerIds
	}

	val puppet = model.value

	return selectedBonesDrawnAt(selection.value, puppet, puppet.poseValueLookup(shownPose))
}

/**
 * Whether the session selects [target] whole where it stands: an object of a kind the mode selects
 * ([EditorMode.selectsObjectsOf]).  What a viewport pick keeps of what is under the pointer, beside whether the
 * object can be selected at all.
 *
 * @param SelectionTarget target The object.
 * @return Boolean True when a click, a box, or a brush may take it whole.
 */
fun EditorSession.selectsWhole(target: SelectionTarget): Boolean =
	model.value.selectableKindOf(target)?.let { kind -> mode.value.selectsObjectsOf(kind, meshSelection.value) } ?: false

/**
 * Selects every entity the current mode selects whole as one undo step.
 * No-op when [selectsObjects] is false.
 */
fun EditorSession.selectAllObjects() {
	if (!selectsObjects) {
		return
	}

	val onlyKind = mode.value.onlyObjectKind
	setSelection(if (onlyKind == null) SelectionOps.selectAll(selection.value, model.value) else SelectionOps.selectAllOfKind(selection.value, model.value, onlyKind))
}

/**
 * Inverts object selection over entities the current mode selects whole as one undo step.
 * No-op when [selectsObjects] is false.
 */
fun EditorSession.invertObjectSelection() {
	if (!selectsObjects) {
		return
	}

	val onlyKind = mode.value.onlyObjectKind
	setSelection(if (onlyKind == null) SelectionOps.invert(selection.value, model.value) else SelectionOps.invertKind(selection.value, model.value, onlyKind))
}

/**
 * Replaces the object selection with every selectable entity of one kind (Select All of Type) as one undo step.
 * A no-op where the mode does not select that kind whole ([EditorMode.selectsObjectsOf]).  Not a document edit.
 *
 * @param SelectableKind kind The kind to select.
 */
fun EditorSession.selectAllObjectsOfKind(kind: SelectableKind) {
	if (!mode.value.selectsObjectsOf(kind, meshSelection.value)) {
		return
	}

	setSelection(SelectionOps.selectAllOfKind(selection.value, model.value, kind))
}

/**
 * Inverts the object selection within one kind (Invert Selection of Type) as one undo step, leaving every other
 * kind's selected entities alone.  A no-op where the mode does not select that kind whole.  Not a document edit.
 *
 * @param SelectableKind kind The kind to invert.
 */
fun EditorSession.invertObjectSelectionOfKind(kind: SelectableKind) {
	if (!mode.value.selectsObjectsOf(kind, meshSelection.value)) {
		return
	}

	setSelection(SelectionOps.invertKind(selection.value, model.value, kind))
}

/**
 * Switches the session to [owner] and updates object selection in one combined undo step (Alt+Q).
 * No-op if [owner] cannot join a session in the current mode.
 *
 * @param ElementOwner owner The mesh, lattice, or bone to edit next.
 */
fun EditorSession.switchEditOwner(owner: ElementOwner) {
	val model = model.value

	if (!isSessionOwner(model, owner, mode.value, shownPose)) {
		return
	}

	val carriedSelectMode = elementMemory.selectModeCarriedFrom(meshSelection.value)
	elementMemory.stash(meshSelection.value)
	elementMemory.lastActiveOwner = owner
	val newObjectSelection = SelectionOps.replace(owner.toSelectionTarget())
	val switched = MeshSelection.editing(listOf(owner))
	val newMeshSelection = elementMemory.restore(switched.copy(selectMode = switched.selectModeFor(carriedSelectMode)), model)

	if (newObjectSelection == selection.value && newMeshSelection == meshSelection.value) {
		return
	}

	commitStep(EditorStateChange.MeshSelectionChanged, selection = newObjectSelection, meshSelection = newMeshSelection)
}

/**
 * Switches Pose mode from a lattice onto [boneId] in one combined undo step (Alt+Q), preserving
 * each owner's element selection for later return.  No-op outside Pose mode or for undrawn bones.
 *
 * @param DeformerId boneId The bone to pose.
 */
fun EditorSession.switchPoseToBone(boneId: DeformerId) {
	val model = model.value

	if (mode.value != EditorMode.Pose || !model.boneDrawnAt(boneId, model.poseValueLookup(shownPose))) {
		return
	}

	val newObjectSelection = SelectionOps.replace(SelectionTarget.Deformer(boneId))
	val newMeshSelection = MeshSelection(selectMode = meshSelection.value.selectMode)

	if (newObjectSelection == selection.value && newMeshSelection == meshSelection.value) {
		return
	}

	elementMemory.stash(meshSelection.value)
	elementMemory.rememberActiveOwnerOf(model, newObjectSelection)
	commitStep(EditorStateChange.MeshSelectionChanged, selection = newObjectSelection, meshSelection = newMeshSelection)
}

/**
 * Dispatches Alt+Q onto [target]: whole bones in Pose mode go to [switchPoseToBone], and all other
 * valid targets go to [switchEditOwner].
 *
 * @param SelectionTarget target What to edit or pose next.
 */
fun EditorSession.switchOwnerTo(target: SelectionTarget) {
	if (mode.value == EditorMode.Pose && target is SelectionTarget.Deformer && model.value.selectableKindOf(target) == SelectableKind.RotationDeformer) {
		switchPoseToBone(target.id)

		return
	}

	model.value.editOwnerOf(target)?.let { owner -> switchEditOwner(owner) }
}