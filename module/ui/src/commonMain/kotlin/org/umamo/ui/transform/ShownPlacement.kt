package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.Pose
import org.umamo.edit.shownPending
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain

/**
 * Where the viewport shows the rig, for display code to measure an item at: the pose, and the forms that stand in for
 * deformers' keys there.  A panel that measures at the pose alone shows a posed bone and its art where the keys put
 * them while the viewport draws them where the unkeyed pose does.
 *
 * @property Pose pose The shown pose: the rig's pose as a scrub has it, or the rest pose while the mode pins it.
 * @property DeformerFormOverrides heldForms The session's unkeyed lattices and pivots as its mode shows them.
 * @param DeformerFormOverrides previewForms The forms a running gesture previews, laid over the held ones; empty with
 *   no gesture running.
 */
internal class ShownPlacement(
	val pose: Pose,
	val heldForms: DeformerFormOverrides = DeformerFormOverrides.Empty,
	previewForms: DeformerFormOverrides = DeformerFormOverrides.Empty,
) {
	/** Every form shown in place of a deformer's keys: the held ones with the gesture's laid over them. */
	val forms: DeformerFormOverrides = heldForms + previewForms

	/**
	 * Whether an unkeyed pose holds on [deformerId] or on a deformer above it.  What sits under such a deformer is
	 * posed though every parameter is at its default: the form exists at this pose alone, so a whole-object write
	 * through it would land somewhere no key describes.  A gesture's preview does not count, since it is the write.
	 *
	 * @param PuppetModel model The model.
	 * @param DeformerId? deformerId The deformer an item sits under, or null for one under none.
	 * @return Boolean True when a held form poses what is under [deformerId].
	 */
	fun posesUnder(model: PuppetModel, deformerId: DeformerId?): Boolean {
		if (deformerId == null || heldForms.isEmpty) {
			return false
		}

		val held = heldForms.deformerIds

		return model.deformerChain(deformerId).any { deformer -> deformer.id in held }
	}
}

/**
 * Where the session's rig is shown with no gesture running: its shown pose and its unkeyed forms as its mode shows
 * them.  What a write planned from the panel measures at.
 *
 * @return ShownPlacement The placement.
 */
internal fun EditorSession.shownPlacement(): ShownPlacement = ShownPlacement(shownPose, mode.value.shownPending(pendingDeformerForms.value))