package org.umamo.runtime.eval

import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.depthAt

/*
 * Pure keyform-grid sampling: the multilinear corner selection and the pose-sampling helpers that
 * both the renderer's evaluator (:render) and the MOC3 import (Moc3Import) must agree on.  It lives
 * here rather than in :render's eval so the import can compute the blend-shape delta reference (the
 * grid form at the DEFAULT pose) with the EXACT same arithmetic the evaluator later subtracts - any
 * divergence between the two would leak into every MOC3-imported blend shape as a residual offset.
 */

// Bracket tolerances match the Umamo C++ Runtime, needed for ULP-parity with the differential-oracle test.
// A value within EPS_KEY of a key snaps to it; a key span below EPS_SPAN contributes no fraction.
// runtime.keyform's grid algebra shares them: authoring a key closer than EPS_KEY to an existing one, or a
// span below EPS_SPAN, produces a grid this evaluator cannot resolve, so the algebra refuses both - and it
// must refuse against these exact values, not a second copy of them.

/**
 * The key-coincidence tolerance.  Public because :interop's keyform export refinement merges union
 * axes against the same snap distance the sampling here and the grid algebra use; every consumer
 * must bracket against this exact value, never a copy of it.
 */
public const val EPS_KEY: Float = 0.001f

internal const val EPS_SPAN = 0.0015f

// The Umamo C++ Runtime caps the multilinear corner set at 16 (kbCorners `maxc`); past that an axis snaps to its
// lower key instead of splitting.  Replicated for fidelity (matters only for >4 fractional axes).
private const val MAX_CORNERS = 16

/**
 * One axis's bracket of a parameter value: the lower key [index] and the [fraction] toward `index+1`
 * (0 when snapped exactly onto a key).
 */
public data class AxisBracket(val index: Int, val fraction: Float)

/**
 * A grid cell selected by the current parameters, addressed by its stride-folded [linearIndex], with
 * its multilinear [weight].
 */
public data class WeightedCell(val linearIndex: Int, val weight: Float)

/**
 * Brackets [value] against an axis's sorted [keys].  Returns null when the value is out of range
 * (the entity auto-hides / freezes), otherwise the lower key index and the blend fraction toward
 * the next key (0 when snapped onto a key).
 *
 * @param FloatArray keys  The axis's key positions (ascending parameter values).
 * @param Float      value The current parameter value on this axis.
 * @return AxisBracket? The bracket, or null when out of range.
 */
public fun bindBracket(keys: FloatArray, value: Float): AxisBracket? {
	val keyCount = keys.size

	if (keyCount <= 1) {
		if (keyCount == 0) {
			return AxisBracket(0, 0f)
		}

		return if (value > keys[0] - EPS_KEY && value < keys[0] + EPS_KEY) AxisBracket(0, 0f) else null
	}

	if (value < keys[0] - EPS_KEY || value >= keys[keyCount - 1] + EPS_KEY) {
		return null
	}

	if (value < keys[0] + EPS_KEY) {
		return AxisBracket(0, 0f)
	}

	var hi = 1

	while (hi < keyCount && keys[hi] + EPS_KEY <= value) {
		hi++
	}

	if (value <= keys[hi] - EPS_KEY) {
		val span = keys[hi] - keys[hi - 1]
		val fraction = if (span >= EPS_SPAN) (value - keys[hi - 1]) / span else 0f

		return AxisBracket(hi - 1, fraction)
	}

	return AxisBracket(hi, 0f)
}

/**
 * The multilinear corner set for [grid] at the current parameters, or null when any controlling axis
 * is out of range (the entity is frozen).  Each fractional axis doubles the corner
 * list (weights ×= frac / 1−frac) and folds a stride-based linear cell index, matching how
 * [cellsByLinearIndex] folds each [KeyformCell.coordinate].
 *
 * @param KeyformGrid grid       The entity's keyform grid (only its axes are read).
 * @param Function    paramValue Current value for a given parameter id.
 * @return List<WeightedCell>? The weighted corner cells, or null when hidden.
 */
public fun gridCorners(grid: KeyformGrid<*>, paramValue: (ParameterId) -> Float): List<WeightedCell>? {
	var corners = mutableListOf(WeightedCell(0, 1f))
	var stride = 1

	for (axis in grid.axes) {
		val bracket = bindBracket(axis.keys, paramValue(axis.parameterId)) ?: return null
		val split = bracket.fraction > 0f && corners.size * 2 <= MAX_CORNERS

		if (split) {
			val next = ArrayList<WeightedCell>(corners.size * 2)

			for (corner in corners) {
				next.add(
					WeightedCell(
						corner.linearIndex + bracket.index * stride,
						corner.weight * (1f - bracket.fraction),
					),
				)
				next.add(
					WeightedCell(
						corner.linearIndex + (bracket.index + 1) * stride,
						corner.weight * bracket.fraction,
					),
				)
			}

			corners = next
		} else {
			// Snap (on a key, or over the corner budget): every corner takes the lower key, weight kept.
			for (cornerIndex in corners.indices) {
				val corner = corners[cornerIndex]
				corners[cornerIndex] = WeightedCell(corner.linearIndex + bracket.index * stride, corner.weight)
			}
		}

		stride *= axis.keys.size
	}

	return corners
}

