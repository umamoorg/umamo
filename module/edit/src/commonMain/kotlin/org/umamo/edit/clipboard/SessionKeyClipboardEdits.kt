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
 * Pastes [copy] as one undo step, selects the pasted keys, and registers the adjustable operation strip.
 *
 * @param KeyCopy              copy                Copied keys.
 * @param Function             keyRefOf            Maps a pasted key to its sheet [TrackKeyRef].
 * @param Set<SelectionTarget> clicked             Objects targeted by the context menu, or empty.
 * @param String?              areaId              Area hosting the operation strip, or null.
 * @param Boolean              fromAnotherDocument Whether [copy] originated in another document.
 * @param Function             adjusted            Invoked with the result when a settings-strip adjustment succeeds.
 * @return PastedKeys Result of the paste operation.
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
	 * Applies [rows] to [base].
	 *
	 * @param PuppetModel             base Target model.
	 * @param List<OperatorParameter> rows Settings-strip rows.
	 * @return PastedKeys Result of the paste.
	 */
	fun pastedInto(base: PuppetModel, rows: List<OperatorParameter>): PastedKeys = base.withKeysPasted(copy, landings, playhead, rows.keyPastePosition(), rows.keyPasteMerge())

	/**
	 * Converts landed keys to [TrackKeyRef] values.
	 *
	 * @param PastedKeys pasted Paste result.
	 * @return Set<TrackKeyRef> Key references.
	 */
	fun keyRefsOf(pasted: PastedKeys): Set<TrackKeyRef> = pasted.landed.mapTo(LinkedHashSet()) { (track, parameter, keyIndex) -> keyRefOf(track, parameter, keyIndex) }

	/**
	 * Re-runs the paste from [record]'s base snapshot using its current rows.
	 *
	 * @param AdjustableOperation record Adjustable operation record.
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
 * Returns channels keyed directly at [playhead] so pending unkeyed values do not mask pasted keys.
 *
 * @param Pose       playhead Current editor pose.
 * @param PastedKeys pasted   Paste result.
 * @return Set<KeyableTarget> Channels to clear from pending edits.
 */
private fun channelsKeyedAt(playhead: Pose, pasted: PastedKeys): Set<KeyableTarget> =
	pasted.landed
		.filter { (track, parameter, keyIndex) -> pasted.model.trackKeyIndexAtPose(track, parameter, playhead) == keyIndex }
		.mapNotNullTo(HashSet()) { (track, _, _) -> (track as? KeyformTrackRef.Channel)?.target }

/**
 * Removes cut keys as one undo step.  Keys preserved by [removeTrackKeys] (such as on incomplete grids) are excluded
 * from the returned count.
 *
 * @param List             keys    Triples of track, parameter, and key ordinal copied.
 * @param Set<TrackKeyRef> keyRefs Corresponding sheet key references.
 * @return Int Number of keys actually removed.
 */
fun EditorSession.cutKeys(keys: List<Triple<KeyformTrackRef, Parameter, Int>>, keyRefs: Set<TrackKeyRef>): Int {
	val before = model.value
	removingKeys(keyRefs) { removeTrackKeys(keys, ClipboardChange.CutKeys(keys.size)) }

	return keys.count { (track, parameter, keyIndex) ->
		val value = before.trackKeyValue(track, parameter, keyIndex)

		value != null && model.value.trackKeyIndexAt(track, parameter, value) < 0
	}
}