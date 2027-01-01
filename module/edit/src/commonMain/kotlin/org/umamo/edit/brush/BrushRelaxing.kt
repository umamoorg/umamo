package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import kotlin.math.abs

/*
 * Evaluates the Relax brush, moving vertices inside each dab toward neighbor-derived target positions.
 */

/**
 * Fraction of the step toward its target that one dab moves a vertex at full strength.  Higher values oscillate instead
 * of converging.
 */
private const val RELAX_SHARE_PER_DAB = 0.5

/** Vertex count of a lattice cell, distinguishing lattice topology from triangle meshes. */
private const val LATTICE_CELL_CORNERS = 4

private val HOLDS_STILL = IntArray(0)

/**
 * Neighbor lists used by Relax for each vertex of a mesh or lattice.
 *
 * Boundary vertices average only along the outline so narrow strips do not collapse across their width.  Lattice corners
 * and loose-edge endpoints stay fixed so averaging does not truncate them.
 *
 * @param ElementTopology topology The topology to read.
 */
internal class RelaxNeighbors(topology: ElementTopology) {
	private val isOnOutline: BooleanArray
	private val isOnStrand: BooleanArray
	private val neighbors: List<IntArray>

	init {
		val faceSides = topology.edgeEndpoints.copyOf(topology.edgeEndpoints.size - topology.looseEdges.size)
		val alongOutline = neighborsAlong(topology.outlineEdges, topology.vertexCount)
		val alongSides = neighborsAlong(faceSides, topology.vertexCount)
		val alongLooseEdges = neighborsAlong(topology.looseEdges, topology.vertexCount)
		val corners = latticeCorners(topology)

		isOnOutline = BooleanArray(topology.vertexCount) { pointIndex -> alongOutline[pointIndex].isNotEmpty() }
		isOnStrand = BooleanArray(topology.vertexCount) { pointIndex -> alongSides[pointIndex].isEmpty() && alongLooseEdges[pointIndex].isNotEmpty() }
		neighbors =
			List(topology.vertexCount) { pointIndex ->
				// Loose edges do not pull on vertices belonging to faces, keeping dangling edges from distorting the outline.
				val averaged =
					when {
						pointIndex in corners -> HOLDS_STILL
						alongOutline[pointIndex].isNotEmpty() -> alongOutline[pointIndex]
						alongSides[pointIndex].isNotEmpty() -> alongSides[pointIndex]
						else -> alongLooseEdges[pointIndex]
					}

				// A single neighbor would pull the vertex inward rather than average it.
				if (averaged.size < 2) HOLDS_STILL else averaged
			}
	}

	/**
	 * Returns the neighbors averaged with [pointIndex].
	 *
	 * @param Int     pointIndex  The vertex index.
	 * @param Boolean lockBorders Whether boundary vertices stay fixed.
	 * @return IntArray Neighbor indices, or empty when the vertex stays fixed.
	 */
	fun of(pointIndex: Int, lockBorders: Boolean): IntArray = if (lockBorders && isOnOutline[pointIndex]) HOLDS_STILL else neighbors[pointIndex]

	/**
	 * Whether [pointIndex] lies on the mesh outline or a hole boundary.
	 *
	 * @param Int pointIndex The vertex index.
	 * @return Boolean True when it is.
	 */
	fun isOnOutline(pointIndex: Int): Boolean = isOnOutline[pointIndex]

	/**
	 * Whether [pointIndex] belongs only to loose edges with no incident faces.
	 *
	 * @param Int pointIndex The vertex index.
	 * @return Boolean True when it does.
	 */
	fun isOnStrand(pointIndex: Int): Boolean = isOnStrand[pointIndex]
}

/**
 * Lazily computed topology and reference-shape guides used by the Relax brush.
 *
 * @param ElementTopology topology      The topology.
 * @param Function        followedShape Returns vertex positions of the reference shape for Geometry relax, or null if
 *                                      unavailable.
 */
internal class RelaxGuides(topology: ElementTopology, followedShape: () -> FloatArray?) {
	/** Neighbor lists used for averaging each vertex. */
	val neighbors: RelaxNeighbors by lazy(LazyThreadSafetyMode.PUBLICATION) { RelaxNeighbors(topology) }

