package org.umamo.geometry.weight

import kotlin.math.hypot

/**
 * A capsule around a segment that gives full weight inside it and fades to none past it.  The radius runs evenly from
 * the start's to the end's, and past an end it is that end's.  The fade is Blender's envelope falloff.
 *
 * @property WeightSegment segment     The segment.
 * @property Double        startRadius The radius at the segment's start.
 * @property Double        endRadius   The radius at its end.
 * @property Double        falloff     How far past the radius the weight reaches 0; at 0 it stops at the radius.
 */
public class WeightEnvelope(
	public val segment: WeightSegment,
	public val startRadius: Double,
	public val endRadius: Double,
	public val falloff: Double,
) {
	/**
	 * The weight at a position.
	 *
	 * @param Double x The position's x.
	 * @param Double y The position's y.
	 * @return Double The weight, 0 to 1.
	 */
	public fun weightAt(x: Double, y: Double): Double {
		val share = segment.nearestShare(x, y)
		val radius = startRadius + share * (endRadius - startRadius)
		val beyond = hypot(x - segment.xAt(share), y - segment.yAt(share)) - radius

		return when {
			beyond <= 0.0 -> 1.0
			beyond < falloff -> 1.0 - (beyond / falloff) * (beyond / falloff)
			else -> 0.0
		}
	}
}