package org.umamo.edit.clipboard

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.keyform.removeTrackKeys
import org.umamo.edit.keyform.removingKeys
import org.umamo.edit.keyform.trackKeyIndexAt
import org.umamo.edit.keyform.trackKeyIndexAtPose
import org.umamo.edit.keyform.trackKeyValue
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter

/**
 * Pastes [copy] as one undo step and selects the keys it made.  A paste that changes nothing records nothing.
 *
 * @param KeyCopy              copy     The copied keys.
 * @param Function             keyRefOf A pasted key as the keyform sheet names it.
 * @param Set<SelectionTarget> clicked  The objects Paste was picked on, empty when it was picked on none.
 * @return PastedKeys What the paste did.
 */
fun EditorSession.pasteKeys(copy: KeyCopy, keyRefOf: (track: KeyformTrackRef, parameter: Parameter, keyIndex: Int) -> TrackKeyRef, clicked: Set<SelectionTarget> = emptySet()): PastedKeys {
	val landings = keyLandingsFor(copy, selection.value.targets, parameterSelection.value, clicked)
	val pasted = model.value.withKeysPasted(copy, landings, shownPose)

	if (pasted.model !== model.value) {
		commitStep(
			ClipboardChange.PasteKeys(pasted.landed.size),
			model = pasted.model,
			pendingChannelEdits = pendingChannelEdits.value - channelsKeyedAtPose(pasted),
			keySelection = pasted.landed.mapTo(LinkedHashSet()) { (track, parameter, keyIndex) -> keyRefOf(track, parameter, keyIndex) },
		)
	}

	return pasted
}

/**
 * The channels a paste keyed right where the editor's pose is.  An unkeyed value held for one of them would be shown over
 * the pasted key.
 *
 * @param PastedKeys pasted The paste.
 * @return Set<KeyableTarget> The channels.
 */
private fun EditorSession.channelsKeyedAtPose(pasted: PastedKeys) =
	pasted.landed
		.filter { (track, parameter, keyIndex) -> pasted.model.trackKeyIndexAtPose(track, parameter, shownPose) == keyIndex }
		.mapNotNullTo(HashSet()) { (track, _, _) -> (track as? KeyformTrackRef.Channel)?.target }

/**
 * Removes the keys a cut put on the clipboard, as one undo step.  A key that Delete leaves in place, on a track with
 * forms missing, is left here too, and the count can be less than was copied.
 *
 * @param List             keys    The (track, parameter, key ordinal) triples that were copied.
 * @param Set<TrackKeyRef> keyRefs The same keys as the keyform sheet names them.
 * @return Int How many were removed.
 */
fun EditorSession.cutKeys(keys: List<Triple<KeyformTrackRef, Parameter, Int>>, keyRefs: Set<TrackKeyRef>): Int {
	val before = model.value
	removingKeys(keyRefs) { removeTrackKeys(keys, ClipboardChange.CutKeys(keys.size)) }

	return keys.count { (track, parameter, keyIndex) ->
		val value = before.trackKeyValue(track, parameter, keyIndex)

		value != null && model.value.trackKeyIndexAt(track, parameter, value) < 0
	}
}