package org.umamo.runtime.keyform

import org.umamo.runtime.eval.EPS_KEY
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import kotlin.math.abs

/*
 * Pure shape queries and edits over a KeyformGrid: strides, linear cell index, density checks,
 * and axis removal.  Lives in :runtime because the CMO3 and MOC3 importers need it and cannot
 * depend on :edit.
 */

/**
 * The grid's linear cell extent, equal to the product of every axis's key count.
 *
 * Zero for a grid with an empty axis; the delta-texture sizing in :render clamps its copy to at
 * least 1.
 *
 * @return Int The number of cells a dense grid of this shape holds.
 */
val KeyformGrid<*>.cellCount: Int
	get() = axes.fold(1) { count, axis -> count * axis.keys.size }

/**
 * Whether this grid holds exactly one cell per coordinate in its shape.
 *
 * CMO3 grids can arrive sparse when Cmo3Import drops cells with unresolved form GUIDs.  Compaction
 * and refinement check this first so they never invent missing cells.
 *
 * @return Boolean True when the grid is dense and every cell index is in range and distinct.
 */
val KeyformGrid<*>.isDense: Boolean
	get() {
		val expectedCellCount = cellCount

		if (expectedCellCount <= 0 || cells.size != expectedCellCount) {
			return false
		}

		val seenIndices = HashSet<Int>(cells.size)

		for (cell in cells) {
			if (cell.coordinate.size != axes.size) {
				return false
			}

			val linearIndex = linearIndexOf(cell.coordinate)

			if (linearIndex < 0 || linearIndex >= expectedCellCount || !seenIndices.add(linearIndex)) {
				return false
			}
		}

		return true
	}

/**
 * The index of the axis keying on [parameterId], or -1 when this grid has no such axis.
 *
 * @param ParameterId parameterId The parameter to look for.
 * @return Int The axis index, or -1 when absent.
 */
fun KeyformGrid<*>.axisIndexOf(parameterId: ParameterId): Int = axes.indexOfFirst { axis -> axis.parameterId == parameterId }

/**
 * This grid with the axis for [parameterId] removed, keeping the slice at the key nearest
 * [keepKeyValue].
 *
 * Keeps the nearest key without interpolating, so a [keepKeyValue] between keys discards the
 * blended pose.
 *
 * @param ParameterId parameterId  The axis parameter to remove.
 * @param Float       keepKeyValue The parameter value whose nearest key slice survives.
 * @return KeyformGrid? The collapsed grid, this same instance if the axis was absent, or null if
 *                      no axes remain.
 */
fun <TForm> KeyformGrid<TForm>.withAxisCollapsed(parameterId: ParameterId, keepKeyValue: Float): KeyformGrid<TForm>? {
	val axisIndex = axisIndexOf(parameterId)

	if (axisIndex < 0) {
		return this
	}

	val newAxes = axes.filterIndexed { index, _ -> index != axisIndex }

	if (newAxes.isEmpty()) {
		return null
	}

	val keepIndex = nearestKeyIndex(axes[axisIndex].keys, keepKeyValue)
	val newCells =
		cells
			.filter { cell -> cell.coordinate[axisIndex] == keepIndex }
			.map { cell -> KeyformCell(cell.coordinate.withElementRemoved(axisIndex), cell.form) }

	return KeyformGrid(newAxes, newCells)
}

/**
 * Collapses the axis for [parameterId] like [withAxisCollapsed], except removing the last axis
 * retains the kept slice as an axis-less one-cell grid.
 *
 * Used for geometry grids, whose cells hold the owner's shape (lattice, pivot, or drawable form)
 * so dropping the grid would lose it.
 *
 * @param ParameterId parameterId  The axis parameter to remove.
 * @param Float       keepKeyValue The parameter value whose nearest key slice survives.
 * @return KeyformGrid? The collapsed grid, this if the axis was absent, or null only when the last
 *                      axis's kept slice has no cell (a sparse grid).
 */
fun <TForm> KeyformGrid<TForm>.withAxisCollapsedKeepingCell(parameterId: ParameterId, keepKeyValue: Float): KeyformGrid<TForm>? {
	val axisIndex = axisIndexOf(parameterId)

	if (axisIndex < 0) {
		return this
	}

	if (axes.size > 1) {
		return withAxisCollapsed(parameterId, keepKeyValue)
	}

	val keepIndex = nearestKeyIndex(axes[axisIndex].keys, keepKeyValue)
	val kept = cells.firstOrNull { cell -> cell.coordinate[axisIndex] == keepIndex } ?: return null

	return KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), kept.form)))
}

