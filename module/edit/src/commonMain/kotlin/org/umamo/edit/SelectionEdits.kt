package org.umamo.edit

import org.umamo.edit.change.EditorStateChange
import org.umamo.runtime.eval.boneDrawnAt
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.meshOf

/*
 * Selection operations over the session: the select-mode switch of the modes that edit elements (Edit and Pose),
 * Select All and Invert over elements or objects, their by-kind object variants, and the Alt+Q switch of the edited
 * owner or onto a bone.  Each records one undo step through the session's selection setters or commitStep; none is a
 * document edit, so none marks the document dirty.
 */

/**
 * Switches the select mode (vertex / edge / face, or a lattice's points / grid lines / cells) as its own undo step,
 * converting the stored selection into the new domain ([MeshSelectionOps.changeSelectMode]); the conversion is lossy
 * by design, so the snapshot is what makes it recoverable.  A no-op in a mode that edits no elements
 * ([editsElements]), so the bound 1 / 2 / 3 commands need no context guard of their own, and over bones, which
 * select by their points alone.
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
 * Selects every element of every session owner in the current select mode (Blender's Select All) as
 * one undo step.  A no-op in a mode that edits no elements, or when the session holds no owners - so the bound
 * command stays mode-agnostic (it dispatches to [selectAllObjects] where whole objects are selected).  Not a document
 * edit.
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
 * Inverts every session owner's element selection within the current select mode (Blender's Ctrl+I) as
 * one undo step.  A no-op in a mode that edits no elements, or when the session holds no owners.  Not a document
 * edit.
 */
fun EditorSession.invertMeshSelection() {
	if (!mode.value.editsElements) {
		return
	}

	val current = meshSelection.value
	val model = model.value
	setMeshSelection(MeshSelectionOps.invert(current) { owner -> model.editTopologyOf(owner) })
}

/**
 * Whether the session selects whole objects where it stands ([EditorMode.selectsObjects]): what the bound Select All
 * and Invert dispatch on, to the object commands here and to the element ones otherwise.
 */
val EditorSession.selectsObjects: Boolean get() = mode.value.selectsObjects(meshSelection.value)

/**
 * The deformers Pose mode poses now, which is what "the selected deformers" means there: the warps whose lattices the
 * session holds, or, while whole bones are selected in their place ([selectsObjects]), the selected bones the pose
 * draws.  None outside Pose mode.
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
	val valueOf = puppet.poseValueLookup(shownPose)

	return selection.value.targets.mapNotNull { target -> (target as? SelectionTarget.Deformer)?.id?.takeIf { deformerId -> puppet.boneDrawnAt(deformerId, valueOf) } }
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
 * Selects every selectable entity the mode selects whole (Select All over objects) as one undo step: every entity in
 * Object mode, every bone in Pose mode.  A no-op where whole objects are not what is selected ([selectsObjects]) -
 * so the bound command stays mode-agnostic (it dispatches to [selectAllMeshElements] there).  Not a document edit.
 */
fun EditorSession.selectAllObjects() {
	if (!selectsObjects) {
		return
	}

	val onlyKind = mode.value.onlyObjectKind
	setSelection(if (onlyKind == null) SelectionOps.selectAll(selection.value, model.value) else SelectionOps.selectAllOfKind(selection.value, model.value, onlyKind))
}

/**
 * Inverts the object selection over every selectable entity the mode selects whole (Ctrl+I over objects) as one undo
 * step: every entity in Object mode, and in Pose mode the bones alone, with whatever else is selected left as it is.
 * A no-op where whole objects are not what is selected.  Not a document edit.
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
 * Re-seeds the session onto one owner (Alt+Q's switch) as ONE undo step covering both selections: the session's
 * owners become just [owner], and the OBJECT selection moves onto the same item, so leaving the mode keeps the
 * switched item instead of reviving the selection the mode was entered with.  A no-op unless [owner] can join a
 * session in the current mode ([isSessionOwner]).
 *
 * Built as one combined push, never chained setSelection + setMeshSelection: each of those snapshots the OTHER
 * selection's pre-change value, which would tear the pair across two undo steps.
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
 * Leaves the lattice being posed for the bone [boneId] (Alt+Q's switch onto a bone in Pose mode) as ONE undo step
 * covering both selections, as [switchEditOwner] moves between owners: the object selection becomes the bone alone
 * and the session gives up its owners, so whole bones are what is selected from there ([selectsObjects]).  Each
 * owner's element selection is kept for the next time it is posed.  A no-op outside Pose mode, and for a bone the
 * pose does not draw.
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
 * Alt+Q's switch onto [target], whichever it names: a bone in Pose mode is posed whole ([switchPoseToBone]), and a
 * mesh, a lattice, or in Edit mode a bone becomes the session's one owner ([switchEditOwner]).  The one entry the
 * pick under the pointer and a row of the overlap picker both take, so the two cannot switch differently.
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