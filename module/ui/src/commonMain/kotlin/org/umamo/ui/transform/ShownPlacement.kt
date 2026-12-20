package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.Pose
import org.umamo.edit.posesUnder
import org.umamo.edit.shownPending
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * Where the viewport shows the rig, for display code to measure an item at: the pose, and the forms that stand in for
 * deformers' keys there.  A panel that measures at the pose alone shows a posed bone and its art where the keys put
 * them while the viewport draws them where the unkeyed pose does.
 *
 * @property Pose                        pose          The shown pose: the rig's pose as a scrub has it, or the rest pose while the mode pins it.
 * @property DeformerFormOverrides       heldForms     The session's unkeyed lattices and pivots as its mode shows them.
 * @param DeformerFormOverrides previewForms The forms a running gesture previews, laid over the held ones; empty with
 *   no gesture running.
 * @property Map<DrawableId, FloatArray> drawableWorld Each drawable a running Object-mode gesture moves whole, at the
 *   world points the gesture has it at (interleaved x, z); empty with none.  Such a drawable is measured from these,
 *   since its preview is a model only the renderer is given.
 */
internal class ShownPlacement(
	val pose: Pose,
	val heldForms: DeformerFormOverrides = DeformerFormOverrides.Empty,
	previewForms: DeformerFormOverrides = DeformerFormOverrides.Empty,
	val drawableWorld: Map<DrawableId, FloatArray> = emptyMap(),
) {
	/** Every form shown in place of a deformer's keys: the held ones with the gesture's laid over them. */
	val forms: DeformerFormOverrides = heldForms + previewForms

	/**
	 * Whether an unkeyed pose holds on [deformerId] or on a deformer above it, which poses what sits under it though
	 * every parameter is at its default (the session's rule, DeformerFormOverrides.posesUnder).  A gesture's preview
	 * does not count, since it is the write.
	 *
	 * @param PuppetModel model      The model.
	 * @param DeformerId? deformerId The deformer an item sits under, or null for one under none.
	 * @return Boolean True when a held form poses what is under [deformerId].
	 */
	fun posesUnder(model: PuppetModel, deformerId: DeformerId?): Boolean = heldForms.posesUnder(model, deformerId)
}

/**
 * Where the session's rig is shown with no gesture running: its shown pose and its unkeyed forms as its mode shows
 * them.  What a write planned from the panel measures at.
 *
 * @return ShownPlacement The placement.
 */
internal fun EditorSession.shownPlacement(): ShownPlacement = ShownPlacement(shownPose, mode.value.shownPending(pendingDeformerForms.value))