/**
 * The index of the key on [parameterId]'s axis within [EPS_KEY] of [value], or -1.
 *
 * Shares the evaluator's [EPS_KEY] snap tolerance so authoring ops agree with what renders.
 *
 * @param ParameterId parameterId The axis to look on.
 * @param Float       value       The pose value.
 * @return Int The key index, or -1 when the axis is absent or no key is in range.
 */
fun KeyformGrid<*>.keyIndexAt(parameterId: ParameterId, value: Float): Int {
	val axisIndex = axisIndexOf(parameterId)

	if (axisIndex < 0) {
		return -1
	}

	return axes[axisIndex].keys.indexOfFirst { key -> abs(key - value) < EPS_KEY }
}

/**
 * Result of collapsing an axis across an owner's channel tracks: the surviving tracks and the value
 * each fully-collapsed track held on its kept slice.
 *
 * Callers write [lifted] into the owner's static fields so collapsing a track preserves the neutral
 * appearance.
 *
 * @property ChannelGrids channelGrids The scrubbed tracks.
 * @property Map          lifted       Per fully-collapsed channel, the value its kept slice held.
 */
class CollapsedChannels(
	val channelGrids: ChannelGrids,
	val lifted: Map<FormChannel, ChannelValue>,
)

/**
 * Collapses the axis for [parameterId] across all channel tracks on this owner, lifting the kept
 * slice's value for any track that drops entirely.  A sparse grid missing its kept cell lifts
 * nothing.
 *
 * @param ParameterId parameterId  The axis parameter to remove from every track.
 * @param Float       keepKeyValue The parameter value whose nearest key slice survives.
 * @return CollapsedChannels The scrubbed tracks plus lifted slice values, or this instance with
 *                           nothing lifted when no track referenced the parameter.
 */
fun ChannelGrids.withAxisCollapsedLifting(parameterId: ParameterId, keepKeyValue: Float): CollapsedChannels {
	var changed = false
	val scrubbed = LinkedHashMap<FormChannel, KeyformGrid<ChannelValue>>(gridsByChannel.size)
	val lifted = LinkedHashMap<FormChannel, ChannelValue>()

	for ((channel, grid) in gridsByChannel) {
		val collapsed = grid.withAxisCollapsed(parameterId, keepKeyValue)

		if (collapsed === grid) {
			scrubbed[channel] = grid

			continue
		}

		changed = true

		if (collapsed != null) {
			scrubbed[channel] = collapsed

			continue
		}

		val axisIndex = grid.axisIndexOf(parameterId)
		val keepIndex = nearestKeyIndex(grid.axes[axisIndex].keys, keepKeyValue)
		val keptCell = grid.cells.firstOrNull { cell -> cell.coordinate.getOrNull(axisIndex) == keepIndex }

		if (keptCell != null) {
			lifted[channel] = keptCell.form
		}
	}

	return if (changed) CollapsedChannels(ChannelGrids(scrubbed), lifted) else CollapsedChannels(this, emptyMap())
}

/**
 * The index of the key in [keys] nearest [value] (0 for an empty axis, defensively).
 *
 * @param FloatArray keys  The axis's key positions.
 * @param Float      value The parameter value to match.
 * @return Int The nearest key's index.
 */
fun nearestKeyIndex(keys: FloatArray, value: Float): Int {
	if (keys.isEmpty()) {
		return 0
	}

	var bestIndex = 0
	var bestDistance = abs(keys[0] - value)

	for (keyIndex in 1 until keys.size) {
		val distance = abs(keys[keyIndex] - value)

		if (distance < bestDistance) {
			bestDistance = distance
			bestIndex = keyIndex
		}
	}

	return bestIndex
}

/**
 * A copy of this coordinate array with the element at [removeIndex] dropped (length shrinks by one).
 *
 * @param Int removeIndex The element index to drop.
 * @return IntArray The shortened coordinate.
 */
private fun IntArray.withElementRemoved(removeIndex: Int): IntArray {
	val result = IntArray(size - 1)
	var writeIndex = 0

	for (readIndex in indices) {
		if (readIndex != removeIndex) {
			result[writeIndex] = this[readIndex]
			writeIndex++
		}
	}

	return result
}