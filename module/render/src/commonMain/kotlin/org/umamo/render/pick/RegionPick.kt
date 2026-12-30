package org.umamo.render.pick

/*
 * Region enclosure for object-mode box and circle select.  Each object is tested by a single
 * world-space anchor (for a drawable, the mean of its posed vertices; for a deformer, its drawn
 * center), so a grazing region does not grab a large layer whose anchor lies outside it.
 *
 * Functions operate on the same interleaved (x, y) world space as
 * DeformedGeometry.worldPositions.
 */

/**
 * Returns the world-space centroid of each object's interleaved (x, y) points, skipping empty arrays.
 *
 * @param Map<Key, FloatArray> worldPositions Interleaved world points per object.
 * @return Map<Key, FloatArray> A two-element [x, y] centroid per object, in input order.
 */
fun <Key> centroidsOf(worldPositions: Map<Key, FloatArray>): Map<Key, FloatArray> {
	val centroids = LinkedHashMap<Key, FloatArray>(worldPositions.size)

	for ((key, positions) in worldPositions) {
		var sumX = 0f
		var sumY = 0f
		var vertexCount = 0
		var slotIndex = 0

		while (slotIndex + 1 < positions.size) {
			sumX += positions[slotIndex]
			sumY += positions[slotIndex + 1]
			vertexCount++
			slotIndex += 2
		}

		if (vertexCount > 0) {
			centroids[key] = floatArrayOf(sumX / vertexCount, sumY / vertexCount)
		}
	}

	return centroids
}

/**
 * Returns the objects whose anchor falls inside the inclusive world rectangle `[minX, maxX] × [minY, maxY]`.
 *
 * @param Map<Key, FloatArray> anchors The per-object [x, y] anchors.
 * @param Float                minX    The rectangle's low x edge.
 * @param Float                minY    The rectangle's low y edge.
 * @param Float                maxX    The rectangle's high x edge.
 * @param Float                maxY    The rectangle's high y edge.
 * @return Set<Key> The enclosed objects, in input order.
 */
fun <Key> anchorsInBox(
	anchors: Map<Key, FloatArray>,
	minX: Float,
	minY: Float,
	maxX: Float,
	maxY: Float,
): Set<Key> {
	val enclosed = LinkedHashSet<Key>()

	for ((key, anchor) in anchors) {
		if (anchor[0] in minX..maxX && anchor[1] in minY..maxY) {
			enclosed.add(key)
		}
	}

	return enclosed
}

/**
 * Returns the objects whose anchor lies within [radius] (inclusive) of ([centerX], [centerY]) in world space.
 *
 * @param Map<Key, FloatArray> anchors The per-object [x, y] anchors.
 * @param Float                centerX The brush center x in world space.
 * @param Float                centerY The brush center y in world space.
 * @param Float                radius  The brush radius in world units.
 * @return Set<Key> The enclosed objects, in input order.
 */
fun <Key> anchorsInCircle(
	anchors: Map<Key, FloatArray>,
	centerX: Float,
	centerY: Float,
	radius: Float,
): Set<Key> {
	val radiusSquared = radius * radius
	val enclosed = LinkedHashSet<Key>()

	for ((key, anchor) in anchors) {
		val offsetX = anchor[0] - centerX
		val offsetY = anchor[1] - centerY

		if (offsetX * offsetX + offsetY * offsetY <= radiusSquared) {
			enclosed.add(key)
		}
	}

	return enclosed
}