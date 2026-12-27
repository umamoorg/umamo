package org.umamo.runtime.keyform

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm

/*
 * Transforms of a bone's whole pivot: every form it carries, at once.
 *
 * A bone keeps no rest pivot; its geometry is the absolute pivot of each grid cell, and its blend shapes are absolute
 * pivots measured against the grid at the default pose.  So moving "the bone" means moving every one of those forms
 * the same way, or the evaluated pivot and the blend-shape deltas stop agreeing.  The warp's twin is
 * WarpLatticeTransforms.kt.
 */

/**
 * This bone with ([deltaX], [deltaY]) added to the origin of every pivot it carries, each grid cell and each
 * blend-shape form.  Angles, scales, and the render channels are untouched.
 *
 * The evaluated origin moves by exactly the delta at every pose: the grid blend's weights sum to 1, and a blend
 * shape's contribution is its form minus the grid at the default pose, both of which move by the delta.  That is what
 * moving the bone's head at rest means - every keyed motion stays what it was.
 *
 * @param Float deltaX How far the origin moves along x, in the bone's parent space.
 * @param Float deltaY How far it moves along y.
 * @return Deformer.Rotation The shifted bone.
 */
fun Deformer.Rotation.withPivotsShifted(deltaX: Float, deltaY: Float): Deformer.Rotation =
	withEveryPivotMapped { pivot -> RotationPivotForm(pivot.originX + deltaX, pivot.originY + deltaY, pivot.angle, pivot.scale) }

/**
 * This bone with [map] applied to the pivot of every grid cell and every non-null blend-shape form, the forms' other
 * fields kept: the one walk over every pivot a bone carries, for any edit that must move them all alike.
 *
 * A map that moves every origin by one affine, adds one angle, and multiplies by one scale moves the evaluated pivot
 * the same way at every pose: each commutes with the grid's weighted blend (the weights sum to 1), and a blend
 * shape's contribution, a difference of two pivots, takes the linear part.
 *
 * @param Function map Maps one form's pivot to a new one.
 * @return Deformer.Rotation The mapped bone.
 */
fun Deformer.Rotation.withEveryPivotMapped(map: (RotationPivotForm) -> RotationPivotForm): Deformer.Rotation {
	val mappedGrid = geometryGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, map(cell.form)) }) }
	val mappedBlendShapes =
		blendShapes.map { binding ->
			binding.copy(
				forms =
					binding.forms.map { form ->
						form?.let {
							val mapped = map(RotationPivotForm(form.originX, form.originY, form.angle, form.scale))
							RotationForm(mapped.originX, mapped.originY, mapped.angle, mapped.scale, form.flipX, form.flipY, form.opacity, form.multiplyColor, form.screenColor)
						}
					},
			)
		}

	return copy(geometryGrid = mappedGrid, blendShapes = mappedBlendShapes)
}