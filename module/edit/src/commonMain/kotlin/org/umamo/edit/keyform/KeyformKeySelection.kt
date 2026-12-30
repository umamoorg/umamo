package org.umamo.edit.keyform

import org.umamo.edit.EditorSession
import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter

/*
 * Rules for updating the keyform sheet's key selection when track edits renumber key ordinals
 * (removals, inserts, drags, and moves).  Row keys are opaque here; callers pair each ref with its track.
 */

/**
 * [current] with [removed] taken out and every later ordinal on the same row slid down past them, so the
 * rest of the selection keeps naming the keys it named.
 *
 * Matched on the parameter as well as the row because a linked pair renders one row under two sections, and
 * a removal renumbers only the axis it happened on.
 *
 * @param Set<TrackKeyRef> current The selection before the removal.
 * @param Set<TrackKeyRef> removed The keys the removal takes out.
 * @return Set<TrackKeyRef> The selection that survives it.
 */
fun selectionAfterKeyRemoval(current: Set<TrackKeyRef>, removed: Set<TrackKeyRef>): Set<TrackKeyRef> {
	if (removed.isEmpty()) {
		return current
	}

	return current
		.filterNot { key -> key in removed }
		.map { key ->
			val removedBelow =
				removed.count { gone ->
					gone.parameterId == key.parameterId && gone.rowKey == key.rowKey && gone.keyIndex < key.keyIndex
				}
			if (removedBelow == 0) key else key.copy(keyIndex = key.keyIndex - removedBelow)
		}.toSet()
}

/**
 * [current] with every ordinal at or above [inserted] on the same row shifted up by one, so the selection
 * keeps naming the same keys - the mirror of [selectionAfterKeyRemoval].
 *
 * @param Set<TrackKeyRef> current  The selection before the insert.
 * @param TrackKeyRef      inserted The new key, at the ordinal it takes.
 * @return Set<TrackKeyRef> The selection as it reads afterwards.
 */
fun selectionAfterKeyInsertion(current: Set<TrackKeyRef>, inserted: TrackKeyRef): Set<TrackKeyRef> =
	current
		.map { key ->
			val renumbers =
				key.parameterId == inserted.parameterId &&
					key.rowKey == inserted.rowKey &&
					key.keyIndex >= inserted.keyIndex
			if (renumbers) key.copy(keyIndex = key.keyIndex + 1) else key
		}.toSet()

/**
 * Runs [removeKeys] while reconciling the key selection against [removed] in one undo step.
 *
 * @param Set<TrackKeyRef> removed    The keys [removeKeys] takes out, in sheet-row terms.
 * @param Function         removeKeys The removal itself, which records its own step.
 */
fun EditorSession.removingKeys(removed: Set<TrackKeyRef>, removeKeys: () -> Unit) {
	editingKeys({ current -> selectionAfterKeyRemoval(current, removed) }, removeKeys)
}

/**
 * Runs [insertKey] while shifting the key selection past [inserted] in one undo step.
 *
 * @param TrackKeyRef? inserted  The new key at the ordinal it takes, or null when none is added.
 * @param Function     insertKey The insert itself, which records its own step.
 */
fun EditorSession.insertingKey(inserted: TrackKeyRef?, insertKey: () -> Unit) {
	editingKeys({ current -> if (inserted == null) current else selectionAfterKeyInsertion(current, inserted) }, insertKey)
}

/**
 * Drags [keys] by [fraction] of each parameter's range, updating the key selection to their landed
 * ordinals in one undo step.
 *
 * @param List                keys     Each dragged key as the sheet names it, paired with the (track, parameter, key ordinal)
 *                                     it resolves to.
 * @param Float               fraction The drag as a signed fraction of each parameter's range.
 * @param TrackKeyDragAnchor? anchor   The hand's key, which lands exactly where it was let go; null for a nudge.
 */
fun EditorSession.dragTrackKeysKeepingSelection(
	keys: List<Pair<TrackKeyRef, Triple<KeyformTrackRef, Parameter, Int>>>,
	fraction: Float,
	anchor: TrackKeyDragAnchor? = null,
) {
	if (keys.isEmpty()) {
		return
	}

	val dragged = keys.map { (_, key) -> key }
	val landed = model.value.trackKeyDragLandings(dragged, fraction, anchor)
	val landedSelection =
		keys.mapIndexed { position, (keyRef, _) -> keyRef.copy(keyIndex = landed.getOrElse(position) { keyRef.keyIndex }) }.toSet()
	stageKeySelection(landedSelection)
	dragTrackKeys(dragged, fraction, anchor)
	setKeySelection(landedSelection)
}

/**
 * Moves one key to [toValue] and leaves it selected (keeping [selection] if it was already in it) in one undo step.
 *
 * @param TrackKeyRef      key       The moved key as the sheet names it.
 * @param KeyformTrackRef  track     The track the key sits on.
 * @param Parameter        parameter The parameter whose axis the key sits on.
 * @param Float            toValue   Where the key was released, in the parameter's units.
 * @param Set<TrackKeyRef> selection The key selection the gesture was made against.
 */
fun EditorSession.moveTrackKeySelectingIt(
	key: TrackKeyRef,
	track: KeyformTrackRef,
	parameter: Parameter,
	toValue: Float,
	selection: Set<TrackKeyRef>,
) {
	val landedIndex = model.value.trackKeyIndexAfterMove(track, parameter, key.keyIndex, toValue)
	val keptSelection = if (key in selection) selection - key else emptySet()
	val landedSelection = keptSelection + key.copy(keyIndex = landedIndex)
	stageKeySelection(landedSelection)
	moveTrackKey(track, parameter, key.keyIndex, toValue)
	setKeySelection(landedSelection)
}

/**
 * Runs [edit] with the key selection reconciled via [reconcile] in one undo step.
 *
 * @param Function reconcile The selection as it reads after [edit], given how it reads now.
 * @param Function edit      The edit itself, which records its own step.
 */
private fun EditorSession.editingKeys(reconcile: (Set<TrackKeyRef>) -> Set<TrackKeyRef>, edit: () -> Unit) {
	val selectionBefore = keySelection.value
	val reconciled = reconcile(selectionBefore)
	val modelBeforeEdit = model.value
	stageKeySelection(reconciled)
	edit()

	if (model.value === modelBeforeEdit) {
		stageKeySelection(selectionBefore)
	} else {
		setKeySelection(reconciled)
	}
}