package org.umamo.edit.clipboard

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Pose
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.keyform.removeTrackKeys
import org.umamo.edit.keyform.removingKeys
import org.umamo.edit.keyform.trackKeyIndexAt
import org.umamo.edit.keyform.trackKeyIndexAtPose
import org.umamo.edit.keyform.trackKeyValue
import org.umamo.edit.pendingFormsCarried
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetModel

/**
 * Pastes [copy] as one undo step, selects the keys it made, and puts the step on the operation strip with its Position and
 * Merge rows, which start as the rigger last set them.  A changed row pastes again from where the first paste started: at
 * the same objects, the same parameters, and the same playhead.
 *
 * A paste that changes nothing records nothing.  It shows its rows all the same, unless every key was left out for a
 * reason no row changes, so that keys that all fell outside the range are one choice away from landing.
 *
 * @param KeyCopy              copy                The copied keys.
 * @param Function             keyRefOf            A pasted key as the keyform sheet names it.
 * @param Set<SelectionTarget> clicked             The objects Paste was picked on, empty when it was picked on none.
 * @param String?              areaId              The area the strip shows in, or null.
 * @param Boolean              fromAnotherDocument Whether the keys were copied in another document.
 * @param Function             adjusted            Called with what a changed row's paste did.
 * @return PastedKeys What the paste did.
 */
fun EditorSession.pasteKeys(
	copy: KeyCopy,
	keyRefOf: (track: KeyformTrackRef, parameter: Parameter, keyIndex: Int) -> TrackKeyRef,
	clicked: Set<SelectionTarget> = emptySet(),
	areaId: String? = null,
	fromAnotherDocument: Boolean = false,
	adjusted: (PastedKeys) -> Unit = {},
): PastedKeys {
	val landings = keyLandingsFor(copy, selection.value.targets, parameterSelection.value, clicked, fromAnotherDocument)
	val playhead = shownPose

	/**
	 * Pastes over [base] as [rows] say.
	 *
	 * @param PuppetModel             base The model to paste into.
	 * @param List<OperatorParameter> rows The strip's rows.
	 * @return PastedKeys What the paste did.
	 */
	fun pastedInto(base: PuppetModel, rows: List<OperatorParameter>): PastedKeys = base.withKeysPasted(copy, landings, playhead, rows.keyPastePosition(), rows.keyPasteMerge())

	/**
	 * The pasted keys as the sheet names them.
	 *
	 * @param PastedKeys pasted The paste.
	 * @return Set<TrackKeyRef> The keys.
	 */
	fun keyRefsOf(pasted: PastedKeys): Set<TrackKeyRef> = pasted.landed.mapTo(LinkedHashSet()) { (track, parameter, keyIndex) -> keyRefOf(track, parameter, keyIndex) }

	/**
	 * Pastes again under a record's rows, with everything a paste touches worked out from where the first one started.
	 *
	 * @param AdjustableOperation record The record with the rows the rigger set.
	 */
	fun adjust(record: AdjustableOperation) {
		val base = record.baseSnapshot
		val pasted = pastedInto(base.model, record.parameters)
		val changed = pasted.model !== base.model
		val landed =
			amendLastCommit(
				record,
				pasted.model,
				pendingChannelEdits = if (changed) base.pendingChannelEdits - channelsKeyedAt(playhead, pasted) else base.pendingChannelEdits,
				keySelection = if (changed) keyRefsOf(pasted) else base.keySelection,
				pendingDeformerForms = pendingFormsCarried(base.pendingDeformerForms, base.model, pasted.model),
			)

		if (landed) {
			adjusted(pasted)
		}
	}

	val lastRows = adjustedRows(AdjustableOperationKind.PasteKeys)
	val rows = keyPasteParameters(lastRows.keyPastePosition(), lastRows.keyPasteMerge())
	val pasted = pastedInto(model.value, rows)
	val change = ClipboardChange.PasteKeys(pasted.landed.size)

	if (pasted.model !== model.value) {
		commitStep(
			change,
			model = pasted.model,
			pendingChannelEdits = pendingChannelEdits.value - channelsKeyedAt(playhead, pasted),
			keySelection = keyRefsOf(pasted),
		)
		registerAdjustableOperation(AdjustableOperationKind.PasteKeys, pasted.model, areaId, rows, ::adjust)
	} else if (pasted.landed.isNotEmpty() || pasted.leftOut.any { leftOut -> leftOut.reason == KeyLeftOutReason.OutOfRange }) {
		registerAdjustableOperationWithNoStep(AdjustableOperationKind.PasteKeys, change, areaId, rows, ::adjust)
	}

	return pasted
}

/**
 * The channels a paste keyed right at [playhead].  An unkeyed value held for one of them would be shown over the pasted
 * key.
 *
 * @param Pose       playhead The pose the editor shows.
 * @param PastedKeys pasted   The paste.
 * @return Set<KeyableTarget> The channels.
 */
private fun channelsKeyedAt(playhead: Pose, pasted: PastedKeys): Set<KeyableTarget> =
	pasted.landed
		.filter { (track, parameter, keyIndex) -> pasted.model.trackKeyIndexAtPose(track, parameter, playhead) == keyIndex }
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