package org.umamo.render.pick

import kotlin.math.max
import kotlin.math.min

/*
 * Hit tests for circle brushes over interleaved (x, y) positions in the circles' coordinate space.  Because the camera
 * only pans, scales, and mirrors, a screen-space circle maps directly to a world-space circle without projection.
 *
 * Results are plain ordinals, as in ScreenSpacePick.kt.
 */

/** Number of float values per circle: x, y, and radius. */
private const val VALUES_PER_CIRCLE = 3

/** Number of float values per bounding box: min x, min y, max x, and max y. */
private const val VALUES_PER_BOX = 4

/** Number of consecutive circles grouped under one bounding box for coarse rejection. */
private const val CIRCLES_PER_BOX = 8

/**
 * Union of one or more circles for hit testing.  Circle order does not affect coverage, only bounding-box culling
 * efficiency: adjacent entries should be spatially close, as along a brush stroke.
 *
 * @param FloatArray circles Packed circle triples `(x, y, radius)`.
 */
class CircleRegion(private val circles: FloatArray) {
	private val circleCount = circles.size / VALUES_PER_CIRCLE
	private val boxes = FloatArray((circleCount + CIRCLES_PER_BOX - 1) / CIRCLES_PER_BOX * VALUES_PER_BOX)
	private var minX = Float.POSITIVE_INFINITY
	private var minY = Float.POSITIVE_INFINITY
	private var maxX = Float.NEGATIVE_INFINITY
	private var maxY = Float.NEGATIVE_INFINITY

	init {
		require(circles.size % VALUES_PER_CIRCLE == 0) { "${circles.size} values do not make whole circles" }

		for (boxStart in boxes.indices step VALUES_PER_BOX) {
			boxes[boxStart] = Float.POSITIVE_INFINITY
			boxes[boxStart + 1] = Float.POSITIVE_INFINITY
			boxes[boxStart + 2] = Float.NEGATIVE_INFINITY
			boxes[boxStart + 3] = Float.NEGATIVE_INFINITY
		}

		for (circleIndex in 0 until circleCount) {
			val x = circles[circleIndex * VALUES_PER_CIRCLE]
			val y = circles[circleIndex * VALUES_PER_CIRCLE + 1]
			val radius = circles[circleIndex * VALUES_PER_CIRCLE + 2]
			val boxStart = circleIndex / CIRCLES_PER_BOX * VALUES_PER_BOX
			boxes[boxStart] = min(boxes[boxStart], x - radius)
			boxes[boxStart + 1] = min(boxes[boxStart + 1], y - radius)
			boxes[boxStart + 2] = max(boxes[boxStart + 2], x + radius)
			boxes[boxStart + 3] = max(boxes[boxStart + 3], y + radius)
			minX = min(minX, x - radius)
			minY = min(minY, y - radius)
			maxX = max(maxX, x + radius)
			maxY = max(maxY, y + radius)
		}
	}

	/**
	 * Returns whether the point lies inside or on the boundary of any circle.
	 *
	 * @param Float x The point x coordinate.
	 * @param Float y The point y coordinate.
	 * @return Boolean True if any circle covers the point.
	 */
	fun contains(x: Float, y: Float): Boolean =
		anyCircle(x, y, x, y) { centerX, centerY, radius ->
			val offsetX = x - centerX
			val offsetY = y - centerY
			offsetX * offsetX + offsetY * offsetY <= radius * radius
		}

	/**
	 * Returns whether any part of a line segment lies inside or on the boundary of any circle.
	 *
	 * @param Float startX The segment start x coordinate.
	 * @param Float startY The segment start y coordinate.
	 * @param Float endX   The segment end x coordinate.
	 * @param Float endY   The segment end y coordinate.
	 * @return Boolean True if any circle intersects the segment.
	 */
	fun touches(startX: Float, startY: Float, endX: Float, endY: Float): Boolean =
		anyCircle(min(startX, endX), min(startY, endY), max(startX, endX), max(startY, endY)) { centerX, centerY, radius ->
			distanceToSegment(centerX, centerY, startX, startY, endX, endY) <= radius
		}

