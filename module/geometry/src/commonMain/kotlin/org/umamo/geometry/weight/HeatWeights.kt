package org.umamo.geometry.weight

import org.umamo.geometry.mesh.PlanarTriangleMesh
import org.umamo.geometry.packUndirectedPair
import kotlin.math.abs
import kotlin.math.hypot

/*
 * Weights by heat, as in Baran and Popovic, "Automatic Rigging and Animation of 3D Characters" (2007), section 4: each
 * segment in turn is held hot and the others cold, every vertex takes heat from the segments nearest to it, and what
 * settles over the mesh is that segment's weight.  Vertices near one segment end up on it, and between two the weight
 * passes smoothly from one to the other along the mesh.
 *
 * What settles solves -(change over the surface) + H w = H p, where H is the strength of the heat at a vertex and p is
 * 1 for a vertex nearest to the hot segment.  Written over the mesh with its cotangent weights K and each vertex's area
 * A, that is (K + A H) w = A H p, which is symmetric and the same at any scale of the mesh.
 */

/** How strong the heat is at distance 1.  The strength falls with the square of the distance. */
internal const val HEAT_STRENGTH = 1.0

/** How much further than the nearest segment another may be and still be nearest too, as a share of the distance. */
private const val NEAREST_TIE_SHARE = 1e-4

/** The nearest a vertex counts as being to a segment, as a share of the mesh's extent, so that the heat stays finite. */
private const val SMALLEST_DISTANCE_SHARE = 1e-5

/** The nearest a vertex counts as being to a segment when the mesh has no extent. */
private const val SMALLEST_DISTANCE = 1e-12

/** The least height of a triangle, as a share of its longest edge, for heat to pass through it. */
private const val THINNEST_TRIANGLE = 1e-6

/** The most solver steps for each vertex of the mesh, on top of [BASE_ITERATIONS]. */
private const val ITERATIONS_PER_VERTEX = 4

/** The solver steps a mesh of any size may take, before [ITERATIONS_PER_VERTEX] adds to them. */
private const val BASE_ITERATIONS = 1000

/**
 * How strongly each segment holds each vertex of a mesh.
 *
 * @property List<FloatArray> weights           Per segment, its weight at every vertex, 0 to 1.  A vertex's weights sum to 1,
 *                                              or are all 0 where only unsolved segments reach it or its position is not a number.
 * @property List<Int>        unsolvedSegments  The segments no solution was found for.  They hold nothing, and the
 *                                              others share the vertices between them.
 * @property Int              islandsOutOfSight How many separate pieces of the mesh see no segment, and so took their
 *                                              nearest ones as if they did.
 */
public class HeatWeights(
	public val weights: List<FloatArray>,
	public val unsolvedSegments: List<Int>,
	public val islandsOutOfSight: Int,
)

/**
 * Weights this mesh's vertices to segments by heat.  A vertex is heated by the nearest segment it can see
 * ([MeshSight]), or by several equally near.
 *
 * @param List<WeightSegment> segments The segments.
 * @return HeatWeights Each segment's weights.
 */
public fun PlanarTriangleMesh.heatWeights(segments: List<WeightSegment>): HeatWeights = heatWeights(segments, vertexCount * ITERATIONS_PER_VERTEX + BASE_ITERATIONS)

/**
 * [heatWeights] with a limit on the solver.
 *
 * @param List<WeightSegment> segments          The segments.
 * @param Int                 maximumIterations The most solver steps per segment.
 * @return HeatWeights Each segment's weights.
 */
internal fun PlanarTriangleMesh.heatWeights(segments: List<WeightSegment>, maximumIterations: Int): HeatWeights {
	val surface = HeatSurface(this)
	val sources = heatSourcesOf(this, surface, segments)
	val diagonal = DoubleArray(vertexCount) { vertex -> surface.stiffness[vertex] + surface.area[vertex] * sources.strength[vertex] }

	for (vertex in diagonal.indices) {
		// A vertex nothing heats and nothing joins has an empty row, which any value of the diagonal leaves at 0.
		if (!(diagonal[vertex] > 0.0)) {
			diagonal[vertex] = 1.0
		}
	}

	val system = SymmetricSystem.of(diagonal, surface.edgeStiffness)
	val unsolved = ArrayList<Int>()
	val solutions =
		List(segments.size) { segmentIndex ->
			val nearest = sources.shares[segmentIndex]
			val solution = nearest.copyOf()
			val rightSide = DoubleArray(vertexCount) { vertex -> surface.area[vertex] * sources.strength[vertex] * nearest[vertex] }

			if (system.solve(rightSide, solution, maximumIterations)) {
				solution
			} else {
				unsolved.add(segmentIndex)
				DoubleArray(vertexCount)
			}
		}

	return HeatWeights(sharedOut(solutions), unsolved, sources.islandsOutOfSight)
}

