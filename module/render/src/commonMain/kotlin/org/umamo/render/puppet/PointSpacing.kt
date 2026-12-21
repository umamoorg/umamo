package org.umamo.render.puppet

import kotlin.math.hypot
import kotlin.math.min

/**
 * How far apart a mesh's dotted points sit: the median, over the points, of the gap to the nearest point an edge
 * joins it to, in the positions' units.  An overlay's dots shrink to fit it at low zoom.  A point's nearest neighbor
 * is the one its dot would touch first, and the median keeps a mesh's few long edges, or a pair of points pulled onto
 * each other, from standing for the rest of it.
 *
 * @param FloatArray positions     The points, interleaved; any after the first [pointCount] are not read.
 * @param IntArray   edgeEndpoints The edges as index pairs into [positions].  An edge that reaches a point past the
 *   first [pointCount] is not read.
 * @param Int        pointCount    How many points, from the first, are dotted.
 * @return Float The spacing; infinite when no edge joins two of the points.
 */
fun pointSpacing(positions: FloatArray, edgeEndpoints: IntArray, pointCount: Int): Float {
	val nearestGaps = FloatArray(pointCount) { Float.POSITIVE_INFINITY }

	for (edgeStart in edgeEndpoints.indices step 2) {
		val first = edgeEndpoints[edgeStart]
		val second = edgeEndpoints[edgeStart + 1]

		if (first >= pointCount || second >= pointCount) {
			continue
		}

		val gap = hypot(positions[second * 2] - positions[first * 2], positions[second * 2 + 1] - positions[first * 2 + 1])
		nearestGaps[first] = min(nearestGaps[first], gap)
		nearestGaps[second] = min(nearestGaps[second], gap)
	}

	// A point no edge reaches has no neighbor to stay clear of, and sorts past the ones that have.
	nearestGaps.sort()
	val joinedCount = nearestGaps.count { gap -> gap != Float.POSITIVE_INFINITY }

	return if (joinedCount == 0) Float.POSITIVE_INFINITY else nearestGaps[(joinedCount - 1) / 2]
}