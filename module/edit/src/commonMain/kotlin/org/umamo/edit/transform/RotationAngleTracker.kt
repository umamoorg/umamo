package org.umamo.edit.transform

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Accumulates a modal rotate gesture's angle from wrapped per-move increments in (-pi, pi] so
 * rotation crosses the atan2 branch cut smoothly and supports multiple turns.  One instance per
 * gesture capture.
 */
class RotationAngleTracker {
	private var previousPointerAngle: Float? = null

	/** The accumulated gesture angle in radians (screen-space sign; the caller negates into world space). */
	var totalAngle: Float = 0f
		private set

	/**
	 * Advances the accumulator to the pointer's current angle about the pivot and returns the total.
	 *
	 * @param Float pointerAngle The pointer's atan2 angle about the rotation pivot, in screen space, radians.
	 * @return Float The accumulated gesture angle, radians.
	 */
	fun advance(pointerAngle: Float): Float {
		val previous = previousPointerAngle

		if (previous != null) {
			totalAngle += wrapAngle(pointerAngle - previous)
		}

		previousPointerAngle = pointerAngle

		return totalAngle
	}
}

/**
 * Wraps an angle difference into (-pi, pi] - the shortest signed arc between two angles.
 *
 * @param Float delta The raw angle difference, radians.
 * @return Float The wrapped difference.
 */
fun wrapAngle(delta: Float): Float = atan2(sin(delta), cos(delta))