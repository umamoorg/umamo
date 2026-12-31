package org.umamo.edit.brush

import org.umamo.edit.ElementTopology

/*
 * Evaluates the Smooth brush, which moves the points under each dab toward the average of their neighbors.
 */

/**
 * Share of the way to its neighbors' average that one dab moves a point at full strength.  Any more and neighboring
 * points swap sides with every dab instead of settling.
 */
private const val SMOOTH_SHARE_PER_DAB = 0.5

/** Corners of one lattice cell, which tells a lattice's topology from a mesh's. */
private const val LATTICE_CELL_CORNERS = 4

private val HOLDS_STILL = IntArray(0)

/**
 * The neighbors each point of a mesh or lattice is averaged with.
 *
 * A point on the outline follows the outline alone, which keeps a narrow strip from closing up across its width.  A
 * lattice's corners and the ends of loose strands hold still, since averaging would only cut them short.
 *
 * @param ElementTopology topology The topology to read.
 */
internal class SmoothingNeighbors(topology: ElementTopology) {
	private val isOnOutline: BooleanArray
	private val neighbors: List<IntArray>

	init {
		val faceSides = topology.edgeEndpoints.copyOf(topology.edgeEndpoints.size - topology.looseEdges.size)
		val alongOutline = neighborsAlong(topology.outlineEdges, topology.vertexCount)
		val alongSides = neighborsAlong(faceSides, topology.vertexCount)
		val alongLooseEdges = neighborsAlong(topology.looseEdges, topology.vertexCount)
		val corners = latticeCorners(topology)

		isOnOutline = BooleanArray(topology.vertexCount) { pointIndex -> alongOutline[pointIndex].isNotEmpty() }
		neighbors =
			List(topology.vertexCount) { pointIndex ->
				// A loose edge does not pull on a point that has faces, so a strand never bends the outline it hangs from.
				val averaged =
					when {
						pointIndex in corners -> HOLDS_STILL
						alongOutline[pointIndex].isNotEmpty() -> alongOutline[pointIndex]
						alongSides[pointIndex].isNotEmpty() -> alongSides[pointIndex]
						else -> alongLooseEdges[pointIndex]
					}

				// A single neighbor is no average, it would only draw the point in.
				if (averaged.size < 2) HOLDS_STILL else averaged
			}
	}

	/**
	 * Returns the points that [pointIndex] is averaged with.
	 *
	 * @param Int     pointIndex  The point.
	 * @param Boolean lockBorders Whether the points on the outline hold still.
	 * @return IntArray Their indices, or none when the point holds still.
	 */
	fun of(pointIndex: Int, lockBorders: Boolean): IntArray = if (lockBorders && isOnOutline[pointIndex]) HOLDS_STILL else neighbors[pointIndex]
}

/**
 * Lists each point's neighbors along a set of edges.
 *
 * @param IntArray edgeEndpoints Two endpoints per edge, each edge listed once.
 * @param Int      pointCount    How many points there are.
 * @return List<IntArray> The neighbors of each point.
 */
private fun neighborsAlong(edgeEndpoints: IntArray, pointCount: Int): List<IntArray> {
	/**
	 * Runs [visit] over the edges that join two different points of the mesh, once from each end.
	 *
	 * @param Function visit Called with a point and its neighbor.
	 */
	fun forEachNeighbor(visit: (Int, Int) -> Unit) {
		for (edgeIndex in 0 until edgeEndpoints.size / 2) {
			val from = edgeEndpoints[edgeIndex * 2]
			val to = edgeEndpoints[edgeIndex * 2 + 1]

			if (from != to && from in 0 until pointCount && to in 0 until pointCount) {
				visit(from, to)
				visit(to, from)
			}
		}
	}

	val counts = IntArray(pointCount)
	forEachNeighbor { pointIndex, _ -> counts[pointIndex]++ }

	val neighbors = List(pointCount) { pointIndex -> if (counts[pointIndex] == 0) HOLDS_STILL else IntArray(counts[pointIndex]) }
	forEachNeighbor { pointIndex, neighbor -> neighbors[pointIndex][--counts[pointIndex]] = neighbor }

	return neighbors
}

/**
 * Finds the corner points of a lattice, which are the ones that only one cell has.
 *
 * @param ElementTopology topology The topology.
 * @return Set<Int> The corners, or none for a mesh.
 */
private fun latticeCorners(topology: ElementTopology): Set<Int> {
	if (topology.cornersPerFace != LATTICE_CELL_CORNERS) {
		return emptySet()
	}

	return topology.faceCorners.groupBy { pointIndex -> pointIndex }.filterValues { cells -> cells.size == 1 }.keys
}

/**
 * Returns one mesh after applying Smooth [dabs] in order.
 *
 * Applying dabs incrementally produces the exact same result as applying them all at once.
 *
 * @param BrushMesh      before The mesh to apply them to (not mutated).
 * @param List<BrushDab> dabs   Dabs to apply in order.
 * @param BrushPiece?    piece  When Connected Only is enabled, this mesh's component, or null otherwise.
 * @return BrushMesh The mesh afterward, which is [before] itself when nothing moved.
 */
internal fun BrushStroke.smoothed(before: BrushMesh, dabs: List<BrushDab>, piece: BrushPiece? = null): BrushMesh =
	drawnToward(before, dabs, piece, SMOOTH_SHARE_PER_DAB) { mesh, _, pointIndex, way ->
		var count = 0

		for (neighbor in mesh.smoothingNeighbors.of(pointIndex, lockBorders)) {
			val offsetX = mesh.positions[neighbor * 2].toDouble() - mesh.positions[pointIndex * 2]
			val offsetY = mesh.positions[neighbor * 2 + 1].toDouble() - mesh.positions[pointIndex * 2 + 1]

			// A neighbor whose position could not be worked out has no say.
			if (offsetX.isFinite() && offsetY.isFinite()) {
				way[0] += offsetX
				way[1] += offsetY
				count++
			}
		}

		if (count > 0) {
			way[0] /= count.toDouble()
			way[1] /= count.toDouble()
		}
	}