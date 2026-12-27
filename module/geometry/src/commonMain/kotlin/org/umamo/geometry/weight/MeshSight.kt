package org.umamo.geometry.weight

import org.umamo.geometry.mesh.PlanarTriangleMesh
import kotlin.math.hypot

/** The shortest gap in the mesh, and the shortest stretch of mesh past one, that counts, as a share of the mesh's extent. */
private const val SMALLEST_STRETCH_SHARE = 1e-4

/** How far outside a triangle a line may run and still be on it, as a share of the mesh's extent. */
private const val EDGE_SLACK_SHARE = 1e-9

/** The bounds kept per triangle: its smallest x and y, then its largest. */
private const val BOUNDS_PER_TRIANGLE = 4

/**
 * Whether one place sees another over a flat mesh: the line from the first to the second may leave the mesh, and is
 * blocked when it comes back onto it.  So a place on one leg does not see across the gap to the other, nor across a
 * hole, and does see a place that lies off the mesh on its own side.  The reverse does not hold: a line that starts off
 * the mesh is blocked where it first meets it.
 *
 * A gap of no width, where two parts of the mesh meet without sharing vertices, does not count as leaving it.
 *
 * Not thread-safe: it reuses its buffers between calls.
 *
 * @property PlanarTriangleMesh mesh The mesh.
 */
internal class MeshSight(private val mesh: PlanarTriangleMesh) {
	private val bounds = DoubleArray(mesh.triangleCount * BOUNDS_PER_TRIANGLE)

	/** The larger of the mesh's width and height. */
	val extent: Double

	// The stretches of the line under test that lie on the mesh, as distances from its start.
	private var stretchStart = DoubleArray(16)
	private var stretchEnd = DoubleArray(16)
	private var stretchCount = 0

	init {
		var smallestX = Double.POSITIVE_INFINITY
		var smallestY = Double.POSITIVE_INFINITY
		var largestX = Double.NEGATIVE_INFINITY
		var largestY = Double.NEGATIVE_INFINITY

		for (triangle in 0 until mesh.triangleCount) {
			val xs = DoubleArray(3) { corner -> cornerX(triangle, corner) }
			val ys = DoubleArray(3) { corner -> cornerY(triangle, corner) }
			val offset = triangle * BOUNDS_PER_TRIANGLE

			// A triangle with a corner that is not a number has nowhere to be: its bounds hold nothing, so no line meets it.
			if (!xs.all { x -> x.isFinite() } || !ys.all { y -> y.isFinite() }) {
				bounds[offset] = Double.POSITIVE_INFINITY

				continue
			}

			bounds[offset] = xs.min()
			bounds[offset + 1] = ys.min()
			bounds[offset + 2] = xs.max()
			bounds[offset + 3] = ys.max()
			smallestX = minOf(smallestX, bounds[offset])
			smallestY = minOf(smallestY, bounds[offset + 1])
			largestX = maxOf(largestX, bounds[offset + 2])
			largestY = maxOf(largestY, bounds[offset + 3])
		}

		extent = if (largestX >= smallestX) maxOf(largestX - smallestX, largestY - smallestY) else 0.0
	}

	/**
	 * Whether the line from one place to another never comes back onto the mesh once it has left it.
	 *
	 * @param Double fromX The first place's x.
	 * @param Double fromY The first place's y.
	 * @param Double toX   The second place's x.
	 * @param Double toY   The second place's y.
	 * @return Boolean True when the second place can be seen from the first.
	 */
	fun isClear(fromX: Double, fromY: Double, toX: Double, toY: Double): Boolean {
		collectStretches(fromX, fromY, toX, toY)
		sortStretches()

		val smallest = extent * SMALLEST_STRETCH_SHARE
		var coveredUntil = 0.0
		var hasLeft = false
		var returnedAt = 0.0

		for (index in 0 until stretchCount) {
			if (stretchStart[index] - coveredUntil > smallest) {
				hasLeft = true
				returnedAt = stretchStart[index]
			}

			coveredUntil = maxOf(coveredUntil, stretchEnd[index])

			// Measured from where the line came back, so that many small triangles in a row add up.
			if (hasLeft && coveredUntil - returnedAt > smallest) {
				return false
			}
		}

		return true
	}