/**
 * Indexes a grid's cells by their stride-folded linear index (axis `a`'s stride = Π key counts of the
 * earlier axes), so a [WeightedCell.linearIndex] from [gridCorners] resolves to the matching cell.
 *
 * A delegate to the grid's own CACHED index: the grid is immutable, and building the map per call would
 * put hundreds of transient HashMaps on every scrub frame.
 *
 * @param KeyformGrid grid The grid to index.
 * @return Map<Int, KeyformCell> linear index → cell.
 */
public fun <TForm> cellsByLinearIndex(grid: KeyformGrid<TForm>): Map<Int, KeyformCell<TForm>> = grid.cellsByLinearIndex

/**
 * The cell a drawable's keyform-space base is taken from: on every axis the key nearest the parameter's default
 * (ties to the lower key), or the grid's first cell when no cell sits at that coordinate.  An importer makes
 * this cell's absolute positions the base (DrawableMesh.localPositions), so its delta is exactly zero and the
 * base is the rest shape whenever the default lands on keys.  The MOC3 import's index rule
 * (`Moc3KeyformImport.defaultCellIndexOf`) picks the same cell over the moc's own grid layout.
 *
 * @param KeyformGrid grid      The grid.
 * @param Function    defaultOf The default value per parameter id.
 * @return KeyformCell? The reference cell, or null for a grid with no cells.
 */
public fun <TForm> referenceCellOf(grid: KeyformGrid<TForm>, defaultOf: (ParameterId) -> Float): KeyformCell<TForm>? {
	if (grid.cells.isEmpty()) {
		return null
	}

	val coordinate =
		IntArray(grid.axes.size) { axisIndex ->
			val axis = grid.axes[axisIndex]
			val defaultValue = defaultOf(axis.parameterId)
			var nearestKey = 0

			for (keyIndex in axis.keys.indices) {
				if (kotlin.math.abs(axis.keys[keyIndex] - defaultValue) < kotlin.math.abs(axis.keys[nearestKey] - defaultValue)) {
					nearestKey = keyIndex
				}
			}

			nearestKey
		}

	return cellsByLinearIndex(grid)[grid.linearIndexOf(coordinate)] ?: grid.cells.first()
}

/**
 * The keyform-space base an importer gives a drawable whose keyforms it read as absolute positions: the
 * [referenceCellOf] cell's absolutes, copied.  [canvas] itself (one shared array) when there is no grid, when
 * the reference form's length does not match the mesh, or when its values are the canvas mesh's own - a
 * drawable with no deformer whose rest shape is its editable mesh.
 *
 * @param FloatArray  canvas     The canvas editable mesh.
 * @param KeyformGrid grid       The keyforms as read, or null for an unkeyed drawable.
 * @param Function    defaultOf  The default value per parameter id.
 * @param Function    absoluteOf A form's absolute positions.
 * @return FloatArray The base.
 */
public fun <TForm> keyformBaseOf(
	canvas: FloatArray,
	grid: KeyformGrid<TForm>?,
	defaultOf: (ParameterId) -> Float,
	absoluteOf: (TForm) -> FloatArray,
): FloatArray {
	val reference = grid?.let { keyedGrid -> referenceCellOf(keyedGrid, defaultOf) } ?: return canvas
	val absolute = absoluteOf(reference.form)

	if (absolute.size != canvas.size || absolute.contentEquals(canvas)) {
		return canvas
	}

	return absolute.copyOf()
}

/**
 * The drawable's grid form at the DEFAULT pose as position deltas vs the keyform-space base
 * (DrawableMesh.localPositions) - the shared blend-shape delta reference.  Null when the drawable is
 * ungridded, the default pose is out of the grid's range, or the grid has no cell there (the reference
 * is then zero).  Static per drawable: the CPU pose prep, the GPU delta-texture bake, and the MOC3
 * import all call this and must agree.
 *
 * @param Drawable drawable     The drawable.
 * @param Function defaultValue Default value per parameter id.
 * @return FloatArray? The interleaved reference deltas, or null.
 */
public fun meshGridDefaultDeltas(drawable: Drawable, defaultValue: (ParameterId) -> Float): FloatArray? = meshGridDefaultDeltas(drawable.geometryGrid, defaultValue)

/**
 * A mesh keyform grid's form at the DEFAULT pose as position deltas vs the base the grid's own deltas are measured
 * from: [meshGridDefaultDeltas] for a grid that is not a drawable's own, such as one influence of a skin holds.
 *
 * @param KeyformGrid? grid         The grid.
 * @param Function     defaultValue Default value per parameter id.
 * @return FloatArray? The interleaved deltas, or null when there is no grid, the default pose is out of its range, or
 *                     the grid has no cell there.
 */
public fun meshGridDefaultDeltas(grid: KeyformGrid<MeshDeltaForm>?, defaultValue: (ParameterId) -> Float): FloatArray? =
	blendedAt(grid, defaultValue) { form -> form.positionDeltas }

