package org.umamo.edit.clipboard

import org.umamo.runtime.keyform.withEveryLatticeMapped
import org.umamo.runtime.keyform.withPivotsShifted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import kotlin.math.roundToInt

/*
 * Canvas placement for objects pasted from another document.  Objects preserve their offset from the world origin,
 * unless the destination document is empty, in which case it adopts the copied canvas.
 */

/**
 * Adopts [copied]'s canvas dimensions, world origin, and source-layer rendering flag when this model is empty.
 *
 * @param PuppetModel copied Source model.
 * @return PuppetModel Updated model, or this model if non-empty or if [copied] has no canvas size.
 */
internal fun PuppetModel.withCanvasOf(copied: PuppetModel): PuppetModel {
	val isEmpty = drawables.isEmpty() && deformers.isEmpty() && atlas.tiles.isEmpty()

	if (!isEmpty || copied.canvasWidth <= 0f || copied.canvasHeight <= 0f) {
		return this
	}

	return copy(
		canvasWidth = copied.canvasWidth,
		canvasHeight = copied.canvasHeight,
		worldOriginX = copied.worldOriginX,
		worldOriginZ = copied.worldOriginZ,
		rendersFromSourceLayers = copied.rendersFromSourceLayers,
	)
}

/**
 * Shifts this copy so its offset from [document]'s world origin matches its original offset, rounded to whole pixels so
 * artwork stays aligned under meshes.
 *
 * @param PuppetModel document Destination model.
 * @return ObjectCopy Positioned copy.
 */
internal fun ObjectCopy.placedOn(document: PuppetModel): ObjectCopy {
	val (right, up) = document.stepFromOrigin(model.worldOriginX, model.worldOriginZ)

	return movedBy(right, up)
}

/**
 * Computes the whole-pixel offset from another document's world origin to this model's.
 *
 * @param Float originX Source document world origin x.
 * @param Float originZ Source document world origin z.
 * @return Pair<Int, Int> Horizontal (right) and vertical (up) shift in pixels.
 */
internal fun PuppetModel.stepFromOrigin(originX: Float, originZ: Float): Pair<Int, Int> = (worldOriginX - originX).roundToInt() to (worldOriginZ - originZ).roundToInt()

/**
 * Translates root deformers, canvas meshes, and artwork sources by ([deltaX], [deltaZ]) pixels.  Child deformers and
 * parented local positions follow their parents.
 *
 * @param Int deltaX Horizontal shift right, in pixels.
 * @param Int deltaZ Vertical shift up, in pixels.
 * @return ObjectCopy Translated copy, or this copy if both deltas are zero.
 */
internal fun ObjectCopy.movedBy(deltaX: Int, deltaZ: Int): ObjectCopy {
	if (deltaX == 0 && deltaZ == 0) {
		return this
	}

	// Canvas y runs down.
	val right = deltaX.toFloat()
	val down = -deltaZ.toFloat()

	return ObjectCopy(
		model =
			model.copy(
				deformers = model.deformers.map { deformer -> if (deformer.parent == null) deformer.shifted(right, down) else deformer },
				drawables = model.drawables.map { drawable -> drawable.copy(mesh = drawable.mesh?.let { mesh -> drawable.meshShifted(mesh, right, down) }) },
				sources =
					model.sources.map { source ->
						source.copy(
							offsetX = source.offsetX + deltaX,
							offsetZ = source.offsetZ + deltaZ,
							layers = source.layers.map { layer -> layer.copy(left = layer.left + deltaX, top = layer.top - deltaZ) },
						)
					},
			),
		deformerIds = deformerIds,
		targets = targets,
		active = active,
		places = places,
		deformerOrder = deformerOrder,
	)
}

/**
 * Translates all forms of a root deformer.
 *
 * @param Float right Horizontal shift right.
 * @param Float down  Vertical shift down.
 * @return Deformer Translated deformer.
 */
private fun Deformer.shifted(right: Float, down: Float): Deformer =
	when (this) {
		is Deformer.Warp -> withEveryLatticeMapped { points -> points.shifted(right, down) }
		is Deformer.Rotation -> withPivotsShifted(right, down)
	}

/**
 * Translates this drawable's mesh in canvas space, and in local space with its default form when unparented.
 *
 * @param DrawableMesh mesh  Source mesh.
 * @param Float        right Horizontal shift right.
 * @param Float        down  Vertical shift down.
 * @return DrawableMesh Translated mesh.
 */
private fun Drawable.meshShifted(mesh: DrawableMesh, right: Float, down: Float): DrawableMesh {
	val positions = mesh.positions.shifted(right, down)
	val localPositions =
		when {
			parentDeformerId != null -> mesh.localPositions
			mesh.localPositions === mesh.positions -> positions
			else -> mesh.localPositions.shifted(right, down)
		}

	val defaultPositions = if (parentDeformerId != null) mesh.defaultPositions else mesh.defaultMovedWith(localPositions) { default -> default.shifted(right, down) }

	return mesh.withPositions(positions, localPositions, defaultPositions)
}

/**
 * Translates interleaved (x, y) positions.
 *
 * @param Float right Horizontal shift right.
 * @param Float down  Vertical shift down.
 * @return FloatArray Translated positions.
 */
private fun FloatArray.shifted(right: Float, down: Float): FloatArray = FloatArray(size) { component -> this[component] + if (component % 2 == 0) right else down }