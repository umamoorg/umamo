package org.umamo.interop.moc3.import

import org.umamo.format.moc3.model.KeyformBinding
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import kotlin.math.abs

/*
 * Shared keyform-grid conversion helpers used by deformer, drawable, glue, and part imports.
 */

/**
 * Builds a runtime keyform grid over [binding], one cell per grid index.
 *
 * A zero-axis binding becomes a single-cell grid so static draw order and opacity are preserved.
 *
 * @param Moc3ImportContext context The import's derived state, for the parameter id table.
 * @param KeyformBinding?   binding The object's keyform binding.
 * @param Function          formAt  The typed form payload at a grid index, or null to skip the cell.
 * @return KeyformGrid<TForm>? The grid, or null when [binding] is null.
 */
internal fun <TForm : Any> gridOf(
	context: Moc3ImportContext,
	binding: KeyformBinding?,
	formAt: (gridIndex: Int) -> TForm?,
): KeyformGrid<TForm>? {
	if (binding == null) {
		return null
	}

	// MOC3 §5.6: axes are in stride order (first = fastest varying), matching the runtime grid's
	// stride folding, so keyIndices(gridIndex) is the cell coordinate as-is.
	val axes =
		binding.axes.map { axis ->
			KeyformAxis(
				parameterId = context.parameterIds.getOrElse(axis.parameterIndex) { ParameterId("") },
				keys = axis.keyPositions.copyOf(),
			)
		}
	val cells =
		(0 until binding.gridSize).mapNotNull { gridIndex ->
			formAt(gridIndex)?.let { form -> KeyformCell(binding.keyIndices(gridIndex), form) }
		}

	return KeyformGrid(axes, cells)
}

/**
 * Returns the stride-folded grid index whose keys are nearest each driving parameter's default.
 *
 * Used as the editor's rest-state reference cell (matching `:runtime`'s `referenceCellOf`).
 *
 * @param Moc3ImportContext context The import's derived state, for parameter defaults.
 * @param KeyformBinding?   binding The object's keyform binding, or null for a static object.
 * @return Int The default-pose grid index (0 when static or degenerate).
 */
internal fun defaultCellIndexOf(
	context: Moc3ImportContext,
	binding: KeyformBinding?,
): Int {
	if (binding == null) {
		return 0
	}

	var linearIndex = 0
	var stride = 1

	for (axis in binding.axes) {
		val defaultValue = context.defaultValueAt(axis.parameterIndex)
		var nearestKey = 0

		for (keyIndex in axis.keyPositions.indices) {
			if (abs(axis.keyPositions[keyIndex] - defaultValue) < abs(axis.keyPositions[nearestKey] - defaultValue)) {
				nearestKey = keyIndex
			}
		}

		linearIndex += nearestKey * stride
		stride *= axis.keyCount
	}

	return linearIndex
}