/**
 * Converts solutions to weights, clamping each to 0 or above and scaling every vertex's weights to sum to 1.  A triangle with an angle past a
 * right one can take a solution a little below 0.
 *
 * @param List<DoubleArray> solutions Per segment, its solution at every vertex.
 * @return List<FloatArray> Per segment, its weight at every vertex.
 */
private fun sharedOut(solutions: List<DoubleArray>): List<FloatArray> {
	val vertexCount = solutions.firstOrNull()?.size ?: 0
	val totals = DoubleArray(vertexCount) { vertex -> solutions.sumOf { solution -> maxOf(solution[vertex], 0.0) } }

	return solutions.map { solution ->
		FloatArray(vertexCount) { vertex -> if (totals[vertex] > 0.0) (maxOf(solution[vertex], 0.0) / totals[vertex]).toFloat() else 0f }
	}
}

/**
 * What a mesh's triangles make of the heat equation: how strongly heat passes along each edge, each vertex's own area,
 * and which vertices are on the same piece.
 *
 * A triangle with no area carries no heat.  A vertex in no triangle that does has an area of 1, so that its weights are
 * what heats it and nothing else.
 *
 * @param PlanarTriangleMesh mesh The mesh.
 */
private class HeatSurface(mesh: PlanarTriangleMesh) {
	/** Per undirected edge, the value it has off the diagonal: less than 0 where heat passes. */
	val edgeStiffness = HashMap<Long, Double>(mesh.triangles.size)

	/** Per vertex, the sum of [edgeStiffness] over its edges, negated, which its place on the diagonal starts from. */
	val stiffness = DoubleArray(mesh.vertexCount)

	/** Per vertex, a third of the area of the triangles it is in. */
	val area = DoubleArray(mesh.vertexCount)

	private val pieceParent = IntArray(mesh.vertexCount) { vertex -> vertex }

	private val joined = BooleanArray(mesh.vertexCount)

	init {
		for (triangle in 0 until mesh.triangleCount) {
			addTriangle(mesh, triangle)
		}

		for (vertex in area.indices) {
			if (!joined[vertex]) {
				area[vertex] = 1.0
			}
		}
	}

	/**
	 * The piece of the mesh a vertex is on, named by one of its vertices.
	 *
	 * @param Int vertex The vertex.
	 * @return Int The piece.
	 */
	fun pieceOf(vertex: Int): Int {
		var root = vertex

		while (pieceParent[root] != root) {
			pieceParent[root] = pieceParent[pieceParent[root]]
			root = pieceParent[root]
		}

		return root
	}

	/**
	 * Whether heat reaches a vertex from another, so that it is part of a piece and not on its own.
	 *
	 * @param Int vertex The vertex.
	 * @return Boolean True when a triangle with an area holds it.
	 */
	fun isJoined(vertex: Int): Boolean = joined[vertex]

	/**
	 * Adds one triangle's part.
	 *
	 * @param PlanarTriangleMesh mesh     The mesh.
	 * @param Int                triangle The triangle.
	 */
	private fun addTriangle(mesh: PlanarTriangleMesh, triangle: Int) {
		val vertices = IntArray(3) { corner -> mesh.triangles[triangle * 3 + corner] }
		val xs = DoubleArray(3) { corner -> mesh.positions[vertices[corner] * 2].toDouble() }
		val ys = DoubleArray(3) { corner -> mesh.positions[vertices[corner] * 2 + 1].toDouble() }
		val doubleArea = abs((xs[1] - xs[0]) * (ys[2] - ys[0]) - (ys[1] - ys[0]) * (xs[2] - xs[0]))
		val longestEdge = (0 until 3).maxOf { corner -> hypot(xs[(corner + 1) % 3] - xs[corner], ys[(corner + 1) % 3] - ys[corner]) }

		// Written so that a triangle with a corner that is not a number is left out too.
		if (!(doubleArea > longestEdge * longestEdge * THINNEST_TRIANGLE)) {
			return
		}

		for (corner in 0 until 3) {
			val next = (corner + 1) % 3
			val last = (corner + 2) % 3
			// Half the cotangent of the corner's angle belongs to the edge across from it.
			val towards = (xs[next] - xs[corner]) * (xs[last] - xs[corner]) + (ys[next] - ys[corner]) * (ys[last] - ys[corner])
			val across = towards / doubleArea / 2.0
			val edge = packUndirectedPair(vertices[next], vertices[last])
			edgeStiffness[edge] = (edgeStiffness[edge] ?: 0.0) - across
			stiffness[vertices[next]] += across
			stiffness[vertices[last]] += across
			area[vertices[corner]] += doubleArea / 6.0
			joined[vertices[corner]] = true
			pieceParent[pieceOf(vertices[corner])] = pieceOf(vertices[next])
		}
	}
}

