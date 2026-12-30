package org.umamo.ui.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Pose
import org.umamo.edit.shownPending
import org.umamo.edit.shownPose
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.transform.ElementEditStage
import org.umamo.ui.transform.ShownPlacement
import org.umamo.ui.transform.elementEditStageOf

/*
 * Resolves the live displayed pose and placement for UI panels so scrubs and running gestures update display
 * readouts before committing to the session.  Enforced by umamo:no-committed-pose-in-display.
 */

/**
 * The pose currently shown in the viewport (live hand-off if present, else session pose), pinned to rest when
 * required by the editor mode.
 *
 * @param EditorSession? session The open document's session, or null with none.
 * @param PuppetModel    puppet  The model, whose parameters supply the rest pose.
 * @return Pose The shown pose; the rest pose with no session.
 */
@Composable
internal fun rememberShownPose(session: EditorSession?, puppet: PuppetModel): Pose {
	val committedPose: Pose = session?.pose?.collectAsState()?.value ?: emptyMap()
	val mode: EditorMode = session?.mode?.collectAsState()?.value ?: EditorMode.Object
	val livePose = LocalLiveParams.current?.observedValues ?: committedPose

	return remember(puppet, livePose, mode) { mode.shownPose(puppet, livePose) }
}

/**
 * The session's unkeyed lattices and pivots as its mode shows them, collected so posing, keying, or a mode switch
 * recomposes the caller.
 *
 * @param EditorSession? session The open document's session, or null with none.
 * @return DeformerFormOverrides The held forms; none with no session.
 */
@Composable
private fun rememberHeldForms(session: EditorSession?): DeformerFormOverrides {
	if (session == null) {
		return DeformerFormOverrides.Empty
	}

	val mode by session.mode.collectAsState()
	val pendingForms by session.pendingDeformerForms.collectAsState()

	return remember(mode, pendingForms) { mode.shownPending(pendingForms) }
}

/**
 * The combined [ShownPlacement] for the viewport: shown pose, unkeyed forms, live gesture form previews, and
 * Object-mode drawable previews.
 *
 * @param EditorSession? session The open document's session, or null with none.
 * @param PuppetModel    puppet  The model, whose parameters supply the rest pose.
 * @return ShownPlacement The placement.
 */
@Composable
internal fun rememberShownPlacement(session: EditorSession?, puppet: PuppetModel): ShownPlacement {
	val pose = rememberShownPose(session, puppet)
	val heldForms = rememberHeldForms(session)
	val previewForms = LocalLiveParams.current?.observedFormPreview ?: DeformerFormOverrides.Empty
	val drawableWorld = LocalLiveParams.current?.observedDrawablePreview ?: emptyMap()

	return remember(pose, heldForms, previewForms, drawableWorld) { ShownPlacement(pose, heldForms, previewForms, drawableWorld) }
}

/**
 * The [ElementEditStage] panels measure and write against (omits live gesture previews so a panel's own drag
 * does not shift its baseline).
 *
 * @param EditorSession session The open document's session.
 * @param PuppetModel   puppet  The model, whose parameters supply the rest pose.
 * @return ElementEditStage The stage.
 */
@Composable
internal fun rememberShownEditStage(session: EditorSession, puppet: PuppetModel): ElementEditStage {
	val mode by session.mode.collectAsState()
	val pose = rememberShownPose(session, puppet)
	val pendingForms by session.pendingDeformerForms.collectAsState()

	return remember(mode, pose, pendingForms) { elementEditStageOf(mode, pose, pendingForms) }
}