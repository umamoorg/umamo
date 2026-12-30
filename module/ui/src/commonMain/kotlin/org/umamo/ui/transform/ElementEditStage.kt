package org.umamo.ui.transform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Pose
import org.umamo.edit.pinsPose
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.WarpLatticeForm

/*
 * Where a session's element edits land.  Edit mode captures at rest and reshapes the rest lattice; Pose mode
 * captures at the pose with pending forms applied and holds edits pending.  Capture and write paths read the
 * stage instead of the mode so this distinction lives in one place.
 */

/** The pose a session's elements are captured at, and how a lattice edit made there lands. */
internal sealed interface ElementEditStage {
	/** The pose to capture at, by parameter id; a parameter it does not name sits at its default. */
	val pose: Map<ParameterId, Float>

	/** The forms standing in for their deformers' grid blends at [pose]: the pending lattices and pivots. */
	val formOverrides: DeformerFormOverrides

	/** Edit mode: the rest pose, where a lattice edit reshapes every form of the warp and the art stays put. */
	data object Rest : ElementEditStage {
		override val pose: Map<ParameterId, Float> = emptyMap()

		override val formOverrides: DeformerFormOverrides = DeformerFormOverrides.Empty
	}

	/**
	 * Pose mode: the session's pose with pending forms applied, holding lattice and bone edits pending.
	 *
	 * @property Map<ParameterId, Float> pose          The pose.
	 * @property DeformerFormOverrides   formOverrides The pending lattices and pivots.
	 */
	class Posed(
		override val pose: Map<ParameterId, Float>,
		override val formOverrides: DeformerFormOverrides,
	) : ElementEditStage
}

/**
 * The stage [mode] edits at: at rest while it pins the pose, else at [pose] with [pendingForms] in place.
 *
 * @param EditorMode            mode         The editor mode.
 * @param Pose                  pose         The rig's pose.
 * @param DeformerFormOverrides pendingForms The session's pending lattices and pivots.
 * @return ElementEditStage The stage.
 */
internal fun elementEditStageOf(
	mode: EditorMode,
	pose: Pose,
	pendingForms: DeformerFormOverrides,
): ElementEditStage = if (mode.pinsPose) ElementEditStage.Rest else ElementEditStage.Posed(pose, pendingForms)

/**
 * The stage the session edits at now ([elementEditStageOf] over its live mode, pose, and pending forms).
 *
 * @return ElementEditStage The stage.
 */
internal fun EditorSession.elementEditStage(): ElementEditStage = elementEditStageOf(mode.value, pose.value, pendingDeformerForms.value)

/**
 * Returns the stage [session] edits at, remembered against its committed pose and pending forms so viewport
 * overlays do not recompose on every frame of a parameter scrub.
 *
 * Display panels use rememberShownEditStage instead to track the live preview pose.
 *
 * @param EditorSession session The session.
 * @return ElementEditStage The stage.
 */
@Composable
internal fun rememberElementEditStage(session: EditorSession): ElementEditStage {
	val mode by session.mode.collectAsState()
	val pose by session.pose.collectAsState()
	val pendingForms by session.pendingDeformerForms.collectAsState()

	return remember(mode, pose, pendingForms) { elementEditStageOf(mode, pose, pendingForms) }
}