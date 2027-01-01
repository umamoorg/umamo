package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * Reference-shape neighbor weights used by Relax's Geometry method.  Only relative proportions matter, so rotation,
 * uniform scaling, and mirroring have no effect.
 */

/** Minimum height-to-longest-side ratio below which a triangle is treated as degenerate. */
private const val FLAT_TRIANGLE = 1e-4

/**
 * Weighted neighbor indices for one vertex.  Negative weights push away.
 */
internal class WeightedNeighbors {
	private var indices = IntArray(8)
	private var weights = DoubleArray(8)

	/** Number of stored neighbor entries. */
	var count = 0
		private set

	/**
	 * Adds [weight] to neighbor [pointIndex].
	 *
	 * @param Int    pointIndex The neighbor vertex index.
	 * @param Double weight     Weight to add.
	 */
	fun add(pointIndex: Int, weight: Double) {
		for (slot in 0 until count) {
			if (indices[slot] == pointIndex) {
				weights[slot] += weight

				return
			}
		}

		if (count == indices.size) {
			indices = indices.copyOf(count * 2)
			weights = weights.copyOf(count * 2)
		}

		indices[count] = pointIndex
		weights[count] = weight
		count++
	}

	/**
	 * Returns the neighbor index at [slot].
	 *
	 * @param Int slot Slot index, below [count].
	 * @return Int The neighbor vertex index.
	 */
	fun indexAt(slot: Int): Int = indices[slot]

	/**
	 * Returns the weight at [slot].
	 *
	 * @param Int slot Slot index, below [count].
	 * @return Double The weight.
	 */
	fun weightAt(slot: Int): Double = weights[slot]
}

/**
 * Per-vertex neighbor weights preserving relative proportions from [shape].
 *
 * Interior vertices use cotangent weights from incident triangles, which vanish at the reference positions.  Boundary
 * and loose-edge vertices use inverse-distance weights along the outline instead, because obtuse angles across a
 * boundary produce negative cotangent weights that repel adjacent vertices.
 *
 * @param ElementTopology topology  The topology.
 * @param RelaxNeighbors  neighbors Neighbor topology identifying boundary and loose-edge vertices.
 * @param FloatArray      shape     Interleaved (x, y) positions of the reference shape.
 */
internal class FollowedProportions(topology: ElementTopology, private val neighbors: RelaxNeighbors, private val shape: FloatArray) {
	private val heldBy = List(topology.vertexCount) { WeightedNeighbors() }

	init {
		val hasArea = BooleanArray(topology.vertexCount)
		val corners = topology.cornersPerFace
		// Triangulate quads/ngons around every corner so no single diagonal is favored.
		val trianglesPerFace = if (corners == 3) 1 else corners

		for (faceIndex in 0 until topology.faceCount) {
			for (cornerSlot in 0 until trianglesPerFace) {
				addTriangle(
					topology.faceCorners[faceIndex * corners + cornerSlot],
					topology.faceCorners[faceIndex * corners + (cornerSlot + 1) % corners],
					topology.faceCorners[faceIndex * corners + (cornerSlot + 2) % corners],
					hasArea,
				)
			}
		}

		for (pointIndex in heldBy.indices) {
			if ((neighbors.isOnOutline(pointIndex) && hasArea[pointIndex]) || neighbors.isOnStrand(pointIndex)) {
				addAlongEdges(pointIndex)
			}
		}
	}

	/**
	 * Returns the weighted neighbors constraining [pointIndex].
	 *
	 * @param Int pointIndex The vertex index.
	 * @return WeightedNeighbors Weighted neighbors, empty when [shape] provides no constraint.
	 */
	fun of(pointIndex: Int): WeightedNeighbors = heldBy[pointIndex]

