package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * What Relax's Geometry method reads from the shape a mesh or lattice follows: how strongly each point is held by each of
 * its neighbors there.  Only proportions count, so turning, resizing, or mirroring the shape changes nothing.
 */

/** How thin a triangle may be, as its height over its longest side, before its angles say nothing. */
private const val FLAT_TRIANGLE = 1e-4

/**
 * The points one point is held by, with their weights.  A weight below zero pushes away.
 */
internal class WeightedNeighbors {
	private var indices = IntArray(8)
	private var weights = DoubleArray(8)

	/** How many points there are. */
	var count = 0
		private set

	/**
	 * Adds to the weight of point [pointIndex].
	 *
	 * @param Int    pointIndex The neighbor.
	 * @param Double weight     What to add.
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
	 * Returns the point in [slot].
	 *
	 * @param Int slot The slot, below [count].
	 * @return Int The point's index.
	 */
	fun indexAt(slot: Int): Int = indices[slot]

	/**
	 * Returns the weight of the point in [slot].
	 *
	 * @param Int slot The slot, below [count].
	 * @return Double The weight.
	 */
	fun weightAt(slot: Int): Double = weights[slot]
}

/**
 * The weights that hold each point of a mesh or lattice where it is in [shape].
 *
 * A point inside the mesh is weighted by the angles of the triangles around it (the cotangent weights), which balance out
 * exactly where the point is in [shape].  A point on the outline or on a loose strand is weighted by how near its neighbors
 * along it are.  The angles would not do there: an outline edge across from an obtuse one has a weight below zero, and the
 * points of such an outline would drive each other apart.
 *
 * @param ElementTopology topology  The topology.
 * @param RelaxNeighbors  neighbors What each point is averaged with, which decides which points are on an outline or strand.
 * @param FloatArray      shape     The points in the shape to follow, interleaved (x, y).
 */
internal class FollowedProportions(topology: ElementTopology, private val neighbors: RelaxNeighbors, private val shape: FloatArray) {
	private val heldBy = List(topology.vertexCount) { WeightedNeighbors() }

	init {
		val hasArea = BooleanArray(topology.vertexCount)
		val corners = topology.cornersPerFace
		// A face with more corners than three counts as the triangles at its corners, which between them favor no diagonal.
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
	 * Returns the points that hold [pointIndex] in place, with their weights.
	 *
	 * @param Int pointIndex The point.
	 * @return WeightedNeighbors The neighbors, which are none for a point that the shape says nothing about.
	 */
	fun of(pointIndex: Int): WeightedNeighbors = heldBy[pointIndex]

	/**
	 * Adds the weights that a triangle gives those of its corners that are inside the mesh.
	 *
	 * @param Int          first   One corner.
	 * @param Int          second  The next.
	 * @param Int          third   The last.
	 * @param BooleanArray hasArea Marks the corners of every triangle that is not flat.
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

		// Written so that a corner without a place drops the triangle too.
		if (!(doubleArea > FLAT_TRIANGLE * longestSquared)) {
			return
		}

		// Each side is weighted by the cotangent of the angle across from it.
		addSide(second, third, atFirst / doubleArea)
		addSide(third, first, atSecond / doubleArea)
		addSide(first, second, atThird / doubleArea)

		hasArea[first] = true
		hasArea[second] = true
		hasArea[third] = true
	}

	/**
	 * Adds a side's weight to its ends, leaving out an end on the outline.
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
	 * Weights the neighbors of a point on the outline or on a strand by how near they are.  A neighbor in the same place
	 * leaves no spacing to follow, so the point then has no weights at all.
	 *
	 * @param Int pointIndex The point.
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