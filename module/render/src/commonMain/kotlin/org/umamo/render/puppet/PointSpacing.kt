package org.umamo.render.puppet

import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.depthAt
import kotlin.math.hypot
import kotlin.math.min

/**
 * Median nearest-edge distance over the first [pointCount] dotted points, used to shrink overlay dots at low zoom.
 *
 * [depth] is included in each distance so a lattice folded or rotated in depth keeps its spacing even when points
 * overlap in projection, leaving only zoom to shrink its dots.
 *
 * @param FloatArray   positions     The points, interleaved; any after the first [pointCount] are ignored.
 * @param IntArray     edgeEndpoints The edges as index pairs into [positions].  Edges referencing indices past
 *                                   [pointCount] are ignored.
 * @param Int          pointCount    Number of leading points that are dotted.
 * @param LatticeDepth depth         Per-point depth in the units of [positions]; flat for a mesh.
 * @return Float The spacing; infinite when no edge joins two of the points.
 */
fun pointSpacing(positions: FloatArray, edgeEndpoints: IntArray, pointCount: Int, depth: LatticeDepth = LatticeDepth.Flat): Float =
	medianNearestGap(edgeEndpoints, pointCount) { first, second -> pointGap(positions, depth, first, second) }

/**
 * Returns the Euclidean distance between two points, including depth.
 *
 * @param FloatArray   positions The interleaved point positions.
 * @param LatticeDepth depth     Per-point depth in the units of [positions].
 * @param Int          first     The first point index.
 * @param Int          second    The second point index.
 * @return Float The distance.
 */
internal fun pointGap(positions: FloatArray, depth: LatticeDepth, first: Int, second: Int): Float {
	val drawnGap = hypot(positions[second * 2] - positions[first * 2], positions[second * 2 + 1] - positions[first * 2 + 1])

	return hypot(drawnGap, depth.depthAt(second) - depth.depthAt(first))
}

/**
 * Returns the median nearest-neighbor edge distance across the first [pointCount] points.
 *
 * @param IntArray edgeEndpoints The edges as index pairs.  Edges referencing indices past [pointCount] are ignored.
 * @param Int      pointCount    Number of leading points to measure.
 * @param Function gapOf         Computes the edge length between the two given point indices, in edge order.
 * @return Float The median distance; infinite when no edge joins two of the points.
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