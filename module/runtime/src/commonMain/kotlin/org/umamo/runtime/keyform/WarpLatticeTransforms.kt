package org.umamo.runtime.keyform

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.WarpForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.depthAt
import org.umamo.runtime.model.isFlat
import org.umamo.runtime.model.latticeDepthOf
import org.umamo.runtime.model.latticeLayout

/*
 * Transforms of a warp's whole lattice: every form it carries, at once.
 *
 * A warp evaluates no rest lattice; its geometry is the absolute control points of its grid cells, and its
 * blend shapes are absolute lattices measured against the grid at the default pose.  So moving "the
 * lattice" means moving every one of those forms the same way, or the evaluated lattice and the blend-shape
 * deltas stop agreeing.  These are the two ways the editor moves it: a shift that leaves every keyed motion
 * as it was (a rest reshape), and a map applied to every form alike, which for an affine carries the motion
 * along (a whole-deformer transform).  Only the second carries the default form: a reshape is what the default form
 * exists to undo.
 */

/**
 * This warp with [delta] added to every point of every lattice it carries, each grid cell and each blend-shape
 * form, and [depthDelta] added to every grid cell's depth.  The render channels and the default form are untouched.
 *
 * The evaluated lattice moves by exactly [delta] at every pose: the grid blend's weights sum to 1, and a
 * blend shape's contribution is its form minus the grid at the default pose, both of which move by [delta].
 * That is what reshaping the lattice at rest means - every keyed motion stays what it was.  The depth moves the same
 * way, by the same argument over the grid alone.
 *
 * @param FloatArray   delta      Interleaved (x, y) offsets, one pair per control point, in the warp's parent space.
 * @param LatticeDepth depthDelta How far each control point moves in depth, in world px; flat moves none.
 * @return Deformer.Warp The shifted warp, or this when [delta] does not hold one pair per control point.
 */
fun Deformer.Warp.withLatticeShifted(delta: FloatArray, depthDelta: LatticeDepth = LatticeDepth.Flat): Deformer.Warp {
	val pointCount = latticeLayout.pointCount

	if (delta.size != pointCount * 2) {
		return this
	}

	val mapDepth: (LatticeDepth) -> LatticeDepth =
		if (depthDelta.isFlat) {
			{ depth -> depth }
		} else {
			{ depth -> latticeDepthOf(FloatArray(pointCount) { pointIndex -> depth.depthAt(pointIndex) + depthDelta.depthAt(pointIndex) }) }
		}

	return withEveryPosedLatticeMapped(mapDepth) { points ->
		val shifted = points.copyOf()
		val count = minOf(shifted.size, delta.size)

		for (componentIndex in 0 until count) {
			shifted[componentIndex] += delta[componentIndex]
		}

		shifted
	}
}

/**
 * This warp with [map] applied to the control points of every grid cell, every non-null blend-shape form, and the
 * default form, the forms' other fields kept: the one walk over every lattice a warp carries, for any edit that must
 * move them all alike (an affine, a resample onto a new grid, re-expressing a child in a reshaped parent).
 * Each depth goes through [mapDepth], kept as it is by default: an edit that moves the points in depth or
 * renumbers them passes its own.  Blend shapes carry no depth.
 *
 * An affine map applied this way ([org.umamo.runtime.model.applyAffine]) moves the evaluated lattice by that affine at
 * every pose: an affine map commutes with the grid's weighted blend (the weights sum to 1), and a blend shape's
 * contribution, a difference of two lattices, turns with the linear part.
 *
 * @param Function mapDepth Maps one lattice's depth to the depth of the mapped points; the same depth by default.
 * @param Function map      Maps one form's interleaved control points to new ones (a fresh array).
 * @return Deformer.Warp The mapped warp.
 */
fun Deformer.Warp.withEveryLatticeMapped(
	mapDepth: (LatticeDepth) -> LatticeDepth = { depth -> depth },
	map: (FloatArray) -> FloatArray,
): Deformer.Warp =
	withEveryPosedLatticeMapped(mapDepth, map).copy(
		defaultLattice = defaultLattice?.let { form -> WarpLatticeForm(map(form.controlPoints), mapDepth(form.depth)) },
	)

/**
 * This warp with [map] and [mapDepth] applied to every lattice a pose can show, the grid cells and the blend-shape
 * forms, and the default form as it was.
 *
 * @param Function mapDepth Maps one grid cell's depth to the depth of the mapped points.
 * @param Function map      Maps one form's interleaved control points to new ones (a fresh array).
 * @return Deformer.Warp The mapped warp.
 */
private fun Deformer.Warp.withEveryPosedLatticeMapped(mapDepth: (LatticeDepth) -> LatticeDepth, map: (FloatArray) -> FloatArray): Deformer.Warp {
	val mappedGrid =
		geometryGrid?.let { grid ->
			KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, WarpLatticeForm(map(cell.form.controlPoints), mapDepth(cell.form.depth))) })
		}
	val mappedBlendShapes =
		blendShapes.map { binding ->
			binding.copy(
				forms =
					binding.forms.map { form ->
						form?.let { WarpForm(map(form.controlPoints), form.opacity, form.multiplyColor, form.screenColor) }
					},
			)
		}

	return copy(geometryGrid = mappedGrid, blendShapes = mappedBlendShapes)
}