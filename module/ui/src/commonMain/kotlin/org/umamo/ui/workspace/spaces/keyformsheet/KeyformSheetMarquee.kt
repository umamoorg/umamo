package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.geometry.Rect
import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.tracks.TrackAxis
import org.umamo.ui.tracks.TrackWindow
import org.umamo.ui.tracks.flattenTrackRows
import org.umamo.ui.tracks.laneMarkOffsetX
import org.umamo.ui.tracks.shownMarks

/**
 * Returns every key enclosed by window-space [region] across visible sections, including keys
 * under collapsed group summary marks.  Walks only flattened visible rows because `laneBounds`
 * retains stale bounds for collapsed children.
 *
 * @param Rect             region              Marquee rectangle in window coordinates.
 * @param List             projections         Targeted parameters and their projections.
 * @param Map              laneBounds          Last reported window bounds per lane.
 * @param Float            markRadiusPx        Mark radius (matches lane end inset).
 * @param TrackWindow      window              Shared visible range slice.
 * @param Set<String>      expandedKeys        Expanded group row keys.
 * @param Set<ParameterId> collapsedParameters Collapsed parameter section ids.
 * @return Set<TrackKeyRef> Enclosed keys.
 */
internal fun keysWithin(
	region: Rect,
	projections: List<Pair<Parameter, KeyformSheetProjection>>,
	laneBounds: Map<SheetLane, Rect>,
	markRadiusPx: Float,
	window: TrackWindow,
	expandedKeys: Set<String>,
	collapsedParameters: Set<ParameterId>,
): Set<TrackKeyRef> {
	val enclosed = mutableSetOf<TrackKeyRef>()

	for ((parameter, projection) in projections) {
		if (parameter.id in collapsedParameters) {
			continue
		}

		val (domainStart, domainEnd) = parameterDomain(parameter)
		val axis = window.axisOver(TrackAxis(domainStart, domainEnd))

		for (line in flattenTrackRows(projection.rows, expandedKeys)) {
			val row = line.row
			val bounds = laneBounds[SheetLane(parameter.id, row.key)] ?: continue
			// Blend-shape rows are not keyform grids and have no selectable keys.
			val selectable = row.key in projection.groupRowKeys || projection.tracksByRowKey.containsKey(row.key)

			if (!selectable || !bounds.overlapsVertically(region)) {
				continue
			}

			for ((keyIndex, position) in shownMarks(line)) {
				// Use the shared mark-offset mapping so hit-testing matches drawn positions.
				val drawnX = bounds.left + laneMarkOffsetX(axis, position, bounds.width, markRadiusPx)

				if (drawnX in region.left..region.right) {
					enclosed.addAll(projection.keysOfMark(parameter.id, row.key, keyIndex))
				}
			}
		}
	}

	return enclosed
}

/**
 * Whether two rectangles share any vertical extent - the marquee's row test.
 *
 * @param Rect other The rectangle to test against.
 * @return Boolean True when their vertical extents overlap.
 */
private fun Rect.overlapsVertically(other: Rect): Boolean = top < other.bottom && bottom > other.top