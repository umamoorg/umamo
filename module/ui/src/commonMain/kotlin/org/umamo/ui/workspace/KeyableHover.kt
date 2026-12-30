package org.umamo.ui.workspace

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import org.umamo.edit.KeyformAim
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.ParameterId

/**
 * The shell's keyable-hover holder, or null outside a shell that provides one.
 *
 * Static because the holder instance never changes for a shell's lifetime; only its contents do.
 */
val LocalKeyableHover = staticCompositionLocalOf<KeyableHover?> { null }

/**
 * The keyform track the pointer is currently over — what a keyform insert aims at.
 * Resolved at dispatch time so commands never act on a stale row.
 * Plain mutable state because no composable needs to observe it reactively.
 */
data class KeyformHover(
	/** The track under the pointer. */
	val track: KeyformTrackRef,
	/**
	 * Where along the parameter the pointer sits, or null when the row has no position axis.
	 * Properties rows publish null and fall back to the pose; keyform-sheet lanes publish the aimed spot.
	 */
	val position: Float? = null,
	/** The ordinal of the key under the pointer, or null when the pointer is not on one. */
	val keyIndex: Int? = null,
	/**
	 * The parameter [position] and [keyIndex] are measured on, or null when the hover carries no axis of
	 * its own (Properties rows target the panel's active parameter).
	 */
	val parameterId: ParameterId? = null,
	/**
	 * The keyform-sheet row the pointer is over, or null for rows without one.
	 * Carried so key edits can reconcile the sheet's selection after renumbering.
	 */
	val rowKey: String? = null,
) {
	/**
	 * This hover as the aim an authoring op takes, returning a named place when the pointer is on a
	 * positioned row and the pose otherwise.
	 *
	 * The mapping lives with the fields it reads rather than at the command that passes it on, so the rule
	 * that [keyIndex] only means anything alongside a [position] is stated once (see [KeyformAim]).
	 */
	val aim: KeyformAim
		get() = position?.let { at -> KeyformAim.Position(at, keyIndex) } ?: KeyformAim.Pose
}

class KeyableHover {
	/** What the pointer is over, or null when it is over nothing keyable. */
	var hovered: KeyformHover? by mutableStateOf(null)
		private set

	/**
	 * Records what the pointer is now over, including position updates along a lane.
	 *
	 * @param KeyformHover hover The track, and where on it, now under the pointer.
	 */
	fun enter(hover: KeyformHover) {
		hovered = hover
	}

	/**
	 * Records that the pointer left [track].
	 *
	 * Takes the track rather than clearing unconditionally, because enter / exit events for adjacent rows
	 * can interleave - the new row's enter can arrive before the old row's exit, and a blind clear would
	 * then wipe a target the pointer is actually over.
	 *
	 * @param KeyformTrackRef track The track the pointer left.
	 */
	fun exit(track: KeyformTrackRef) {
		if (hovered?.track == track) {
			hovered = null
		}
	}
}

/**
 * Publishes this composable as the keyable property under the pointer while it is hovered.
 *
 * Apply to any row that edits a keyform channel, and `I` will key it with no prior selection - the command
 * samples the hover when it fires.  Uses hoverable / collectIsHoveredAsState rather than raw enter-exit
 * events so it behaves identically on desktop and on Android, where hover only exists with a stylus.
 *
 * Inert (returns the receiver unchanged) outside a shell that provides a holder, so a composable carrying
 * it stays usable in isolation - a preview, or a test harness.
 *
 * @param KeyableTarget target The property this row edits.
 * @return Modifier The modifier publishing the hover.
 */
@Composable
fun Modifier.keyableTarget(target: KeyableTarget): Modifier = keyableTrack(KeyformTrackRef.Channel(target))

/**
 * Publishes this composable as the keyform track under the pointer while it is hovered.
 *
 * The general form of [keyableTarget], for callers that can point at a geometry track as well as a
 * channel.
 *
 * @param KeyformTrackRef track The track this row edits.
 * @return Modifier The modifier publishing the hover.
 */
@Composable
fun Modifier.keyableTrack(track: KeyformTrackRef): Modifier {
	val hover = LocalKeyableHover.current ?: return this
	val interaction = remember { MutableInteractionSource() }
	val hovered by interaction.collectIsHoveredAsState()
	DisposableEffect(hover, track, hovered) {
		if (hovered) {
			hover.enter(KeyformHover(track))
		} else {
			hover.exit(track)
		}

		// Leaving composition mid-hover (the panel switching tabs under the pointer) must not strand the
		// target, or the next I would key a row that is no longer on screen.
		onDispose { hover.exit(track) }
	}

	return this.hoverable(interaction)
}