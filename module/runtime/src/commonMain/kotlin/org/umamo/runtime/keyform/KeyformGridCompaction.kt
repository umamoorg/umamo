package org.umamo.runtime.keyform

import org.umamo.runtime.eval.EPS_SPAN
import org.umamo.runtime.model.ChannelValueKind
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId

/*
 * Exact-only keyform-grid compaction that drops every axis a track does not vary along and every
 * interior key bit-equal to the blend of its neighbors.
 *
 * Because Cubism keys every channel on every cell of a single bundled grid, fan-out produces many
 * constant tracks; compacting them lets the owner's static field take over.
 *
 * Comparison is always bit-exact, never epsilon-based.  The greedy drop set is verified by running
 * refinedToUnion and keeping any key whose restored slice is not bit-identical (adjacent drops can
 * restore through a different rounding sequence).
 *
 * For out-of-span safety, a pose outside any axis's key span falls back to the owner's static value,
 * so a non-spanning axis gates that fallback and is never dropped or lifted to a constant.
 */

/**
 * The outcome of compacting one track.
 *
 * @param TForm The cell payload type.
 */
sealed interface CompactionResult<TForm> {
	/**
	 * The track holds [form] at every pose, so the value belongs in its owner's static field.
	 */
	class Constant<TForm>(val form: TForm) : CompactionResult<TForm>

	/** The track still varies; [grid] is it, with the redundant axes and keys removed. */
	class Reduced<TForm>(val grid: KeyformGrid<TForm>) : CompactionResult<TForm>
}

/**
 * This grid with redundant axes and interior keys removed, or the constant it collapses to.
 *
 * Endpoint keys always stay so the axis span is preserved.  A sparse grid is returned unchanged
 * because its missing cells cannot be tested.
 *
 * @param FormInterpolator  interpolator   The blend and exact-equality tests; must match what
 *                                         [refinedToUnion] uses.
 * @param ChannelValueKind? valueKind      The track's value kind, or null for a geometry grid.
 * @param Function          axisSpansRange Whether an axis's keys bracket its parameter's range.
 *                                         Non-spanning axes gate the out-of-span fallback and are
 *                                         never dropped or lifted.
 * @return CompactionResult The constant the track collapses to, or the reduced grid.
 */
fun <TForm> KeyformGrid<TForm>.compacted(
	interpolator: FormInterpolator<TForm>,
	valueKind: ChannelValueKind? = null,
	axisSpansRange: (KeyformAxis) -> Boolean = { true },
): CompactionResult<TForm> {
	if (!isDense) {
		return CompactionResult.Reduced(this)
	}

	// A flag snaps to the floor cell rather than blending, so the neighbor-blend test does not apply to its
	// interior keys.
	val allowsInteriorKeyDrop = valueKind != ChannelValueKind.FLAG
	var working = this
	// Axes first: dropping one shrinks every later pass, and it can expose a key that is now interpolable.
	// The last axis is left for the constant check below, which has the form to hand back to the owner.
	var axisIndex = 0

	while (axisIndex < working.axes.size) {
		if (working.axes.size > 1 && axisSpansRange(working.axes[axisIndex]) && working.isConstantAlong(axisIndex, interpolator)) {
			working = working.withAxisDropped(axisIndex)
		} else {
			axisIndex++
		}
	}

	// A single remaining axis that the track does not vary along leaves one constant form for the owner -
	// but only when the axis spans its range, else out-of-span poses must keep falling to the static.
	if (working.axes.size == 1 && axisSpansRange(working.axes[0]) && working.isConstantAlong(0, interpolator)) {
		val soleForm = working.cells.firstOrNull()?.form ?: return CompactionResult.Reduced(working)

		return CompactionResult.Constant(soleForm)
	}

	if (working.axes.isEmpty()) {
		val soleForm = working.cells.firstOrNull()?.form ?: return CompactionResult.Reduced(working)

		return CompactionResult.Constant(soleForm)
	}

	if (!allowsInteriorKeyDrop) {
		return CompactionResult.Reduced(working)
	}

	return CompactionResult.Reduced(working.withVerifiedInteriorKeyDrops(interpolator))
}

/**
 * This grid with every interior key dropped whose restoration by [refinedToUnion] is bit-exact.
 *
 * A greedy drop is justified against neighbors that may drop later, so the greedy result is checked by
 * running the actual inverse and re-run with every key of a slice that failed to restore held back.
 *
 * @param FormInterpolator interpolator The blend and exact-equality tests.
 * @return KeyformGrid The reduced grid whose refinement restores this grid bit-for-bit.
 */