/**
 * The lattice control points grid-blended at the given pose, or null when the warp is unkeyed, the
 * pose is out of the grid's range, or the grid has no cell there.
 *
 * @param KeyformGrid? grid       The warp's keyform grid.
 * @param Function     paramValue Value per parameter id defining the pose.
 * @return FloatArray? The interleaved blended control points, or null.
 */
public fun warpControlPointsAt(grid: KeyformGrid<WarpLatticeForm>?, paramValue: (ParameterId) -> Float): FloatArray? =
	blendedAt(grid, paramValue) { form -> form.controlPoints }

/**
 * One float array of a keyform grid's forms, blended at a pose with the weights [gridCorners] gives.
 *
 * @param KeyformGrid? grid       The grid.
 * @param Function     paramValue Value per parameter id defining the pose.
 * @param Function     valuesOf   The array of a form to blend, the same length in every form of the grid.
 * @return FloatArray? The blended array, or null when there is no grid, the pose is out of its range, or no corner of
 *                     the pose has a cell.
 */
private fun <TForm> blendedAt(grid: KeyformGrid<TForm>?, paramValue: (ParameterId) -> Float, valuesOf: (TForm) -> FloatArray): FloatArray? {
	if (grid == null) {
		return null
	}

	val corners = gridCorners(grid, paramValue) ?: return null
	val byLinearIndex = cellsByLinearIndex(grid)
	var blended: FloatArray? = null

	for ((linearIndex, weight) in corners) {
		val form = byLinearIndex[linearIndex]?.form ?: continue
		val values = valuesOf(form)
		// The first corner that has a cell sizes the result, so a pose no cell covers blends to null and not to zeros.
		val target = blended ?: FloatArray(values.size)

		for (componentIndex in target.indices) {
			target[componentIndex] += weight * values[componentIndex]
		}

		blended = target
	}

	return blended
}

/**
 * The lattice's depths grid-blended at the given pose with the same corner weights as [warpControlPointsAt], or null
 * when the warp is unkeyed or the pose is out of the grid's range.  Flat when every corner it blends is flat.
 *
 * @param KeyformGrid? grid       The warp's keyform grid.
 * @param Function     paramValue Value per parameter id defining the pose.
 * @return LatticeDepth? The blended depth, or null.
 */
public fun warpDepthAt(grid: KeyformGrid<WarpLatticeForm>?, paramValue: (ParameterId) -> Float): LatticeDepth? {
	if (grid == null) {
		return null
	}

	val corners = gridCorners(grid, paramValue) ?: return null

	return warpDepthOver(grid, corners)
}

/**
 * The lattice's depths blended over [corners], for a caller that already walked the pose's corners for the points.
 *
 * @param KeyformGrid grid    The warp's keyform grid.
 * @param List        corners The weighted corner cells [gridCorners] gave at the pose.
 * @return LatticeDepth? The blended depth, or null when no corner resolves to a cell.
 */
public fun warpDepthOver(grid: KeyformGrid<WarpLatticeForm>, corners: List<WeightedCell>): LatticeDepth? {
	val byLinearIndex = cellsByLinearIndex(grid)
	var blended: FloatArray? = null
	var resolvedAnyCell = false

	// This is not the same as blendedAt() despite looking similar.
	for ((linearIndex, weight) in corners) {
		val form = byLinearIndex[linearIndex]?.form ?: continue
		resolvedAnyCell = true
		val depth = form.depth as? LatticeDepth.PerPoint ?: continue
		val target = blended ?: FloatArray(form.controlPoints.size / 2).also { blended = it }

		for (pointIndex in target.indices) {
			target[pointIndex] += weight * depth.depthAt(pointIndex)
		}
	}

	if (!resolvedAnyCell) {
		return null
	}

	return blended?.let { values -> LatticeDepth.PerPoint(values) } ?: LatticeDepth.Flat
}

/**
 * The rotation pivot transform grid-blended at the given pose, or null when unkeyed or out of range.
 *
 * The reflection flags are NOT here: they snap to the floor cell rather than blending, so they live as
 * FLAG channels on the deformer's ChannelGrids and are read through flagAt.
 *
 * @param KeyformGrid? grid       The rotation's geometry grid.
 * @param Function     paramValue Value per parameter id defining the pose.
 * @return RotationPivotForm? The blended transform, or null.
 */
public fun rotationFormAt(grid: KeyformGrid<RotationPivotForm>?, paramValue: (ParameterId) -> Float): RotationPivotForm? {
	if (grid == null) {
		return null
	}

	val corners = gridCorners(grid, paramValue) ?: return null
	val byLinearIndex = cellsByLinearIndex(grid)
	var originX = 0f
	var originY = 0f
	var angle = 0f
	var scale = 0f
	var resolvedAnyCell = false

	for ((linearIndex, weight) in corners) {
		val form = byLinearIndex[linearIndex]?.form ?: continue
		resolvedAnyCell = true
		originX += weight * form.originX
		originY += weight * form.originY
		angle += weight * form.angle
		scale += weight * form.scale
	}

	if (!resolvedAnyCell) {
		return null
	}

	return RotationPivotForm(originX, originY, angle, scale)
}