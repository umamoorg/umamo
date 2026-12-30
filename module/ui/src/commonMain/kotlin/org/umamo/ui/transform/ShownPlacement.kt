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
 * Where the viewport currently displays the rig: the shown pose, plus any unkeyed or previewed deformer forms.
 * Display code measures against this so panels match the viewport.
 *
 * @property Pose                        pose          The shown pose: the rig's pose as a scrub has it, or the rest pose while the mode pins it.
 * @property DeformerFormOverrides       heldForms     The session's unkeyed lattices and pivots as its mode shows them.
 * @param DeformerFormOverrides previewForms The forms a running gesture previews, laid over the held ones; empty with
 *                                           no gesture running.
 * @property Map<DrawableId, FloatArray> drawableWorld World points (interleaved x, z) of drawables moved whole by an
 *                                                     active Object-mode gesture; empty otherwise.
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
	 * Whether a held unkeyed form poses [deformerId] or one of its ancestors.  Active gesture previews do not count.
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