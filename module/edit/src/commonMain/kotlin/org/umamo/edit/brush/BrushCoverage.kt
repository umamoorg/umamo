package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshTopology
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.proportionalWeight
import kotlin.math.sqrt

/*
 * Which points a brush reaches where it is, and how strongly.
 * Coordinates are in the caller's space (world x/z in the 2D viewport, display texels in the UV editor), and distance is
 * always the straight line from the middle of the brush, so what is reached is as round as the ring that shows it.
 */

/**
 * The box around a mesh's points, which tells a brush it cannot reach the mesh without measuring any of them.
 */
internal class BrushMeshBounds {
	private var minX = Float.MAX_VALUE
	private var minY = Float.MAX_VALUE
	private var maxX = -Float.MAX_VALUE
	private var maxY = -Float.MAX_VALUE

	/**
	 * Grows the box to hold a point.
	 *
	 * @param Float x The point's x.
	 * @param Float y The point's y.
	 */
	fun include(x: Float, y: Float) {
		minX = minOf(minX, x)
		minY = minOf(minY, y)
		maxX = maxOf(maxX, x)
		maxY = maxOf(maxY, y)
	}

	/**
	 * The squared distance from a place to the box, never more than to any point in it.
	 *
	 * @param Float x The place's x.
	 * @param Float y The place's y.
	 * @return Float The squared distance, 0 inside the box.
	 */
	fun distanceSquaredTo(x: Float, y: Float): Float {
		val outsideX = maxOf(minX - x, x - maxX, 0f)
		val outsideY = maxOf(minY - y, y - maxY, 0f)

		return outsideX * outsideX + outsideY * outsideY
	}
}

/**
 * One mesh or lattice a stroke can reach.
 *
 * @property FloatArray      positions The interleaved (x, y) positions, in the space the stroke is in.  Fixed once the mesh is handed over.
 * @property ElementTopology topology  The edges between the points, sized to [positions].
 * @property BooleanArray?   canMove   Whether each point may move, or null when all may.
 */
class BrushMesh(
	val positions: FloatArray,
	val topology: ElementTopology,
	val canMove: BooleanArray? = null,
) {
	internal val bounds: BrushMeshBounds = BrushMeshBounds()

	init {
		for (vertexIndex in 0 until positions.size / 2) {
			bounds.include(positions[vertexIndex * 2], positions[vertexIndex * 2 + 1])
		}
	}

	/**
	 * Whether a point may move.
	 *
	 * @param Int vertexIndex The point.
	 * @return Boolean True when it may.
	 */
	internal fun mayMove(vertexIndex: Int): Boolean = canMove == null || canMove[vertexIndex]

	/**
	 * The squared distance from a place to a point.
	 *
	 * @param Int   vertexIndex The point.
	 * @param Float x           The place's x.
	 * @param Float y           The place's y.
	 * @return Float The squared distance.
	 */
	internal fun distanceSquaredTo(vertexIndex: Int, x: Float, y: Float): Float {
		val deltaX = positions[vertexIndex * 2] - x
		val deltaY = positions[vertexIndex * 2 + 1] - y

		return deltaX * deltaX + deltaY * deltaY
	}

	/**
	 * The point nearest a place among those that may move.
	 *
	 * @param Float         x      The place's x.
	 * @param Float         y      The place's y.
	 * @param BooleanArray? within The points to look among, or null for all.
	 * @return Int The point, the lowest of equally near ones, or -1 when there is none.
	 */
	internal fun nearestMovable(x: Float, y: Float, within: BooleanArray? = null): Int {
		var nearest = -1
		var nearestSquared = Float.MAX_VALUE

		for (vertexIndex in 0 until positions.size / 2) {
			if (!mayMove(vertexIndex) || (within != null && !within[vertexIndex])) {
				continue
			}

			val distanceSquared = distanceSquaredTo(vertexIndex, x, y)

			if (distanceSquared < nearestSquared) {
				nearestSquared = distanceSquared
				nearest = vertexIndex
			}
		}

		return nearest
	}
}

/**
 * The points of one mesh that edges join into a whole, which is as far as a stroke with Connected Only goes.
 *
 * @property Int          meshIndex The mesh, by its place in the stroke's list.
 * @property BooleanArray contains  Whether each of the mesh's points belongs to the piece.
 */
class BrushPiece internal constructor(
	val meshIndex: Int,
	internal val contains: BooleanArray,
)

/**
 * The points of one mesh a brush reaches from one place.
 *
 * @property Int        meshIndex     The mesh, by its place in the stroke's list.
 * @property IntArray   vertexIndices The points, ascending.
 * @property FloatArray strengths     How strongly it reaches each, above 0 and up to 1, before the brush's own strength.
 */
class BrushCoverage internal constructor(
	val meshIndex: Int,
	val vertexIndices: IntArray,
	val strengths: FloatArray,
)

