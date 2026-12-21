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
 * Resolving where the viewport shows the rig, for display code.
 *
 * A scrub previews a pose and a gesture previews forms without committing either to the session, which is what keeps
 * a whole drag to one undo step.  So a panel that reads the session's own pose shows the numbers the drag started
 * from while the viewport moves.  What a panel measures at comes from here instead: the pose as the live hand-off
 * has it, the session's unkeyed forms, and a running gesture's.  The umamo:no-committed-pose-in-display ktlint rule
 * reports a display package that reads the session's pose itself.
 */

/**
 * The pose the viewport shows, collected so a scrub recomposes the caller with each frame it publishes: the pose the
 * live hand-off holds when the host provides one, else the session's own, and the rest pose while the mode pins it
 * (EditorMode.shownPose), whichever of the two it came from.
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
 * Where the viewport shows the rig ([ShownPlacement]): the shown pose ([rememberShownPose]), the session's unkeyed
 * forms, the forms a running viewport gesture previews, and the drawables an Object-mode gesture moves whole.  What
 * every Transform row measures its item at, so its numbers follow a scrub, an unkeyed pose, and a drag of art, a
 * warp, or a bone as the viewport does.  Remembered, so the instance changes only when one of the four does.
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
 * The stage a panel over the session's elements measures and writes at ([elementEditStageOf]): at rest while the
 * mode pins the pose, else at the shown pose with the session's unkeyed forms in place.  A running gesture's
 * preview is left out: the panel writes from this stage, and its own drag would otherwise move the base it measures
 * from.  The gesture's points reach the panel through the live mesh preview instead.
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