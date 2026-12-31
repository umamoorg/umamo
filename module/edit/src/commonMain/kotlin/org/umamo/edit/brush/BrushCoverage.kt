package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshTopology
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.proportionalWeight
import kotlin.math.sqrt

/*
 * Computes which vertices a brush reaches and with what falloff weight.
 * Coordinates are in the caller's space (world X/Z in the 2D viewport, display texels in the UV editor), and distance
 * is Euclidean from the brush center to match the circular brush cursor.
 */

/**
 * Axis-aligned bounding box around a mesh's vertices, used as a coarse check to skip unreachable meshes.
 */
internal class BrushMeshBounds {
	private var minX = Float.MAX_VALUE
	private var minY = Float.MAX_VALUE
	private var maxX = -Float.MAX_VALUE
	private var maxY = -Float.MAX_VALUE

	/**
	 * Expands the box to include ([x], [y]).
	 *
	 * @param Float x The point's x coordinate.
	 * @param Float y The point's y coordinate.
	 */
	fun include(x: Float, y: Float) {
		minX = minOf(minX, x)
		minY = minOf(minY, y)
		maxX = maxOf(maxX, x)
		maxY = maxOf(maxY, y)
	}

	/**
	 * Squared distance from ([x], [y]) to the box, never exceeding the distance to any point inside it.
	 *
	 * @param Float x The query x coordinate.
	 * @param Float y The query y coordinate.
	 * @return Float The squared distance, or 0 when inside the box.
	 */
	fun distanceSquaredTo(x: Float, y: Float): Float {
		val outsideX = maxOf(minX - x, x - maxX, 0f)
		val outsideY = maxOf(minY - y, y - maxY, 0f)

		return outsideX * outsideX + outsideY * outsideY
	}
}

/**
 * A mesh or lattice targetable by a brush stroke.
 *
 * @property FloatArray      positions   Interleaved (x, y) coordinates in stroke space.  Immutable once handed to the stroke.
 * @property ElementTopology topology    Edge topology matching [positions].
 * @property BooleanArray?   canMove     Per-vertex movability flags, or null when all vertices are movable.
 * @property RelaxGuides     relaxGuides What the Relax brush goes by.  Every [copy] shares it, so a stroke works it out once.
 */
class BrushMesh private constructor(
	val positions: FloatArray,
	val topology: ElementTopology,
	val canMove: BooleanArray?,
	internal val relaxGuides: RelaxGuides,
) {
	/**
	 * A mesh as it is at the press.
	 *
	 * @param FloatArray      positions     Interleaved (x, y) coordinates in stroke space.
	 * @param ElementTopology topology      Edge topology matching [positions].
	 * @param BooleanArray?   canMove       Per-vertex movability flags, or null when all vertices are movable.
	 * @param Function        followedShape Returns the points in the shape that Relax's Geometry method follows, at any
	 *                                      size and angle, or null for none, which leaves that method nothing to do.
	 *                                      Called only when a stroke needs it, and from any thread.
	 */
	constructor(positions: FloatArray, topology: ElementTopology, canMove: BooleanArray? = null, followedShape: () -> FloatArray? = { null }) :
		this(positions, topology, canMove, RelaxGuides(topology, followedShape))

	internal val bounds: BrushMeshBounds = BrushMeshBounds()

	init {
		for (vertexIndex in 0 until positions.size / 2) {
			bounds.include(positions[vertexIndex * 2], positions[vertexIndex * 2 + 1])
		}
	}

	/**
	 * Returns the mesh with positions of its own, which the brush that asked for it may still change.
	 *
	 * @return BrushMesh The copy.
	 */
	internal fun copy(): BrushMesh = BrushMesh(positions.copyOf(), topology, canMove, relaxGuides)

	/**
	 * Whether vertex [vertexIndex] is movable.
	 *
	 * @param Int vertexIndex The vertex index.
	 * @return Boolean True if movable.
	 */
	internal fun mayMove(vertexIndex: Int): Boolean = canMove == null || canMove[vertexIndex]

	/**
	 * Squared distance from vertex [vertexIndex] to ([x], [y]).
	 *
	 * @param Int   vertexIndex The vertex index.
	 * @param Float x           The query x coordinate.
	 * @param Float y           The query y coordinate.
	 * @return Float The squared distance.
	 */
	internal fun distanceSquaredTo(vertexIndex: Int, x: Float, y: Float): Float {
		val deltaX = positions[vertexIndex * 2] - x
		val deltaY = positions[vertexIndex * 2 + 1] - y

		return deltaX * deltaX + deltaY * deltaY
	}

	/**
	 * Returns the movable vertex nearest to ([x], [y]).
	 *
	 * @param Float         x      The query x coordinate.
	 * @param Float         y      The query y coordinate.
	 * @param BooleanArray? within Optional mask restricting candidates, or null for all vertices.
	 * @return Int The nearest vertex index (lowest index on ties), or -1 if none qualifies.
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
 * A connected component of one mesh, bounding the reach of a Connected Only stroke.
 *
 * @property Int          meshIndex Index of the mesh in the stroke's mesh list.
 * @property BooleanArray contains  Per-vertex membership mask for the component.
 */
class BrushPiece internal constructor(
	val meshIndex: Int,
	internal val contains: BooleanArray,
)

/**
 * Vertices of one mesh reached by a brush at a given position.
 *
 * @property Int        meshIndex     Index of the mesh in the stroke's mesh list.
 * @property IntArray   vertexIndices Reached vertex indices, in ascending order.
 * @property FloatArray strengths     Falloff weights in (0, 1] for each vertex, before applying brush strength.
 */
class BrushCoverage internal constructor(
	val meshIndex: Int,
	val vertexIndices: IntArray,
	val strengths: FloatArray,
)

/**
 * Returns the connected component containing the movable vertex nearest to ([x], [y]), for Connected Only strokes.
 *
 * @param List<BrushMesh> meshes The meshes in the stroke.
 * @param Float           x      The press x coordinate.
 * @param Float           y      The press y coordinate.
 * @return BrushPiece? The containing component regardless of distance, or null if no vertex is movable.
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
 * Computes the vertices and falloff weights reached by a brush centered at ([x], [y]) across all meshes.
 *
 * @param List<BrushMesh>     meshes  Meshes sharing a common coordinate space.
 * @param Float               x       Brush center x coordinate.
 * @param Float               y       Brush center y coordinate.
 * @param Float               radius  Brush radius.
 * @param ProportionalFalloff falloff Falloff curve from center to edge.
 * @param BrushPiece?         piece   When Connected Only is enabled, the component from [nearestPiece].  Only vertices
 *                                    connected to its nearest vertex via edges inside the brush are reached.  Null searches every mesh.
 * @return List<BrushCoverage> Coverage entries for reached meshes, in [meshes] order.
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

			// Negated comparison excludes vertices with non-finite coordinates.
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
 * Finds vertices inside the brush connected to [piece]'s nearest movable vertex via edges inside the brush.  Immovable
 * vertices still act as bridges to vertices beyond them.
 *
 * @param BrushMesh  mesh   The mesh containing [piece].
 * @param Float      x      Brush center x coordinate.
 * @param Float      y      Brush center y coordinate.
 * @param Float      radius Brush radius.
 * @param BrushPiece piece  The connected component.
 * @return BooleanArray Per-vertex reachability mask.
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