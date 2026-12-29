package org.umamo.edit.clipboard

import org.umamo.runtime.keyform.withLatticeShifted
import org.umamo.runtime.keyform.withPivotsShifted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.latticeLayout
import kotlin.math.roundToInt

/*
 * Where objects from another document go on this one's canvas: as far from the world origin as they were in theirs, and
 * at the size they had.  A document with nothing in it takes their canvas instead, so there they are exactly where they
 * were.
 */

/**
 * This model with the canvas, the world origin, and the display of source layers that [copied] has, when there is nothing
 * in this one that they would move or resize: no drawable, no deformer, and no art.
 *
 * @param PuppetModel copied The copied objects' model.
 * @return PuppetModel The model, or this one when it has something in it or [copied] has no canvas.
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
 * This copy as far from the world origin of [document] as it was from the one it was copied under, to the nearest whole
 * pixel: an artwork file is only ever placed by whole ones, and the art has to stay under its meshes.
 *
 * @param PuppetModel document The model it is pasted into.
 * @return ObjectCopy The copy.
 */
internal fun ObjectCopy.placedOn(document: PuppetModel): ObjectCopy {
	val (right, up) = document.stepFromOrigin(model.worldOriginX, model.worldOriginZ)

	return movedBy(right, up)
}

/**
 * How far something from another document goes to be as far from this one's world origin as it was from its own, to the
 * nearest whole pixel.
 *
 * @param Float originX The other document's world origin.
 * @param Float originZ That origin's z.
 * @return Pair<Int, Int> How far right and how far up, in pixels.
 */
internal fun PuppetModel.stepFromOrigin(originX: Float, originZ: Float): Pair<Int, Int> = (worldOriginX - originX).roundToInt() to (worldOriginZ - originZ).roundToInt()

/**
 * This copy moved over the canvas, with its artwork files.  Only what is measured on the canvas changes, since a child
 * follows its parent: every canvas mesh, and the keyforms of what has no parent.
 *
 * @param Int deltaX How far right, in pixels.
 * @param Int deltaZ How far up.
 * @return ObjectCopy The moved copy, or this one when it does not move.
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
 * A deformer with no parent, moved with every form it has.
 *
 * @param Float right How far right.
 * @param Float down  How far down.
 * @return Deformer The moved deformer.
 */
private fun Deformer.shifted(right: Float, down: Float): Deformer =
	when (this) {
		is Deformer.Warp -> withLatticeShifted(FloatArray(latticeLayout.pointCount * 2) { component -> if (component % 2 == 0) right else down })
		is Deformer.Rotation -> withPivotsShifted(right, down)
	}

/**
 * This drawable's mesh with the canvas one moved, and the one its keyforms are measured from as well when that is on the
 * canvas too.
 *
 * @param DrawableMesh mesh  The mesh.
 * @param Float        right How far right.
 * @param Float        down  How far down.
 * @return DrawableMesh The moved mesh.
 */
private fun Drawable.meshShifted(mesh: DrawableMesh, right: Float, down: Float): DrawableMesh {
	val positions = mesh.positions.shifted(right, down)
	val localPositions =
		when {
			parentDeformerId != null -> mesh.localPositions
			mesh.localPositions === mesh.positions -> positions
			else -> mesh.localPositions.shifted(right, down)
		}

	return mesh.withPositions(positions, localPositions)
}

/**
 * These interleaved positions, moved.
 *
 * @param Float right How far right.
 * @param Float down  How far down.
 * @return FloatArray The moved positions.
 */
private fun FloatArray.shifted(right: Float, down: Float): FloatArray = FloatArray(size) { component -> this[component] + if (component % 2 == 0) right else down }