/**
 * What heats each vertex.
 *
 * @property DoubleArray       strength          Per vertex, how strong its heat is.
 * @property List<DoubleArray> shares            Per segment, the part of each vertex's heat that is this segment's: 1 for
 *                                               the one nearest, or an even split between several equally near.
 * @property Int               islandsOutOfSight How many pieces of the mesh see no segment, vertices on their own left out.
 */
private class HeatSources(val strength: DoubleArray, val shares: List<DoubleArray>, val islandsOutOfSight: Int)

/**
 * Finds the nearest segment visible to each vertex to determine what heats it.  A vertex that sees none is heated by nothing
 * and takes its weights from its neighbors, unless its whole piece of the mesh sees none, where every vertex takes the
 * nearest segment regardless.
 *
 * @param PlanarTriangleMesh  mesh     The mesh.
 * @param HeatSurface         surface  Its surface.
 * @param List<WeightSegment> segments The segments.
 * @return HeatSources What heats each vertex.
 */
private fun heatSourcesOf(mesh: PlanarTriangleMesh, surface: HeatSurface, segments: List<WeightSegment>): HeatSources {
	val sight = MeshSight(mesh)
	val smallestDistance = maxOf(sight.extent * SMALLEST_DISTANCE_SHARE, SMALLEST_DISTANCE)
	val strength = DoubleArray(mesh.vertexCount)
	val shares = List(segments.size) { DoubleArray(mesh.vertexCount) }
	val distances = DoubleArray(segments.size)

	/**
	 * Heats one vertex by the nearest segment that will do, and by every other as near.
	 *
	 * @param Int      vertex The vertex.
	 * @param Function canUse Whether a segment (its index) will do.
	 * @return Boolean True when one did.
	 */
	fun heat(vertex: Int, canUse: (Int) -> Boolean): Boolean {
		val x = mesh.positions[vertex * 2].toDouble()
		val y = mesh.positions[vertex * 2 + 1].toDouble()

		for (segmentIndex in segments.indices) {
			val segment = segments[segmentIndex]
			val share = segment.nearestShare(x, y)
			distances[segmentIndex] = hypot(x - segment.xAt(share), y - segment.yAt(share))
		}

		val byDistance = segments.indices.filter { segmentIndex -> distances[segmentIndex].isFinite() }.sortedBy { segmentIndex -> distances[segmentIndex] }
		val nearest = byDistance.firstOrNull(canUse) ?: return false
		val reach = distances[nearest] * (1.0 + NEAREST_TIE_SHARE)
		val heating = byDistance.filter { segmentIndex -> segmentIndex == nearest || (distances[segmentIndex] in distances[nearest]..reach && canUse(segmentIndex)) }
		val distance = maxOf(distances[nearest], smallestDistance)
		strength[vertex] = heating.size * HEAT_STRENGTH / (distance * distance)

		for (segmentIndex in heating) {
			shares[segmentIndex][vertex] = 1.0 / heating.size
		}

		return true
	}

	val seeing = HashSet<Int>()

	for (vertex in 0 until mesh.vertexCount) {
		val x = mesh.positions[vertex * 2].toDouble()
		val y = mesh.positions[vertex * 2 + 1].toDouble()
		val sees =
			heat(vertex) { segmentIndex ->
				val segment = segments[segmentIndex]
				val share = segment.nearestShare(x, y)

				// With one segment there is no other to take its place.
				segments.size == 1 || sight.isClear(x, y, segment.xAt(share), segment.yAt(share))
			}

		if (sees) {
			seeing.add(surface.pieceOf(vertex))
		}
	}

	val outOfSight = HashSet<Int>()

	for (vertex in 0 until mesh.vertexCount) {
		val piece = surface.pieceOf(vertex)

		if (piece !in seeing && heat(vertex) { true } && surface.isJoined(vertex)) {
			outOfSight.add(piece)
		}
	}

	return HeatSources(strength, shares, outOfSight.size)
}