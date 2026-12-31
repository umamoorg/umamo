package org.umamo.render.puppet

import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.depthAt
import kotlin.math.hypot
import kotlin.math.min

/**
 * Median nearest-edge distance over the first [pointCount] dotted points, used to shrink overlay dots at low zoom.
 *
 * [depth] counts toward each distance, so a lattice folded or turned in depth keeps its spacing where its points
 * draw on top of each other, and only the zoom shrinks its dots.
 *
 * @param FloatArray   positions     The points, interleaved; any after the first [pointCount] are not read.
 * @param IntArray     edgeEndpoints The edges as index pairs into [positions].  An edge that reaches a point past the
 *                                   first [pointCount] is not read.
 * @param Int          pointCount    How many points, from the first, are dotted.
 * @param LatticeDepth depth         How deep each point sits, in the units of [positions]; flat for a mesh.
 * @return Float The spacing; infinite when no edge joins two of the points.
 */
fun pointSpacing(positions: FloatArray, edgeEndpoints: IntArray, pointCount: Int, depth: LatticeDepth = LatticeDepth.Flat): Float =
	medianNearestGap(edgeEndpoints, pointCount) { first, second -> pointGap(positions, depth, first, second) }

/**
 * The distance between two points, their depth included.
 *
 * @param FloatArray   positions The points, interleaved.
 * @param LatticeDepth depth     How deep each point sits, in the units of [positions].
 * @param Int          first     The first point's index.
 * @param Int          second    The second point's index.
 * @return Float The distance.
 */
internal fun pointGap(positions: FloatArray, depth: LatticeDepth, first: Int, second: Int): Float {
	val drawnGap = hypot(positions[second * 2] - positions[first * 2], positions[second * 2 + 1] - positions[first * 2 + 1])

	return hypot(drawnGap, depth.depthAt(second) - depth.depthAt(first))
}

/**
 * The median, over the first [pointCount] points, of the gap to the nearest point an edge joins each to.
 *
 * @param IntArray edgeEndpoints The edges as index pairs.  An edge that reaches a point past the first [pointCount] is
 *                               not read.
 * @param Int      pointCount    How many points, from the first, are measured.
 * @param Function gapOf         The gap along the edge between the two point indices it is given, in the edge's order.
 * @return Float The median gap; infinite when no edge joins two of the points.
 */
internal inline fun medianNearestGap(edgeEndpoints: IntArray, pointCount: Int, gapOf: (Int, Int) -> Float): Float {
	val nearestGaps = FloatArray(pointCount) { Float.POSITIVE_INFINITY }

	for (edgeStart in edgeEndpoints.indices step 2) {
		val first = edgeEndpoints[edgeStart]
		val second = edgeEndpoints[edgeStart + 1]

		if (first >= pointCount || second >= pointCount) {
			continue
		}

		val gap = gapOf(first, second)
		nearestGaps[first] = min(nearestGaps[first], gap)
		nearestGaps[second] = min(nearestGaps[second], gap)
	}

	// A point no edge reaches has no neighbor to stay clear of, and sorts past the ones that have.
	nearestGaps.sort()
	val joinedCount = nearestGaps.count { gap -> gap != Float.POSITIVE_INFINITY }

	return if (joinedCount == 0) Float.POSITIVE_INFINITY else nearestGaps[(joinedCount - 1) / 2]
}