	/**
	 * Returns whether [isHit] succeeds for any circle whose bounding box overlaps the given rectangle.
	 *
	 * @param Float    lowX  The minimum x bound.
	 * @param Float    lowY  The minimum y bound.
	 * @param Float    highX The maximum x bound.
	 * @param Float    highY The maximum y bound.
	 * @param Function isHit Exact hit predicate receiving a circle's `(x, y, radius)`.
	 * @return Boolean True if any candidate circle matches [isHit].
	 */
	private inline fun anyCircle(lowX: Float, lowY: Float, highX: Float, highY: Float, isHit: (Float, Float, Float) -> Boolean): Boolean {
		if (!(highX >= minX && lowX <= maxX && highY >= minY && lowY <= maxY)) {
			return false
		}

		for (boxIndex in 0 until boxes.size / VALUES_PER_BOX) {
			val boxStart = boxIndex * VALUES_PER_BOX

			if (highX >= boxes[boxStart] && highY >= boxes[boxStart + 1] && lowX <= boxes[boxStart + 2] && lowY <= boxes[boxStart + 3]) {
				for (circleIndex in boxIndex * CIRCLES_PER_BOX until min((boxIndex + 1) * CIRCLES_PER_BOX, circleCount)) {
					val circleStart = circleIndex * VALUES_PER_CIRCLE

					if (isHit(circles[circleStart], circles[circleStart + 1], circles[circleStart + 2])) {
						return true
					}
				}
			}
		}

		return false
	}
}

/**
 * Returns the indices of vertices covered by [region].
 *
 * @param FloatArray   positions The interleaved (x, y) positions.
 * @param CircleRegion region    The circle region to test against.
 * @return Set<Int> The covered vertex indices.
 */
fun verticesInCircles(positions: FloatArray, region: CircleRegion): Set<Int> {
	val result = HashSet<Int>()

	for (vertexIndex in 0 until positions.size / 2) {
		if (region.contains(positions[vertexIndex * 2], positions[vertexIndex * 2 + 1])) {
			result.add(vertexIndex)
		}
	}

	return result
}

/**
 * Returns the ordinals of edges that [region] intersects anywhere along their length.
 *
 * @param FloatArray   positions     The interleaved (x, y) positions.
 * @param IntArray     edgeEndpoints The edges as interleaved endpoint vertex indices (two per edge).
 * @param CircleRegion region        The circle region to test against.
 * @return Set<Int> The intersected edge ordinals.
 */
fun edgesInCircles(positions: FloatArray, edgeEndpoints: IntArray, region: CircleRegion): Set<Int> {
	val vertexCount = positions.size / 2
	val result = HashSet<Int>()

	for (edgeOrdinal in 0 until edgeEndpoints.size / 2) {
		val endpointA = edgeEndpoints[edgeOrdinal * 2]
		val endpointB = edgeEndpoints[edgeOrdinal * 2 + 1]

		if (endpointA >= vertexCount || endpointB >= vertexCount) {
			continue
		}

		if (region.touches(positions[endpointA * 2], positions[endpointA * 2 + 1], positions[endpointB * 2], positions[endpointB * 2 + 1])) {
			result.add(edgeOrdinal)
		}
	}

	return result
}

/**
 * Returns the ordinals of faces whose corner centroid is covered by [region].
 *
 * @param FloatArray   positions      The interleaved (x, y) positions.
 * @param IntArray     faceCorners    Interleaved vertex indices per face, [cornersPerFace] per face in ring order.
 * @param Int          cornersPerFace The number of corners per face.
 * @param CircleRegion region         The circle region to test against.
 * @return Set<Int> The covered face ordinals.
 */
fun facesInCircles(positions: FloatArray, faceCorners: IntArray, cornersPerFace: Int, region: CircleRegion): Set<Int> {
	val vertexCount = positions.size / 2
	val result = HashSet<Int>()

	for (faceOrdinal in 0 until faceCorners.size / cornersPerFace) {
		var sumX = 0f
		var sumY = 0f
		var isWhole = true

		for (cornerSlot in faceOrdinal * cornersPerFace until (faceOrdinal + 1) * cornersPerFace) {
			val corner = faceCorners[cornerSlot]

			if (corner >= vertexCount) {
				isWhole = false

				break
			}

			sumX += positions[corner * 2]
			sumY += positions[corner * 2 + 1]
		}

		if (isWhole && region.contains(sumX / cornersPerFace, sumY / cornersPerFace)) {
			result.add(faceOrdinal)
		}
	}

	return result
}