/**
 * The piece a stroke with Connected Only keeps to: the one holding the point nearest the press that may move.
 *
 * @param List<BrushMesh> meshes The meshes the stroke can reach.
 * @param Float           x      The press's x.
 * @param Float           y      The press's y.
 * @return BrushPiece? The piece, however far from the press it is, or null when no point may move.
 */
fun nearestPiece(meshes: List<BrushMesh>, x: Float, y: Float): BrushPiece? {
	var nearestMesh = -1
	var nearestVertex = -1
	var nearestSquared = Float.MAX_VALUE

	for ((meshIndex, mesh) in meshes.withIndex()) {
		if (mesh.bounds.distanceSquaredTo(x, y) >= nearestSquared) {
			continue
		}

		val vertexIndex = mesh.nearestMovable(x, y)

		if (vertexIndex >= 0 && mesh.distanceSquaredTo(vertexIndex, x, y) < nearestSquared) {
			nearestSquared = mesh.distanceSquaredTo(vertexIndex, x, y)
			nearestMesh = meshIndex
			nearestVertex = vertexIndex
		}
	}

	if (nearestMesh < 0) {
		return null
	}

	val mesh = meshes[nearestMesh]
	val contains = BooleanArray(mesh.positions.size / 2)

	for (vertexIndex in MeshTopology.connectedVertices(mesh.topology.adjacency, nearestVertex)) {
		contains[vertexIndex] = true
	}

	return BrushPiece(nearestMesh, contains)
}

/**
 * The points a brush reaches from one place, for every mesh it reaches any of.
 *
 * @param List<BrushMesh>     meshes  The meshes, their positions in one shared space.
 * @param Float               x       The middle of the brush's x.
 * @param Float               y       The middle of the brush's y.
 * @param Float               radius  The brush's radius.
 * @param ProportionalFalloff falloff How strength fades from the middle to the edge.
 * @param BrushPiece?         piece   With Connected Only, the piece the stroke keeps to ([nearestPiece]).  Only the points of it that
 *                                    edges inside the brush join to its nearest one are reached.  Null reaches every mesh.
 * @return List<BrushCoverage> The reached points per mesh, in the meshes' order.
 */
fun brushCoverage(
	meshes: List<BrushMesh>,
	x: Float,
	y: Float,
	radius: Float,
	falloff: ProportionalFalloff,
	piece: BrushPiece? = null,
): List<BrushCoverage> {
	val coverages = ArrayList<BrushCoverage>()

	for ((meshIndex, mesh) in meshes.withIndex()) {
		if ((piece != null && piece.meshIndex != meshIndex) || mesh.bounds.distanceSquaredTo(x, y) >= radius * radius) {
			continue
		}

		val joined = piece?.let { joinedInside(mesh, x, y, radius, piece) }
		val vertexCount = mesh.positions.size / 2
		val vertexIndices = IntArray(vertexCount)
		val strengths = FloatArray(vertexCount)
		var reachedCount = 0

		for (vertexIndex in 0 until vertexCount) {
			val distanceSquared = mesh.distanceSquaredTo(vertexIndex, x, y)

			// Written so that a point with no finite place is left out.
			if (!(distanceSquared < radius * radius) || !mesh.mayMove(vertexIndex) || (joined != null && !joined[vertexIndex])) {
				continue
			}

			val strength = proportionalWeight(falloff, sqrt(distanceSquared) / radius, vertexIndex)

			if (strength > 0f) {
				vertexIndices[reachedCount] = vertexIndex
				strengths[reachedCount] = strength
				reachedCount++
			}
		}

		if (reachedCount > 0) {
			coverages.add(BrushCoverage(meshIndex, vertexIndices.copyOf(reachedCount), strengths.copyOf(reachedCount)))
		}
	}

	return coverages
}

/**
 * The points inside the brush that edges inside it join to the piece's nearest one.  A point that may not move still joins
 * the ones beyond it.
 *
 * @param BrushMesh  mesh   The piece's mesh.
 * @param Float      x      The middle of the brush's x.
 * @param Float      y      The middle of the brush's y.
 * @param Float      radius The brush's radius.
 * @param BrushPiece piece  The piece.
 * @return BooleanArray Whether each of the mesh's points is joined.
 */
private fun joinedInside(mesh: BrushMesh, x: Float, y: Float, radius: Float, piece: BrushPiece): BooleanArray {
	val joined = BooleanArray(mesh.positions.size / 2)
	val nearest = mesh.nearestMovable(x, y, within = piece.contains)

	if (nearest < 0) {
		return joined
	}

	val waiting = ArrayDeque<Int>()
	joined[nearest] = true
	waiting.add(nearest)

	while (waiting.isNotEmpty()) {
		for (neighbor in mesh.topology.adjacency[waiting.removeFirst()]) {
			if (!joined[neighbor] && mesh.distanceSquaredTo(neighbor, x, y) < radius * radius) {
				joined[neighbor] = true
				waiting.add(neighbor)
			}
		}
	}

	return joined
}