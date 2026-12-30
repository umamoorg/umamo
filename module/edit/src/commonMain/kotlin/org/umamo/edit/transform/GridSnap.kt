package org.umamo.edit.transform

import org.umamo.runtime.model.PuppetModel
import kotlin.math.round

/*
 * Grid snapping arithmetic anchored on the world origin, matching the backdrop grid lines.
 */

/**
 * Rounds a world coordinate to the nearest grid line anchored at [origin].
 *
 * @param Float value  The world coordinate to snap.
 * @param Float origin The world origin the grid lattice is anchored on.
 * @param Float step   The grid snap increment (the grid's scale over its subdivisions).
 * @return Float The snapped world coordinate.
 */
fun snapToGrid(value: Float, origin: Float, step: Float): Float = round((value - origin) / step) * step + origin

/**
 * Rounds a world point to the nearest intersection of the model's world grid.
 *
 * @param Float worldX The world x to snap.
 * @param Float worldZ The world z (up) to snap.
 * @param Float step   The grid snap increment (the grid's scale over its subdivisions).
 * @return Pair<Float, Float> The snapped world (x, z).
 */
fun PuppetModel.snapToWorldGrid(worldX: Float, worldZ: Float, step: Float): Pair<Float, Float> =
	snapToGrid(worldX, worldOriginX, step) to snapToGrid(worldZ, worldOriginZ, step)