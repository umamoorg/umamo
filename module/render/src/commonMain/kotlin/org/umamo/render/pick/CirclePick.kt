package org.umamo.render.pick

import kotlin.math.max
import kotlin.math.min

/*
 * What a brush painting with circles touches, over interleaved (x, y) positions in the circles' own space.  A camera
 * only pans, scales, and mirrors, so a circle on screen is one in the world too and nothing has to be projected.
 *
 * Results are plain ordinals, as in ScreenSpacePick.kt.
 */

/** The values that describe one circle: x, y, and radius. */
private const val VALUES_PER_CIRCLE = 3

/** The values that describe one box: low x, low y, high x, and high y. */
private const val VALUES_PER_BOX = 4

/** How many circles in a row share a box, so that something far from all of them is ruled out in one test. */
private const val CIRCLES_PER_BOX = 8

/**
 * The area several circles cover together.  Their order makes no difference to what is covered, only to how quickly it is
 * found: circles next to each other in the list should lie next to each other, as they do along a brush stroke.
 *
 * @param FloatArray circles The circles, as x, y, and radius each.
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
	 * Whether a point lies in a circle, its edge included.
	 *
	 * @param Float x The point's x.
	 * @param Float y The point's y.
	 * @return Boolean True when one of the circles holds it.
	 */
	fun contains(x: Float, y: Float): Boolean =
		anyCircle(x, y, x, y) { centerX, centerY, radius ->
			val offsetX = x - centerX
			val offsetY = y - centerY
			offsetX * offsetX + offsetY * offsetY <= radius * radius
		}

	/**
	 * Whether any part of a segment lies in a circle, its edge included.
	 *
	 * @param Float startX The segment's start x.
	 * @param Float startY The segment's start y.
	 * @param Float endX   The segment's end x.
	 * @param Float endY   The segment's end y.
	 * @return Boolean True when one of the circles touches it.
	 */
	fun touches(startX: Float, startY: Float, endX: Float, endY: Float): Boolean =
		anyCircle(min(startX, endX), min(startY, endY), max(startX, endX), max(startY, endY)) { centerX, centerY, radius ->
			distanceToSegment(centerX, centerY, startX, startY, endX, endY) <= radius
		}

	/**
	 * Whether [isHit] holds for a circle that could reach the given box.
	 *
	 * @param Float    lowX  The box's low x.
	 * @param Float    lowY  The box's low y.
	 * @param Float    highX The box's high x.
	 * @param Float    highY The box's high y.
	 * @param Function isHit The exact test of one circle (x, y, radius).
	 * @return Boolean True when it holds for one.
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
 * Returns the vertices [region] covers.
 *
 * @param FloatArray   positions The interleaved (x, y) positions.
 * @param CircleRegion region    The painted circles.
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
 * Returns the ordinals of the edges [region] touches anywhere along their length.
 *
 * @param FloatArray   positions     The interleaved (x, y) positions.
 * @param IntArray     edgeEndpoints The edges as interleaved endpoint vertex indices (two per edge).
 * @param CircleRegion region        The painted circles.
 * @return Set<Int> The touched edges' ordinals.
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
 * Returns the ordinals of the faces whose center, the mean of their corners, [region] covers.
 *
 * @param FloatArray   positions      The interleaved (x, y) positions.
 * @param IntArray     faceCorners [cornersPerFace] vertex indices per face, around the face.
 * @param Int          cornersPerFace The corners per face.
 * @param CircleRegion region         The painted circles.
 * @return Set<Int> The covered faces' ordinals.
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