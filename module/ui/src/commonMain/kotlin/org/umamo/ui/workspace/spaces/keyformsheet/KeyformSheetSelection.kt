package org.umamo.ui.workspace.spaces.keyformsheet

import org.umamo.edit.EditorSession
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.keyform.TrackKeyDragAnchor
import org.umamo.edit.keyform.dragTrackKeysKeepingSelection
import org.umamo.edit.keyform.limitedDragFraction
import org.umamo.runtime.eval.EPS_KEY
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.tracks.TrackKeyMark
import org.umamo.ui.tracks.TrackMarkSelection
import org.umamo.ui.tracks.TrackRow
import kotlin.math.abs

/*
 * The sheet's side of the key selection: what a click does to it, how its refs resolve to the keys the edit
 * ops take, and the drag that moves all of it.  The selection itself is session state
 * (EditorSession.keySelection), so undo can restore it, and what an edit does to it lives in :edit.
 */

/**
 * Returns [current] with [clicked] toggled as a unit (Shift+click behavior).
 *
 * A summary mark counts as selected only when all of its members are selected, so clicking a
 * partially selected summary completes the selection first.
 *
 * @param Set current The selection before the click.
 * @param Set clicked The keys represented by the clicked mark.
 * @return Set The selection after the toggle.
 */
internal fun selectionAfterAdditiveClick(current: Set<TrackKeyRef>, clicked: Set<TrackKeyRef>): Set<TrackKeyRef> =
	if (clicked.isNotEmpty() && clicked.all { key -> key in current }) current - clicked else current + clicked

/**
 * Returns the keys a mark stands for, either every key stacked under a folded group's summary mark or the one key a plain
 * mark names.
 *
 * @param ParameterId parameterId The section's parameter, which is part of a key's identity.
 * @param String      rowKey      The row the mark is drawn on.
 * @param Int         markIndex   The mark's ordinal on that row: a key's, or a summary's on a folded group row.
 * @return List<TrackKeyRef> The keys.
 */
internal fun KeyformSheetProjection.keysOfMark(parameterId: ParameterId, rowKey: String, markIndex: Int): List<TrackKeyRef> =
	summaryMembers(rowKey, markIndex) ?: listOf(TrackKeyRef(parameterId, rowKey, markIndex))

/**
 * Returns the selection a drag operates on: [current] if it already contains all [draggedKeys],
 * otherwise [draggedKeys] alone.
 *
 * Shared by drag start and release so both agree even if release arrives before recomposition.
 *
 * @param Set        current     The key selection before the drag.
 * @param Collection draggedKeys The keys represented by the dragged mark.
 * @return Set The selection the drag operates on.
 */
internal fun selectionDraggedWith(current: Set<TrackKeyRef>, draggedKeys: Collection<TrackKeyRef>): Set<TrackKeyRef> =
	if (current.containsAll(draggedKeys)) current else draggedKeys.toSet()

/**
 * Returns the signed fraction of [parameter]'s range for a group drag of [mark] to [at], or null
 * for a single-key move.
 *
 * Uses a range fraction so selections spanning two parameters with different scales move together.
 *
 * @param Parameter    parameter   The section's parameter.
 * @param Set          selection   The key selection the drag works on (see [selectionDraggedWith]).
 * @param Collection   draggedKeys The keys represented by the dragged mark.
 * @param Boolean      summary     Whether the dragged mark is a folded group's summary mark.
 * @param TrackKeyMark mark        The dragged mark, supplying its starting position.
 * @param Float        at          The pointer's current or released domain position.
 * @return Float? The signed fraction, or null when this is not a group drag.
 */
internal fun groupDragFraction(
	parameter: Parameter,
	selection: Set<TrackKeyRef>,
	draggedKeys: Collection<TrackKeyRef>,
	summary: Boolean,
	mark: TrackKeyMark,
	at: Float,
): Float? {
	if (!selection.containsAll(draggedKeys) || (!summary && selection.size < 2)) {
		return null
	}

	val span = maxOf(parameter.max, parameter.min) - minOf(parameter.max, parameter.min)

	return if (span > 0f) (at - mark.position) / span else null
}

/**
 * Returns unique key positions across visible track rows for Ctrl-scrub snapping.
 *
 * @param List rows         The section's root rows.
 * @param Set  groupRowKeys The group rows' keys.
 * @return List The key positions, in row order.
 */
internal fun scrubSnapTargets(rows: List<TrackRow>, groupRowKeys: Set<String>): List<Float> {
	val positions = LinkedHashSet<Float>()
	forEachTrackRow(rows, groupRowKeys) { row -> row.marks.mapTo(positions) { mark -> mark.position } }

	return positions.toList()
}

/**
 * Returns snap targets for a Ctrl-drag of a mark: keys on other rows and the playhead.
 *
 * Excludes targets that would land any carried key on an unmoving key in its own track.
 *
 * @param List        rows          The section's root rows.
 * @param Set         groupRowKeys  The group rows' keys.
 * @param ParameterId parameterId   The section's parameter, which is part of a key's identity.
 * @param Collection  draggedKeys   The keys represented by the dragged mark.
 * @param Set         moving        The key selection the drag works on (see [selectionDraggedWith]).
 * @param Float       startPosition Where the dragged mark sits before the drag.
 * @param Float?      playhead      The playhead's value, or null with none.
 * @return List The unique snap positions.
 */
