package org.umamo.format.art

import org.umamo.geometry.polyline.douglasPeuckerKeypoints

/**
 * Simplifies a closed lattice ring with Douglas-Peucker, anchored at index 0 for determinism.
 *
 * Returns the input array unchanged if fewer than 3 vertices would remain.  Note that
 * Douglas-Peucker is not topology-preserving and can produce self-intersections on adversarial
 * shapes; pass a smaller epsilon or 0 if simplicity is required.
 *
 * @param IntArray points  Flattened x0, y0, x1, y1, ... closed ring; last point connects to the first.
 * @param Float    epsilon Maximum allowed deviation from the input ring, in pixels; non-negative.
 * @return IntArray The simplified ring, or the input array itself when nothing can be dropped.
 */
internal fun simplifyClosedRing(points: IntArray, epsilon: Float): IntArray {
	val pointCount = points.size / 2

	// A triangle is already minimal: dropping any vertex would degenerate the ring.
	if (pointCount < 4) {
		return points
	}

	val kept = douglasPeuckerKeypoints(points, epsilon.toDouble(), closed = true, ringAnchor = 0)

	if (kept.size < 3 || kept.size == pointCount) {
		return points
	}

	val simplified = IntArray(kept.size * 2)

	for ((position, pointIndex) in kept.withIndex()) {
		simplified[position * 2] = points[pointIndex * 2]
		simplified[position * 2 + 1] = points[pointIndex * 2 + 1]
	}

	return simplified
}