	/**
	 * Adds cotangent weights from a triangle to its interior corners.
	 *
	 * @param Int          first   One corner.
	 * @param Int          second  The next.
	 * @param Int          third   The last.
	 * @param BooleanArray hasArea Marks corners belonging to at least one non-degenerate triangle.
	 */
	private fun addTriangle(first: Int, second: Int, third: Int, hasArea: BooleanArray) {
		if (first !in heldBy.indices || second !in heldBy.indices || third !in heldBy.indices) {
			return
		}

		val atFirst = dotAt(first, second, third)
		val atSecond = dotAt(second, third, first)
		val atThird = dotAt(third, first, second)
		val longestSquared = maxOf(atFirst + atSecond, atSecond + atThird, atThird + atFirst)
		val doubleArea = doubleAreaOf(first, second, third)

		// Negated comparison also rejects NaN areas.
		if (!(doubleArea > FLAT_TRIANGLE * longestSquared)) {
			return
		}

		// Weight each edge by the cotangent of the opposite angle.
		addSide(second, third, atFirst / doubleArea)
		addSide(third, first, atSecond / doubleArea)
		addSide(first, second, atThird / doubleArea)

		hasArea[first] = true
		hasArea[second] = true
		hasArea[third] = true
	}

	/**
	 * Adds an edge's weight to its endpoints, skipping boundary vertices.
	 *
	 * @param Int    from   One end.
	 * @param Int    to     The other end.
	 * @param Double weight The weight.
	 */
	private fun addSide(from: Int, to: Int, weight: Double) {
		if (!neighbors.isOnOutline(from)) {
			heldBy[from].add(to, weight)
		}

		if (!neighbors.isOnOutline(to)) {
			heldBy[to].add(from, weight)
		}
	}

	/**
	 * Weights a boundary or loose-edge vertex's neighbors by inverse edge length.  Coincident neighbors leave the vertex
	 * unconstrained.
	 *
	 * @param Int pointIndex The vertex index.
	 */
	private fun addAlongEdges(pointIndex: Int) {
		val along = neighbors.of(pointIndex, lockBorders = false)
		val lengths = along.map { neighbor -> sqrt(squaredLength(pointIndex, neighbor)) }

		if (lengths.any { length -> !(length > 0.0) || length.isInfinite() }) {
			return
		}

		for ((slot, neighbor) in along.withIndex()) {
			heldBy[pointIndex].add(neighbor, 1.0 / lengths[slot])
		}
	}

	/**
	 * Returns the dot product of the two sides that meet at a corner.
	 *
	 * @param Int corner The corner.
	 * @param Int from   The end of one side.
	 * @param Int to     The end of the other.
	 * @return Double The dot product.
	 */
	private fun dotAt(corner: Int, from: Int, to: Int): Double =
		(xOf(from) - xOf(corner)) * (xOf(to) - xOf(corner)) + (yOf(from) - yOf(corner)) * (yOf(to) - yOf(corner))

	/**
	 * Returns twice the area of a triangle.
	 *
	 * @param Int first  One corner.
	 * @param Int second The next.
	 * @param Int third  The last.
	 * @return Double The doubled area, never below zero.
	 */
	private fun doubleAreaOf(first: Int, second: Int, third: Int): Double =
		abs((xOf(second) - xOf(first)) * (yOf(third) - yOf(first)) - (yOf(second) - yOf(first)) * (xOf(third) - xOf(first)))

	/**
	 * Returns the squared distance between two points.
	 *
	 * @param Int from One point.
	 * @param Int to   The other.
	 * @return Double The squared distance.
	 */
	private fun squaredLength(from: Int, to: Int): Double = dotAt(from, to, to)

	/**
	 * Returns a point's x in the shape.
	 *
	 * @param Int pointIndex The point.
	 * @return Double The coordinate.
	 */
	private fun xOf(pointIndex: Int): Double = shape[pointIndex * 2].toDouble()

	/**
	 * Returns a point's y in the shape.
	 *
	 * @param Int pointIndex The point.
	 * @return Double The coordinate.
	 */
	private fun yOf(pointIndex: Int): Double = shape[pointIndex * 2 + 1].toDouble()
}