private fun <TForm> KeyformGrid<TForm>.withVerifiedInteriorKeyDrops(interpolator: FormInterpolator<TForm>): KeyformGrid<TForm> {
	val mustKeep = HashMap<ParameterId, MutableSet<Float>>()

	// Terminates because each retry adds at least one key to mustKeep and the grid is finite.
	// Any mismatch involves a dropped key, so holding offending keys back converges to a
	// bit-exact inverse.
	while (true) {
		val reduced = withGreedyInteriorKeyDrops(interpolator, mustKeep)

		if (reduced === this) {
			return this
		}

		val unionKeysByParameter = axes.associate { axis -> axis.parameterId to axis.keys }
		val restored = reduced.refinedToUnion(unionKeysByParameter, emptyMap(), interpolator)
		val offending = mismatchedKeyValues(restored, interpolator)

		if (offending.isEmpty()) {
			return reduced
		}

		var heldBackNewKey = false

		for ((parameterId, keyValues) in offending) {
			if (mustKeep.getOrPut(parameterId) { HashSet() }.addAll(keyValues)) {
				heldBackNewKey = true
			}
		}

		// No new key to hold back (e.g. a form that does not equal itself), so retrying would loop.
		if (!heldBackNewKey) {
			return this
		}
	}
}

/**
 * The greedy interior-key drop pass, skipping any key value listed in [mustKeep].
 *
 * @param FormInterpolator interpolator The blend and exact-equality tests.
 * @param Map              mustKeep     Key values (per parameter) that a prior verification round proved non-restorable.
 * @return KeyformGrid The reduced grid, or this same instance when nothing dropped.
 */
private fun <TForm> KeyformGrid<TForm>.withGreedyInteriorKeyDrops(
	interpolator: FormInterpolator<TForm>,
	mustKeep: Map<ParameterId, Set<Float>>,
): KeyformGrid<TForm> {
	var working = this

	for (targetAxisIndex in working.axes.indices) {
		var keyIndex = 1

		while (keyIndex < working.axes[targetAxisIndex].keys.size - 1) {
			val axis = working.axes[targetAxisIndex]
			val keptExplicitly = mustKeep[axis.parameterId]?.contains(axis.keys[keyIndex]) == true

			if (!keptExplicitly && working.isKeyInterpolable(targetAxisIndex, keyIndex, interpolator)) {
				working = working.withKeyIndexDropped(targetAxisIndex, keyIndex)
			} else {
				keyIndex++
			}
		}
	}

	return working
}

/**
 * Key values (per parameter) touched by any cell whose counterpart in [restored] is not bit-equal.
 *
 * Reports every coordinate of a mismatched cell; re-keeping an already-kept key is a no-op, and
 * holding back the dropped key among them guarantees the next round converges.
 *
 * @param KeyformGrid      restored     This grid's shape rebuilt from the reduced grid by [refinedToUnion].
 * @param FormInterpolator interpolator Supplies the exact-equality test.
 * @return Map The offending key values per parameter; empty when the round trip is bit-exact.
 */
private fun <TForm> KeyformGrid<TForm>.mismatchedKeyValues(
	restored: KeyformGrid<TForm>,
	interpolator: FormInterpolator<TForm>,
): Map<ParameterId, Set<Float>> {
	val offending = HashMap<ParameterId, MutableSet<Float>>()
	val restoredByIndex = restored.cells.associate { cell -> restored.linearIndexOf(cell.coordinate) to cell.form }

	for (cell in cells) {
		val counterpart = restoredByIndex[linearIndexOf(cell.coordinate)]

		if (counterpart != null && interpolator.isExactlyEqual(counterpart, cell.form)) {
			continue
		}

		for (axisIndex in axes.indices) {
			val axis = axes[axisIndex]
			offending.getOrPut(axis.parameterId) { HashSet() }.add(axis.keys[cell.coordinate[axisIndex]])
		}
	}

	return offending
}

/**
 * Whether every cell of this grid is bit-equal to its counterpart at key index 0 along [axisIndex].
 *
 * @param Int              axisIndex    The axis to test.
 * @param FormInterpolator interpolator Supplies the exact-equality test.
 * @return Boolean True when the track does not vary along that axis.
 */
private fun <TForm> KeyformGrid<TForm>.isConstantAlong(axisIndex: Int, interpolator: FormInterpolator<TForm>): Boolean {
	val keyCount = axes[axisIndex].keys.size

	if (keyCount <= 1) {
		return true
	}

	val formByIndex = cells.associate { cell -> linearIndexOf(cell.coordinate) to cell.form }

	for (cell in cells) {
		if (cell.coordinate[axisIndex] == 0) {
			continue
		}

		val baseCoordinate = cell.coordinate.copyOf().also { it[axisIndex] = 0 }
		val baseForm = formByIndex[linearIndexOf(baseCoordinate)] ?: return false

		if (!interpolator.isExactlyEqual(baseForm, cell.form)) {
			return false
		}
	}

	return true
}

