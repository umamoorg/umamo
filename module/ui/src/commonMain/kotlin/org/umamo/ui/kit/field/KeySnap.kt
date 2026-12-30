package org.umamo.ui.kit.field

import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Screen-space snap radius shared by held-Ctrl scrubs across the slider, dial, pad, and keyform sheet.
 */
val KEY_SNAP_RADIUS = 6.dp

/**
 * Returns the nearest target in [bounds] within [tolerance] of [value], or [value] unchanged.
 *
 * @param Float                    value     The unsnapped value.
 * @param List                     targets   The candidate snap values, in the same units as [value].
 * @param Float                    tolerance Maximum snap distance in those units.
 * @param ClosedFloatingPointRange bounds    Allowed range for snap targets.
 * @return Float The nearest target within reach (first in list order on a tie), or [value].
 */
fun snapToNearestWithin(value: Float, targets: List<Float>, tolerance: Float, bounds: ClosedFloatingPointRange<Float>): Float {
	var nearest = value
	var nearestDistance = Float.POSITIVE_INFINITY

	for (target in targets) {
		val distance = abs(target - value)

		// Strictly nearer, so the first of two equally near targets keeps the snap.
		if (target in bounds && distance <= tolerance && distance < nearestDistance) {
			nearest = target
			nearestDistance = distance
		}
	}

	return nearest
}

/**
 * Periodic variant of [snapToNearestWithin], measuring shortest distance around [range] so keys wrap across the seam.
 *
 * @param Float                    value     The unsnapped value, which may lie laps outside [range].
 * @param List                     targets   The candidate snap values, in the same units as [value].
 * @param Float                    tolerance Maximum wrap-around snap distance in those units.
 * @param ClosedFloatingPointRange range     The periodic range; falls back to linear snap when empty.
 * @return Float The nearest target within reach (first in list order on a tie), or [value].
 */
fun snapToNearestWithinPeriodic(value: Float, targets: List<Float>, tolerance: Float, range: ClosedFloatingPointRange<Float>): Float {
	val span = range.endInclusive - range.start

	if (!(span > 0f)) {
		return snapToNearestWithin(value, targets, tolerance, range)
	}

	var nearest = value
	var nearestDistance = Float.POSITIVE_INFINITY

	for (target in targets) {
		val apart = abs(target - value).mod(span)
		val distance = minOf(apart, span - apart)

		// Strictly nearer, so the first of two equally near targets keeps the snap.
		if (target in range && distance <= tolerance && distance < nearestDistance) {
			nearest = target
			nearestDistance = distance
		}
	}

	return nearest
}