	/** Reference-shape weights per vertex, or null when no reference shape is available. */
	val proportions: FollowedProportions? by lazy(LazyThreadSafetyMode.PUBLICATION) {
		followedShape()?.takeIf { shape -> shape.size == topology.vertexCount * 2 }?.let { shape -> FollowedProportions(topology, neighbors, shape) }
	}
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
	 * Runs [visit] once from each end of every edge joining two distinct valid vertices.
	 *
	 * @param Function visit Called with a vertex and its neighbor.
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
 * Finds lattice corner vertices (those belonging to only one cell).
 *
 * @param ElementTopology topology The topology.
 * @return Set<Int> Corner vertex indices, or empty for triangle meshes.
 */
private fun latticeCorners(topology: ElementTopology): Set<Int> {
	if (topology.cornersPerFace != LATTICE_CELL_CORNERS) {
		return emptySet()
	}

	return topology.faceCorners.groupBy { pointIndex -> pointIndex }.filterValues { cells -> cells.size == 1 }.keys
}

/**
 * Returns one mesh after applying Relax [dabs] in order.
 *
 * Applying dabs incrementally produces the exact same result as applying them all at once.
 *
 * @param BrushMesh      before The mesh to apply them to (not mutated).
 * @param List<BrushDab> dabs   Dabs to apply in order.
 * @param BrushPiece?    piece  When Connected Only is enabled, this mesh's component, or null otherwise.
 * @return BrushMesh The mesh afterward, which is [before] itself when nothing moved.
 */
internal fun BrushStroke.relaxed(before: BrushMesh, dabs: List<BrushDab>, piece: BrushPiece? = null): BrushMesh {
	val neighborWay = DoubleArray(2)

	return drawnToward(before, dabs, piece, RELAX_SHARE_PER_DAB) { mesh, _, pointIndex, way ->
		// All relax methods keep the same vertices fixed.
		if (mesh.relaxGuides.neighbors.of(pointIndex, lockBorders).isNotEmpty()) {
			when (relaxMethod) {
				RelaxMethod.Laplacian -> mesh.wayToAverage(pointIndex, way)
				RelaxMethod.Hc -> mesh.wayWithoutShrinking(pointIndex, way, neighborWay)
				RelaxMethod.Geometry -> mesh.wayToFollowedPlace(pointIndex, way)
			}
		}
	}
}

/**
 * Writes the displacement from a vertex to the average of its neighbors.
 *
 * @param Int         pointIndex The vertex index.
 * @param DoubleArray way        Output (dx, dy) vector; zero for fixed vertices.
 */
private fun BrushMesh.wayToAverage(pointIndex: Int, way: DoubleArray) {
	var count = 0
	way.fill(0.0)

	for (neighbor in relaxGuides.neighbors.of(pointIndex, lockBorders = false)) {
		val offsetX = positions[neighbor * 2].toDouble() - positions[pointIndex * 2]
		val offsetY = positions[neighbor * 2 + 1].toDouble() - positions[pointIndex * 2 + 1]

		// Skip neighbors with non-finite positions.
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

/**
 * Writes the HC-style displacement that relaxes a vertex without shrinking: half the difference between its own
 * Laplacian step and the average of its neighbors' steps.
 *
 * @param Int         pointIndex  The vertex index.
 * @param DoubleArray way         Output (dx, dy) vector.
 * @param DoubleArray neighborWay Scratch buffer of length 2.
 */
private fun BrushMesh.wayWithoutShrinking(pointIndex: Int, way: DoubleArray, neighborWay: DoubleArray) {
	var sumX = 0.0
	var sumY = 0.0
	var count = 0

	for (neighbor in relaxGuides.neighbors.of(pointIndex, lockBorders = false)) {
		if (positions[neighbor * 2].isFinite() && positions[neighbor * 2 + 1].isFinite()) {
			wayToAverage(neighbor, neighborWay)
			sumX += neighborWay[0]
			sumY += neighborWay[1]
			count++
		}
	}

	wayToAverage(pointIndex, way)

	if (count > 0) {
		way[0] = (way[0] - sumX / count) / 2.0
		way[1] = (way[1] - sumY / count) / 2.0
	}
}

/**
 * Writes the displacement from a vertex toward the weighted position implied by the reference shape.
 *
 * @param Int         pointIndex The vertex index.
 * @param DoubleArray way        Output (dx, dy) vector, left unchanged when no reference weights exist.
 */
private fun BrushMesh.wayToFollowedPlace(pointIndex: Int, way: DoubleArray) {
	val heldBy = relaxGuides.proportions?.of(pointIndex) ?: return
	var sumX = 0.0
	var sumY = 0.0
	var total = 0.0

	for (slot in 0 until heldBy.count) {
		val neighbor = heldBy.indexAt(slot)
		val weight = heldBy.weightAt(slot)
		val offsetX = positions[neighbor * 2].toDouble() - positions[pointIndex * 2]
		val offsetY = positions[neighbor * 2 + 1].toDouble() - positions[pointIndex * 2 + 1]

		if (offsetX.isFinite() && offsetY.isFinite()) {
			sumX += offsetX * weight
			sumY += offsetY * weight
			// Normalize by magnitude so negative cotangent weights cannot amplify the step past neighbor distances.
			total += abs(weight)
		}
	}

	if (total > 0.0) {
		way[0] = sumX / total
		way[1] = sumY / total
	}
}