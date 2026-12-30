package org.umamo.ui.tracks

import kotlin.math.abs

/**
 * Maps a fraction across the lane to a pixel x, inset by [markRadius] at both ends so boundary marks stay unclipped.
 *
 * @param Float fraction   The 0..1 position across the domain.
 * @param Float laneWidth  The lane's pixel width.
 * @param Float markRadius The half-extent of a mark, in pixels.
 * @return Float The pixel x to draw at.
 */
internal fun laneX(fraction: Float, laneWidth: Float, markRadius: Float): Float {
	val usable = laneWidth - markRadius * 2f

	return if (usable <= 0f) laneWidth * 0.5f else markRadius + fraction * usable
}

/**
 * The inverse of [laneX]: the domain value under a pixel x.
 *
 * @param Float     x          The pixel x within the lane.
 * @param TrackAxis axis       The domain.
 * @param Int       laneWidth  The lane's pixel width.
 * @param Float     markRadius The half-extent of a mark, in pixels.
 * @return Float The domain value there.
 */
internal fun domainAt(x: Float, axis: TrackAxis, laneWidth: Int, markRadius: Float): Float {
	val usable = laneWidth - markRadius * 2f

	return if (usable <= 0f) axis.valueAt(0.5f) else axis.valueAt((x - markRadius) / usable)
}

/**
 * Returns the pixel x of a mark at [domainValue] within a lane [laneWidth] wide, sharing [laneX] with marquee hit-testing.
 *
 * @param TrackAxis axis         The visible domain (a zoomed sheet passes its window's axis).
 * @param Float     domainValue  The mark's position.
 * @param Float     laneWidth    The lane's pixel width.
 * @param Float     markRadiusPx The sheet's mark radius, which is also its end inset.
 * @return Float The pixel offset within the lane.
 */
fun laneMarkOffsetX(axis: TrackAxis, domainValue: Float, laneWidth: Float, markRadiusPx: Float): Float =
	laneX(axis.fractionOf(domainValue), laneWidth, markRadiusPx)

/**
 * Returns the pick radius for a mark in domain units (1.5 mark radii).
 *
 * @param TrackAxis axis       The domain.
 * @param Int       laneWidth  The lane's pixel width.
 * @param Float     markRadius The half-extent of a mark, in pixels.
 * @return Float The tolerance, in domain units.
 */
internal fun pickTolerance(axis: TrackAxis, laneWidth: Int, markRadius: Float): Float = laneReach(axis, laneWidth, markRadius, markRadius * 1.5f)

/**
 * Converts [reach] pixels to domain units on a lane, or 0 when the usable width is non-positive.
 *
 * @param TrackAxis axis       The domain.
 * @param Int       laneWidth  The lane's pixel width.
 * @param Float     markRadius The half-extent of a mark, in pixels, which insets the track region at each end.
 * @param Float     reach      The tolerance, in pixels.
 * @return Float The tolerance, in domain units.
 */
internal fun laneReach(axis: TrackAxis, laneWidth: Int, markRadius: Float, reach: Float): Float {
	val usable = laneWidth - markRadius * 2f

	return if (usable <= 0f) 0f else abs(axis.span) * (reach / usable)
}