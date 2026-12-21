package org.umamo.edit.structure

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.flippedSideName

/*
 * Renaming bones by their side.  Only display names are written, never ids, as a rename never does.
 */

/**
 * The selected bones, in model order: what Flip Names and Auto-Name Left/Right act on, in any mode.
 *
 * @return List<Deformer.Rotation> The bones.
 */
fun EditorSession.selectedBones(): List<Deformer.Rotation> {
	val targets = selection.value.targets

	return model.value.deformers.filterIsInstance<Deformer.Rotation>().filter { bone -> SelectionTarget.Deformer(bone.id) in targets }
}

/**
 * Renames each selected bone for the other side ([flippedSideName]) as one undo step, so a selected pair trade names.
 * A bone whose name marks no side keeps it.  When none does, nothing is recorded and a notice near the cursor says
 * so.
 *
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.flipSelectedBoneNames(): Boolean {
	val names = selectedBones().associate { bone -> bone.id to flippedSideName(bone.name) }
	val recorded = commitBoneNames(names) { ids -> DeformerChange.FlipBoneNames(ids) }

	if (!recorded) {
		emitNotice("notice.bone.noSideToFlip", NoticePlacement.NearCursor)
	}

	return recorded
}

/**
 * Renames bones as ONE undo step.  The names of Auto-Name Left/Right come from where each bone rests, which needs
 * the evaluator :edit cannot see, so the caller works them out and this records them.
 *
 * @param Map<DeformerId, String> names  Each bone's new name; one equal to the bone's own, or keyed by an id that is
 *   no bone's, changes nothing.
 * @param Function                change Builds the edit descriptor from the bones whose names changed.
 * @return Boolean True when a step was recorded, false when every name was already the bone's own.
 */
fun EditorSession.commitBoneNames(names: Map<DeformerId, String>, change: (List<DeformerId>) -> DeformerChange): Boolean {
	val current = model.value
	val renamed = current.deformers.filter { deformer -> deformer is Deformer.Rotation && names[deformer.id]?.let { name -> name != deformer.name } == true }.map { deformer -> deformer.id }

	if (renamed.isEmpty()) {
		return false
	}

	mutate(change(renamed)) { model -> renamed.fold(model) { edited, boneId -> edited.withDeformerName(boneId, names.getValue(boneId)) } }

	return true
}