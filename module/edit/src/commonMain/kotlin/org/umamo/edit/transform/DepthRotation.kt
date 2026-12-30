package org.umamo.edit.transform

import org.umamo.edit.DepthSurface
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sign
import kotlin.math.sqrt

/*
 * Depth rotation math: rotates points about world X or Z in 3D around a pivot at depth Y (positive
 * into the screen) and projects back to world (x, z), returning updated depths alongside positions.
 */

/** How far one wheel step pushes a depth rotation's pivot along world Y, in world px, whatever the zoom. */
const val PIVOT_DEPTH_STEP = 5f

/**
 * Points with how deep each sits: what a tool that works in 3D reads and hands back.
 *
 * @property FloatArray positions Interleaved world x, z (up).
 * @property FloatArray depths    One depth per point along world Y, in world px from the art plane, positive into the
 *                                screen.
 */
class PointsInDepth(
	val positions: FloatArray,
	val depths: FloatArray,
)

/**
 * The axis a modal Rotate turns about.  Y is the view axis - the ordinary in-plane rotation every R starts with -
 * and X and Z are the world axes in the art's plane, which rotate the art in depth (see [MeshTransforms.rotateVerticesInDepth]).
 * The operation strip's Axis row keys an axis by its [choiceKey].
 */
enum class RotationAxis {
	Y,
	X,
	Z,
}

/** The stable key of a rotation axis: its name in lower case (y, x, z), the one spelling the Axis row stores. */
val RotationAxis.choiceKey: String
	get() = name.lowercase()

/** The stable key of a depth surface: its name in lower camel case (unchanged, flat, cylinder, sphere), the one spelling the Surface row stores. */
val DepthSurface.choiceKey: String
	get() = name.replaceFirstChar { first -> first.lowercaseChar() }

/**
 * Returns a point's depth offset from the pivot along world Y (positive into the screen) under [surface].
 *
 * @param Float        offsetX    The point's offset from the pivot along world X.
 * @param Float        offsetZ    The point's offset from the pivot along world Z (the positions' second component).
 * @param Float        pointDepth The point's own depth along world Y, which only Unchanged reads.
 * @param Float        pivotDepth The pivot's depth along world Y, positive into the screen.
 * @param DepthSurface surface    How deep the points sit.
 * @param RotationAxis axis       The axis the rotation goes about, which the Cylinder surface runs along.
 * @return Float The point's depth minus the pivot's.
 */
fun depthOffsetOf(
	offsetX: Float,
	offsetZ: Float,
	pointDepth: Float,
	pivotDepth: Float,
	surface: DepthSurface,
	axis: RotationAxis,
): Float =
	when (surface) {
		DepthSurface.Unchanged -> {
			pointDepth - pivotDepth
		}

		DepthSurface.Flat -> {
			-pivotDepth
		}

		// The cylinder's cross-section reads only the offset across its axis: about Z the horizontal one, so every row
		// sits at the same depths; about X the vertical one.
		DepthSurface.Cylinder -> {
			val across =
				when (axis) {
					RotationAxis.Z -> offsetX
					RotationAxis.X -> offsetZ
					RotationAxis.Y -> 0f
				}

			onDepthRim(pivotDepth, across * across)
		}

		DepthSurface.Sphere -> {
			onDepthRim(pivotDepth, offsetX * offsetX + offsetZ * offsetZ)
		}
	}

/**
 * The depth offset of a point on a round surface of radius |[pivotDepth]| around the pivot, at [distanceSquared] from
 * its center line or point: on the viewer's side for a pushed pivot, and on the pivot's plane past the rim.
 *
 * @param Float pivotDepth      The pivot's depth along world Y, the surface's signed radius.
 * @param Float distanceSquared The point's squared distance from the surface's center line or point.
 * @return Float The point's depth minus the pivot's.
 */
private fun onDepthRim(pivotDepth: Float, distanceSquared: Float): Float {
	val rimSquared = pivotDepth * pivotDepth - distanceSquared

	return if (rimSquared > 0f) -pivotDepth.sign * sqrt(rimSquared) else 0f
}

/**
 * The pivot depth one wheel step moves [pivotDepth] to: the next multiple of [PIVOT_DEPTH_STEP] away from the viewer for
 * wheel up, toward the viewer for wheel down.  A depth typed off the step grid lands back on it, so stepping can always
 * return to 0.
 *
 * @param Float pivotDepth The pivot's depth along world Y, in world px.
 * @param Float steps      The direction; only its sign is read (negative is wheel up), and the caller gathers a scroll into
 *                         whole notches.
 * @return Float The stepped depth; [pivotDepth] unchanged for a zero scroll.
 */
fun pivotDepthSteppedFrom(pivotDepth: Float, steps: Float): Float {
	val gridIndex = pivotDepth / PIVOT_DEPTH_STEP

	return when {
		steps < 0f -> (floor(gridIndex) + 1f) * PIVOT_DEPTH_STEP
		steps > 0f -> (ceil(gridIndex) - 1f) * PIVOT_DEPTH_STEP
		else -> pivotDepth
	}
}