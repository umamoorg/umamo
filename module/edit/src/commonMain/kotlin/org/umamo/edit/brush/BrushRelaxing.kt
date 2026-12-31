package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import kotlin.math.abs

/*
 * Evaluates the Relax brush, which moves the points under each dab toward a place that their neighbors give them.
 */

/**
 * Share of the way to its place that one dab moves a point at full strength.  Any more and neighboring points swap sides
 * with every dab instead of settling.
 */
private const val RELAX_SHARE_PER_DAB = 0.5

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

	/**
	 * Whether [pointIndex] is on the outline of the mesh or of a hole in it.
	 *
	 * @param Int pointIndex The point.
	 * @return Boolean True when it is.
	 */
	fun isOnOutline(pointIndex: Int): Boolean = isOnOutline[pointIndex]

	/**
	 * Whether [pointIndex] has loose edges and no faces.
	 *
	 * @param Int pointIndex The point.
	 * @return Boolean True when it does.
	 */
	fun isOnStrand(pointIndex: Int): Boolean = isOnStrand[pointIndex]
}

/**
 * What the Relax brush reads of a mesh or lattice besides where its points are, each part worked out on first use.
 *
 * @param ElementTopology topology      The topology.
 * @param Function        followedShape Returns the points in the shape that the Geometry method follows, or null for none.
 */
internal class RelaxGuides(topology: ElementTopology, followedShape: () -> FloatArray?) {
	/** The neighbors each point is averaged with. */
	val neighbors: RelaxNeighbors by lazy(LazyThreadSafetyMode.PUBLICATION) { RelaxNeighbors(topology) }

	/** What holds each point in place in the followed shape, or null when there is none for every point. */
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
		// Every method keeps the same points still.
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
 * Writes the way from a point to the average of its neighbors.
 *
 * @param Int         pointIndex The point.
 * @param DoubleArray way        Where the way goes, which is zero for a point that holds still.
 */
private fun BrushMesh.wayToAverage(pointIndex: Int, way: DoubleArray) {
	var count = 0
	way.fill(0.0)

	for (neighbor in relaxGuides.neighbors.of(pointIndex, lockBorders = false)) {
		val offsetX = positions[neighbor * 2].toDouble() - positions[pointIndex * 2]
		val offsetY = positions[neighbor * 2 + 1].toDouble() - positions[pointIndex * 2 + 1]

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

/**
 * Writes the way that smooths a point without drawing it in: half of how its way to the average differs from its
 * neighbors' own.  Where a whole curve would draw in alike, nothing is left of it.
 *
 * @param Int         pointIndex  The point.
 * @param DoubleArray way         Where the way goes.
 * @param DoubleArray neighborWay Two numbers to work with.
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
 * Writes the way from a point to where the neighbors that hold it in the followed shape would have it.
 *
 * @param Int         pointIndex The point.
 * @param DoubleArray way        Where the way goes, left as it is when there is no such place.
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
			// By size, so that weights below zero cannot make the way longer than the neighbors are far.
			total += abs(weight)
		}
	}

	if (total > 0.0) {
		way[0] = sumX / total
		way[1] = sumY / total
	}
}