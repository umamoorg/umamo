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
 * Where a session's element edits land.  Edit and Pose mode share one way of working - the same overlay, picks,
 * select modes, and G / R / S - and differ in exactly this: Edit mode captures at rest and reshapes the rest
 * lattice, Pose mode captures at the pose with the pending forms in place and holds what it shapes pending.
 * Every capture and every write path reads the stage rather than the mode, so the difference lives here alone.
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
	 * Pose mode: the session's pose with its pending forms in place, where an edit of a lattice or a bone is held
	 * pending at the pose and the art follows it.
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
 * The stage [session] edits at ([elementEditStageOf]), collected so a change of its mode, pose, or pending forms
 * recomposes the caller, and remembered so every reader in one composition agrees on the same instance.
 *
 * The pose is the one the session committed, which a parameter scrub leaves alone until its release: the viewport's
 * overlays capture a gesture here, and a scrub must not recompose them with every frame.  A panel that shows
 * numbers measures where the viewport shows the rig instead (rememberShownEditStage beside the session's locals).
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