internal fun markDragSnapTargets(
	rows: List<TrackRow>,
	groupRowKeys: Set<String>,
	parameterId: ParameterId,
	draggedKeys: Collection<TrackKeyRef>,
	moving: Set<TrackKeyRef>,
	startPosition: Float,
	playhead: Float?,
): List<Float> {
	val draggedRows = draggedKeys.mapTo(HashSet()) { key -> key.rowKey }
	val movingOrdinalsByRow =
		moving
			.filter { key -> key.parameterId == parameterId }
			.groupBy(keySelector = { key -> key.rowKey }, valueTransform = { key -> key.keyIndex })
			.mapValues { (_, ordinals) -> ordinals.toHashSet() }
	val candidates = LinkedHashSet<Float>()
	// Where the hand would have to land for a carried key to come down on a kept key of its own track.
	val blocked = HashSet<Float>()
	forEachTrackRow(rows, groupRowKeys) { row ->
		val movingOrdinals = movingOrdinalsByRow[row.key].orEmpty()
		val (carried, kept) = row.marks.partition { mark -> mark.keyIndex in movingOrdinals }

		if (row.key !in draggedRows) {
			kept.mapTo(candidates) { mark -> mark.position }
		}

		for (carriedMark in carried) {
			kept.mapTo(blocked) { keptMark -> startPosition + (keptMark.position - carriedMark.position) }
		}
	}

	if (playhead != null && abs(playhead - startPosition) > EPS_KEY) {
		candidates.add(playhead)
	}

	return candidates.filter { candidate -> blocked.none { held -> abs(held - candidate) <= EPS_KEY } }
}

/**
 * Runs [action] on every track row among [rows] and their whole subtrees.
 *
 * Group rows are skipped: they carry no keys of their own, and their summaries only repeat their children's.
 * The children are walked whether or not their group is expanded, since a folded key is still a key.
 *
 * @param List     rows         The rows to walk.
 * @param Set      groupRowKeys The group rows' keys.
 * @param Function action       What to do with each track row.
 */
private fun forEachTrackRow(rows: List<TrackRow>, groupRowKeys: Set<String>, action: (TrackRow) -> Unit) {
	for (row in rows) {
		if (row.key !in groupRowKeys) {
			action(row)
		}

		forEachTrackRow(row.children, groupRowKeys, action)
	}
}

/**
 * This row and its whole subtree with each mark's selection resolved against [selectedKeys].
 *
 * Recursive because selection is per-track but the tree is what gets rendered, and a child's marks have to
 * carry it whether or not its parent happens to be expanded.
 *
 * @param ParameterId      parameterId  The section's parameter, which is part of a key's identity.
 * @param Set<TrackKeyRef> selectedKeys The current selection.
 * @return TrackRow The row with selection applied.
 */
internal fun TrackRow.withSelection(parameterId: ParameterId, selectedKeys: Set<TrackKeyRef>): TrackRow =
	copy(
		marks =
			marks.map { mark ->
				val selected = TrackKeyRef(parameterId, key, mark.keyIndex) in selectedKeys
				mark.copy(selection = if (selected) TrackMarkSelection.Selected else TrackMarkSelection.Unselected)
			},
		children = children.map { child -> child.withSelection(parameterId, selectedKeys) },
	)

/**
 * The key [ref] names, as the (track, parameter, key ordinal) the edit ops take, or null when its row has no
 * track in this projection.
 *
 * The null is what makes a stale ref harmless: a row that is gone, filtered out, or read-only (a group row,
 * a blend-shape binding) resolves to nothing, so the ref simply drops out of whatever acts on the selection.
 *
 * @param Parameter   parameter The projection's parameter.
 * @param TrackKeyRef ref       The key, as the sheet names it.
 * @return Triple? The key the edit ops take, or null.
 */
internal fun KeyformSheetProjection.trackKeyOf(parameter: Parameter, ref: TrackKeyRef): Triple<KeyformTrackRef, Parameter, Int>? =
	tracksByRowKey[ref.rowKey]?.let { track -> Triple(track, parameter, ref.keyIndex) }

/**
 * Resolves each ref across all section [projections], preserving order and dropping unresolved refs.
 *
 * @param Iterable refs        The keys, as the sheet names them.
 * @param List     projections Each targeted parameter and its tracks.
 * @return List Each resolved ref paired with its edit-op key.
 */
internal fun resolveTrackKeys(
	refs: Iterable<TrackKeyRef>,
	projections: List<Pair<Parameter, KeyformSheetProjection>>,
): List<Pair<TrackKeyRef, Triple<KeyformTrackRef, Parameter, Int>>> =
	refs.mapNotNull { ref ->
		projections
			.firstOrNull { (parameter, _) -> parameter.id == ref.parameterId }
			?.let { (parameter, projection) -> projection.trackKeyOf(parameter, ref) }
			?.let { key -> ref to key }
	}

/**
 * Previews ([commit] false) or commits ([commit] true) a drag of the entire key selection by
 * [fraction] of each key's parameter range.
 *
 * Both paths share the same range clamp; only [commit] records an undo step.
 *
 * @param EditorSession?      session     The editing session, or null to clear the preview.
 * @param List                projections Each targeted parameter and its tracks.
 * @param Float               fraction    The drag as a signed fraction of each parameter's range.
 * @param TrackKeyDragAnchor? anchor      The key under the pointer for exact commit placement, or null.
 * @param Boolean             commit      Whether the drag has been released.
 */
internal fun KeyformSheetViewState.dragKeySelection(
	session: EditorSession?,
	projections: List<Pair<Parameter, KeyformSheetProjection>>,
	fraction: Float,
	anchor: TrackKeyDragAnchor?,
	commit: Boolean,
) {
	val plan = resolveTrackKeys(session?.keySelection?.value.orEmpty(), projections)

	if (session == null || plan.isEmpty()) {
		dragPreviewFraction = null
	} else if (commit) {
		dragPreviewFraction = null
		session.dragTrackKeysKeepingSelection(plan, fraction, anchor)
	} else {
		dragPreviewFraction = session.model.value.limitedDragFraction(plan.map { (_, key) -> key }, fraction)
	}
}