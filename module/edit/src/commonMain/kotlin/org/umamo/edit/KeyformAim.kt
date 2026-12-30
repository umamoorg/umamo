package org.umamo.edit

import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.ParameterId

/**
 * Where a keyform edit is aimed: at an explicit track position, or at the current shown pose.
 *
 * Aiming at a track position with no key ([Position.keyIndex] == null) must never fall back to the
 * current pose when removing.
 */
sealed interface KeyformAim {
	/** Act at the editor's current shown pose ([EditorSession.shownPose]). */
	data object Pose : KeyformAim

	/**
	 * A named place on the track's axis.
	 *
	 * @property Float position The parameter value pointed at.
	 * @property Int?  keyIndex The ordinal of the key sitting there, or null when the pointer is between keys.
	 */
	data class Position(val position: Float, val keyIndex: Int?) : KeyformAim
}

/**
 * What a deferred keyform edit will do once the user picks the axis it writes on.
 */
enum class KeyformAction {
	/** Insert a key ([org.umamo.edit.keyform.captureKeysOnTracks]). */
	Capture,

	/** Remove a key ([org.umamo.edit.keyform.removeKeysOnTracks]). */
	Remove,
}

/**
 * A deferred keyform edit waiting for the user to choose which target parameter to write to
 * (for example, when a linked 2D pad targets both axes without naming one).
 *
 * Carries the full edit so answering the prompt replays the same entry point with the chosen axis.
 *
 * @property List<KeyformTrackRef> tracks     Targeted tracks.
 * @property KeyformAim            aim        Where on those tracks the edit lands.
 * @property KeyformAction         action     Which edit is waiting.
 * @property List                  candidates Targeted parameters to choose between, in model order.
 * @property String?               rowKey     Keyform-sheet row key for re-selecting after replay, or null.
 */
data class ParameterChoiceRequest(
	val tracks: List<KeyformTrackRef>,
	val aim: KeyformAim,
	val action: KeyformAction,
	val candidates: List<ParameterId>,
	val rowKey: String? = null,
)