	/**
	 * Gathers the stretches of a line that lie on the mesh's triangles, one per triangle it crosses.
	 *
	 * @param Double fromX The line's start x.
	 * @param Double fromY The line's start y.
	 * @param Double toX   The line's end x.
	 * @param Double toY   The line's end y.
	 */
	private fun collectStretches(fromX: Double, fromY: Double, toX: Double, toY: Double) {
		stretchCount = 0
		val length = hypot(toX - fromX, toY - fromY)

		if (!(length > 0.0)) {
			return
		}

		val slack = extent * EDGE_SLACK_SHARE
		val lowX = minOf(fromX, toX) - slack
		val lowY = minOf(fromY, toY) - slack
		val highX = maxOf(fromX, toX) + slack
		val highY = maxOf(fromY, toY) + slack
		val alongX = (toX - fromX) / length
		val alongY = (toY - fromY) / length

		for (triangle in 0 until mesh.triangleCount) {
			val offset = triangle * BOUNDS_PER_TRIANGLE

			if (bounds[offset] > highX || bounds[offset + 1] > highY || bounds[offset + 2] < lowX || bounds[offset + 3] < lowY) {
				continue
			}

			clipToTriangle(triangle, fromX, fromY, alongX, alongY, length, slack)
		}
	}

	/**
	 * Adds the stretch of a line that lies on one triangle, if any does.
	 *
	 * @param Int    triangle The triangle.
	 * @param Double fromX    The line's start x.
	 * @param Double fromY    The line's start y.
	 * @param Double alongX   The line's direction x, of length 1.
	 * @param Double alongY   The line's direction y.
	 * @param Double length   The line's length.
	 * @param Double slack    How far outside an edge still counts as inside.
	 */
	private fun clipToTriangle(triangle: Int, fromX: Double, fromY: Double, alongX: Double, alongY: Double, length: Double, slack: Double) {
		val doubleArea = (cornerX(triangle, 1) - cornerX(triangle, 0)) * (cornerY(triangle, 2) - cornerY(triangle, 0)) - (cornerY(triangle, 1) - cornerY(triangle, 0)) * (cornerX(triangle, 2) - cornerX(triangle, 0))

		if (doubleArea == 0.0) {
			return
		}

		// A triangle may wind either way, so its inner side is told by the sign of its area.
		val side = if (doubleArea > 0.0) 1.0 else -1.0
		var start = 0.0
		var end = length

		for (corner in 0 until 3) {
			val cornerX = cornerX(triangle, corner)
			val cornerY = cornerY(triangle, corner)
			val edgeX = cornerX(triangle, (corner + 1) % 3) - cornerX
			val edgeY = cornerY(triangle, (corner + 1) % 3) - cornerY
			val edgeLength = hypot(edgeX, edgeY)
			// How far inside the edge the line starts, and how fast it goes further in.
			val inside = side * (edgeX * (fromY - cornerY) - edgeY * (fromX - cornerX)) / edgeLength + slack
			val inward = side * (edgeX * alongY - edgeY * alongX) / edgeLength

			if (inward > 0.0) {
				start = maxOf(start, -inside / inward)
			} else if (inward < 0.0) {
				end = minOf(end, inside / -inward)
			} else if (inside < 0.0) {
				return
			}
		}

		if (end > start) {
			addStretch(start, end)
		}
	}

	/**
	 * Adds one stretch.
	 *
	 * @param Double start Where it starts along the line.
	 * @param Double end   Where it ends.
	 */
	private fun addStretch(start: Double, end: Double) {
		if (stretchCount == stretchStart.size) {
			stretchStart = stretchStart.copyOf(stretchCount * 2)
			stretchEnd = stretchEnd.copyOf(stretchCount * 2)
		}

		stretchStart[stretchCount] = start
		stretchEnd[stretchCount] = end
		stretchCount++
	}

	/** Puts the stretches in the order they start in.  A line crosses few triangles, so an insertion sort does. */
	private fun sortStretches() {
		for (index in 1 until stretchCount) {
			val start = stretchStart[index]
			val end = stretchEnd[index]
			var slot = index

			while (slot > 0 && stretchStart[slot - 1] > start) {
				stretchStart[slot] = stretchStart[slot - 1]
				stretchEnd[slot] = stretchEnd[slot - 1]
				slot--
			}

			stretchStart[slot] = start
			stretchEnd[slot] = end
		}
	}

	/**
	 * The x of one corner of a triangle.
	 *
	 * @param Int triangle The triangle.
	 * @param Int corner   The corner, 0 to 2.
	 * @return Double The x.
	 */
	private fun cornerX(triangle: Int, corner: Int): Double = mesh.positions[mesh.triangles[triangle * 3 + corner] * 2].toDouble()

	/**
	 * The y of one corner of a triangle.
	 *
	 * @param Int triangle The triangle.
	 * @param Int corner   The corner, 0 to 2.
	 * @return Double The y.
	 */
	private fun cornerY(triangle: Int, corner: Int): Double = mesh.positions[mesh.triangles[triangle * 3 + corner] * 2 + 1].toDouble()
}