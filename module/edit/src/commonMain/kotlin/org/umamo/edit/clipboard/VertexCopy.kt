package org.umamo.edit.clipboard

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.looseEdgesOf
import org.umamo.runtime.model.meshOf

/**
 * Copied vertices, triangles, and loose edges from one mesh.  Stores only positions and topology; paste
 * ([vertexPasteInto]) derives keys, weights, and UVs from the destination mesh.
 *
 * @property DrawableId? drawableId      Source drawable id, or null when reconstructed by [vertexCopyFrom].
 * @property IntArray    vertices        Source vertex indices, sorted ascending.
 * @property FloatArray  world           Default-pose world positions (x right, z up) in [vertices]' order.
 * @property IntArray    triangles       Triangle indices referencing positions in [vertices].
 * @property IntArray    looseEdges      Non-triangle edge indices referencing positions in [vertices].
 * @property IntArray    meshIndices     Source mesh triangle indices at copy time.
 * @property IntArray    meshLooseEdges  Source mesh loose-edge indices at copy time.
 * @property Int         meshVertexCount Source mesh vertex count at copy time.
 * @property Float       worldOriginX    Source puppet world origin x.
 * @property Float       worldOriginZ    Source puppet world origin z.
 */
class VertexCopy(
	val drawableId: DrawableId?,
	val vertices: IntArray,
	val world: FloatArray,
	val triangles: IntArray,
	val looseEdges: IntArray,
	val meshIndices: IntArray,
	val meshLooseEdges: IntArray,
	val meshVertexCount: Int,
	val worldOriginX: Float,
	val worldOriginZ: Float,
)

/**
 * Copies vertices and selected faces/edges from a drawable's mesh.
 *
 * @param DrawableId drawableId Source drawable id.
 * @param IntArray   vertices   Vertex indices to copy.
 * @param IntArray   triangles  Triangle indices referencing [vertices].
 * @param IntArray   edges      Edge indices referencing [vertices]; triangle edges are filtered out.
 * @param FloatArray world      Default-pose world positions (x right, z up) for the full mesh.
 * @return VertexCopy? The copy, or null if no valid vertices exist.
 */
fun PuppetModel.vertexCopyOf(drawableId: DrawableId, vertices: IntArray, triangles: IntArray, edges: IntArray, world: FloatArray): VertexCopy? {
	val mesh = meshOf(drawableId) ?: return null
	val copied = vertices.filter { vertexIndex -> vertexIndex in 0 until mesh.vertexCount }.distinct().sorted()

	if (copied.isEmpty()) {
		return null
	}

	val placeByVertex = copied.withIndex().associate { (place, vertexIndex) -> vertexIndex to place }
	val copiedTriangles = IntArray(triangles.size) { corner -> placeByVertex.getValue(triangles[corner]) }
	val copiedEdges = IntArray(edges.size) { end -> placeByVertex.getValue(edges[end]) }

	return VertexCopy(
		drawableId = drawableId,
		vertices = copied.toIntArray(),
		world = FloatArray(copied.size * 2) { component -> world[copied[component / 2] * 2 + component % 2] },
		triangles = copiedTriangles,
		looseEdges = looseEdgesOf(copiedEdges, copiedTriangles, copied.size),
		meshIndices = mesh.indices,
		meshLooseEdges = mesh.looseEdges,
		meshVertexCount = mesh.vertexCount,
		worldOriginX = worldOriginX,
		worldOriginZ = worldOriginZ,
	)
}

/**
 * Reconstructs a [VertexCopy] from serialized geometry without source-mesh identity, for cross-document pasting.
 *
 * @param FloatArray world        Default-pose world positions (x right, z up).
 * @param IntArray   triangles    Triangle indices referencing positions in [world].
 * @param IntArray   looseEdges   Loose-edge indices referencing positions in [world].
 * @param Float      worldOriginX Source puppet world origin x.
 * @param Float      worldOriginZ Source puppet world origin z.
 * @return VertexCopy? Reconstructed copy, or null if input counts or indices are invalid.
 */
fun vertexCopyFrom(world: FloatArray, triangles: IntArray, looseEdges: IntArray, worldOriginX: Float, worldOriginZ: Float): VertexCopy? {
	val count = world.size / 2

	if (count == 0 || world.size % 2 != 0 || triangles.size % 3 != 0 || looseEdges.size % 2 != 0 || (triangles + looseEdges).any { place -> place !in 0 until count }) {
		return null
	}

	return VertexCopy(
		drawableId = null,
		vertices = IntArray(count) { place -> place },
		world = world,
		triangles = triangles,
		looseEdges = looseEdges,
		meshIndices = triangles,
		meshLooseEdges = looseEdges,
		meshVertexCount = count,
		worldOriginX = worldOriginX,
		worldOriginZ = worldOriginZ,
	)
}

/**
 * Returns whether [mesh] still has the same vertex indices, triangles, and loose edges as when this copy was taken.
 *
 * @param DrawableMesh mesh Current source mesh.
 * @return Boolean Whether the original indices remain valid.
 */
fun VertexCopy.hasIndicesOf(mesh: DrawableMesh): Boolean =
	mesh.vertexCount >= meshVertexCount && mesh.indices.startsWith(meshIndices) && mesh.looseEdges.startsWith(meshLooseEdges)

/**
 * Returns whether this array starts with all elements of [start].
 *
 * @param IntArray start Expected prefix.
 * @return Boolean Whether [start] is a prefix of this array.
 */
private fun IntArray.startsWith(start: IntArray): Boolean = size >= start.size && start.indices.all { index -> this[index] == start[index] }