/**
 * Whether the slice at [keyIndex] on [axisIndex] is bit-equal to the blend of its neighbors and
 * can be restored by [refinedToUnion].
 *
 * @param Int              axisIndex    The axis the key sits on.
 * @param Int              keyIndex     The interior key's index.
 * @param FormInterpolator interpolator The blend and exact-equality tests.
 * @return Boolean True when the key carries no information and can be restored.
 */
private fun <TForm> KeyformGrid<TForm>.isKeyInterpolable(
	axisIndex: Int,
	keyIndex: Int,
	interpolator: FormInterpolator<TForm>,
): Boolean {
	val keys = axes[axisIndex].keys

	// A key closer than EPS_SPAN to a neighbor could never be put back: withKeyInserted refuses a span the
	// evaluator cannot resolve.  Both keys of such a pair stay, whatever they hold.
	if (keys[keyIndex] - keys[keyIndex - 1] < EPS_SPAN || keys[keyIndex + 1] - keys[keyIndex] < EPS_SPAN) {
		return false
	}

	val span = keys[keyIndex + 1] - keys[keyIndex - 1]
	val fraction = (keys[keyIndex] - keys[keyIndex - 1]) / span
	val formByIndex = cells.associate { cell -> linearIndexOf(cell.coordinate) to cell.form }

	for (cell in cells) {
		if (cell.coordinate[axisIndex] != keyIndex) {
			continue
		}

		val lowerCoordinate = cell.coordinate.copyOf().also { it[axisIndex] = keyIndex - 1 }
		val upperCoordinate = cell.coordinate.copyOf().also { it[axisIndex] = keyIndex + 1 }
		val lowerForm = formByIndex[linearIndexOf(lowerCoordinate)] ?: return false
		val upperForm = formByIndex[linearIndexOf(upperCoordinate)] ?: return false

		if (!interpolator.isExactlyEqual(interpolator.interpolate(lowerForm, upperForm, fraction), cell.form)) {
			return false
		}
	}

	return true
}

/**
 * This grid with [axisIndex] removed, keeping the key-index-0 slice.
 *
 * Only ever called on an axis this track is constant along, so which slice survives is immaterial - unlike
 * [withAxisCollapsed], which must pick a slice by parameter value because it is discarding real motion.
 *
 * @param Int axisIndex The axis to drop.
 * @return KeyformGrid The grid one dimension smaller.
 */
private fun <TForm> KeyformGrid<TForm>.withAxisDropped(axisIndex: Int): KeyformGrid<TForm> {
	val newAxes = axes.filterIndexed { index, _ -> index != axisIndex }
	val newCells =
		cells
			.filter { cell -> cell.coordinate[axisIndex] == 0 }
			.map { cell ->
				val reduced = IntArray(cell.coordinate.size - 1)
				var writeIndex = 0

				for (readIndex in cell.coordinate.indices) {
					if (readIndex != axisIndex) {
						reduced[writeIndex] = cell.coordinate[readIndex]
						writeIndex++
					}
				}

				KeyformCell(reduced, cell.form)
			}

	return KeyformGrid(newAxes, newCells)
}

/**
 * This grid with key [keyIndex] dropped from [axisIndex], re-projecting the coordinates above it.
 *
 * The index-addressed counterpart of [withKeyRemoved], without that function's collapse guard: compaction
 * only ever drops interior keys, so at least the two endpoints always remain.
 *
 * @param Int axisIndex The axis to drop a key from.
 * @param Int keyIndex  The key index to drop.
 * @return KeyformGrid The grid with the key removed.
 */
private fun <TForm> KeyformGrid<TForm>.withKeyIndexDropped(axisIndex: Int, keyIndex: Int): KeyformGrid<TForm> {
	val oldKeys = axes[axisIndex].keys
	val newKeys = FloatArray(oldKeys.size - 1)
	oldKeys.copyInto(newKeys, destinationOffset = 0, startIndex = 0, endIndex = keyIndex)
	oldKeys.copyInto(newKeys, destinationOffset = keyIndex, startIndex = keyIndex + 1, endIndex = oldKeys.size)
	val newAxes = axes.toMutableList()
	newAxes[axisIndex] = KeyformAxis(axes[axisIndex].parameterId, newKeys)
	val newCells =
		cells.mapNotNull { cell ->
			val keyOnAxis = cell.coordinate[axisIndex]

			when {
				keyOnAxis == keyIndex -> null
				keyOnAxis > keyIndex -> KeyformCell(cell.coordinate.copyOf().also { it[axisIndex] = keyOnAxis - 1 }, cell.form)
				else -> cell
			}
		}

	return KeyformGrid(newAxes.toList(), newCells)
}