package org.umamo.edit.structure

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.NoticePlacement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.clipboard.PastedObjects
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.clipboard.withObjectsPasted
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.boneId

/**
 * Duplicates the objects [targets] names, by the rule a copy and a paste follow ([objectCopyOf], [withObjectsPasted]):
 * each copy takes the next free number and sits right after its original, and the links among the copies stay among the
 * copies.
 *
 * @param Collection<SelectionTarget> targets The objects, in the order their copies are numbered.
 * @return PastedObjects? The model with the copies, or null when [targets] names nothing that can be copied.
 */
fun PuppetModel.withObjectsDuplicated(targets: Collection<SelectionTarget>): PastedObjects? {
	val objects = objectCopyOf(targets) ?: return null

	// Every original is still here, so no parent is gone and nothing has to be kept in place.
	return withObjectsPasted(objects) { _, unwrapped, _ -> unwrapped }
}

/**
 * Duplicates every selected meshed drawable, warp, and bone (Object-mode Shift+D) as ONE undo step
 * ([withObjectsDuplicated]), and selects the copies so the caller's following Grab pulls them away under the pointer,
 * Blender-style.  A selected part is left out.
 *
 * @return List<SelectionTarget> The created copies (empty when nothing was eligible).
 */
fun EditorSession.duplicateSelectedObjects(): List<SelectionTarget> {
	if (mode.value != EditorMode.Object) {
		return emptyList()
	}

	val selected = selection.value
	val duplicated = model.value.withObjectsDuplicated(selected.targets.filterNot { target -> target is SelectionTarget.Part }) ?: return emptyList()
	val drawableCopies = duplicated.drawableCopies.values.toList()
	val deformerCopies = duplicated.deformerCopies.values.toList()
	val copies = drawableCopies.map { copyId -> SelectionTarget.Drawable(copyId) } + deformerCopies.map { copyId -> SelectionTarget.Deformer(copyId) }
	val activeCopy =
		when (val active = selected.active) {
			is SelectionTarget.Drawable -> duplicated.drawableCopies[active.id]?.let { copyId -> SelectionTarget.Drawable(copyId) }
			is SelectionTarget.Deformer -> duplicated.deformerCopies[active.id]?.let { copyId -> SelectionTarget.Deformer(copyId) }
			else -> null
		} ?: copies.last()
	val newSelection = Selection(copies.toSet(), activeCopy)
	elementMemory.rememberActiveOwnerOf(duplicated.model, newSelection)
	commitStep(DrawableChange.Duplicate(drawableCopies, deformerCopies), model = duplicated.model, selection = newSelection)

	return copies
}

/**
 * Duplicates the bones of the Edit session whose head and tail are both selected (Edit-mode Shift+D over bones) as
 * ONE undo step, keeping the hierarchy among the copies, and leaves the copies' points selected so the caller's
 * following Grab pulls them away under the pointer.  The copies join the session and the object selection.  With no
 * bone whole in the selection it says so near the cursor and copies nothing: half a bone is not a bone.
 *
 * @return Boolean True when copies were made.
 */
fun EditorSession.duplicateSelectedBones(): Boolean {
	val session = meshSelection.value

	if (mode.value != EditorMode.Edit || !session.editsBones) {
		return false
	}

	val wholeBone = setOf<MeshElement>(MeshElement.Vertex(BONE_HEAD_VERTEX), MeshElement.Vertex(BONE_TAIL_VERTEX))
	val wholeBoneIds = session.boneIds.filter { boneId -> session.elementsOf(ElementOwner.Bone(boneId)).containsAll(wholeBone) }
	val duplicated = model.value.withObjectsDuplicated(wholeBoneIds.map { boneId -> SelectionTarget.Deformer(boneId) })

	if (duplicated == null) {
		emitNotice("notice.edit.boneDuplicateNeedsWhole", NoticePlacement.NearCursor)

		return false
	}

	val copyIds = duplicated.deformerCopies.values.toList()
	val activeCopyId = session.activeOwner?.boneId?.let { activeId -> duplicated.deformerCopies[activeId] } ?: copyIds.last()
	val copyOwners = copyIds.map { copyId -> ElementOwner.Bone(copyId) }
	val newSelection = Selection(selection.value.targets + copyIds.map { copyId -> SelectionTarget.Deformer(copyId) }, SelectionTarget.Deformer(activeCopyId))
	elementMemory.rememberActiveOwnerOf(duplicated.model, newSelection)
	commitStep(
		DrawableChange.Duplicate(emptyList(), copyIds),
		model = duplicated.model,
		selection = newSelection,
		meshSelection =
			MeshSelection(
				owners = session.owners + copyOwners,
				activeOwner = ElementOwner.Bone(activeCopyId),
				selectMode = MeshSelectMode.Vertex,
				elementsByOwner = copyOwners.associateWith { wholeBone },
				activeElement = ActiveMeshElement(ElementOwner.Bone(activeCopyId), MeshElement.Vertex(BONE_TAIL_VERTEX)),
			),
	)

	return true
}