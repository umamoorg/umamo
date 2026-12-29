package org.umamo.edit.clipboard

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.looseEdgesOf
import org.umamo.runtime.model.meshOf

/**
 * Copied vertices of one mesh, and the faces and edges copied with them.
 *
 * It says where the vertices were and holds nothing else of them: a paste ([vertexPasteInto]) takes their keys, weights,
 * and texture coordinates from the mesh it goes into, as that mesh is by then.
 *
 * @property DrawableId? drawableId      The drawable they were copied from, or null when that is not known ([vertexCopyFrom]).
 * @property IntArray    vertices        Their indices in its mesh, ascending.
 * @property FloatArray  world           Where each was drawn at the default pose: x right and z up, in [vertices]' order.
 * @property IntArray    triangles       The copied faces, three corners each, every corner as a place in [vertices].
 * @property IntArray    looseEdges      The copied edges that are a side of none of [triangles], two places in [vertices] each.
 * @property IntArray    meshIndices     Every triangle of that mesh at the copy.
 * @property IntArray    meshLooseEdges  Every loose edge of that mesh at the copy.
 * @property Int         meshVertexCount How many vertices the mesh had.
 * @property Float       worldOriginX    The world origin of the puppet they were copied from.
 * @property Float       worldOriginZ    That origin's z.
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
 * Copies vertices of a drawable's mesh, with some of the faces and edges between them.
 *
 * @param DrawableId drawableId The drawable.
 * @param IntArray   vertices   The vertices, in any order.
 * @param IntArray   triangles  The faces, three of [vertices] each.
 * @param IntArray   edges      The edges, two of [vertices] each.  Those of [triangles] may be among them.
 * @param FloatArray world      Where each vertex of the whole mesh is drawn at the default pose, x right and z up.
 * @return VertexCopy? The copy, or null when the mesh has none of [vertices].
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
 * Copied vertices put together again from what was saved of them without the mesh they are from.  They are numbered as a
 * mesh of their own, and can only be pasted into another puppet.
 *
 * @param FloatArray world        Where each was drawn at the default pose, x right and z up.
 * @param IntArray   triangles    The faces, three places in [world] each.
 * @param IntArray   looseEdges   The edges that are a side of none of [triangles], two places in [world] each.
 * @param Float      worldOriginX The world origin of the puppet they were copied from.
 * @param Float      worldOriginZ That origin's z.
 * @return VertexCopy? The copy, or null when there are no vertices, or a face or an edge names one that is not there.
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
 * Whether the copied vertices still have the indices in [mesh] that they were copied under.  What adds vertices, such as
 * Duplicate, puts them after the others and leaves every triangle and loose edge in place.  What removes some numbers the
 * rest anew.
 *
 * @param DrawableMesh mesh The mesh of the drawable they were copied from, as it is now.
 * @return Boolean True when they do.
 */
fun VertexCopy.hasIndicesOf(mesh: DrawableMesh): Boolean =
	mesh.vertexCount >= meshVertexCount && mesh.indices.startsWith(meshIndices) && mesh.looseEdges.startsWith(meshLooseEdges)

/**
 * Whether this array begins with all of another.
 *
 * @param IntArray start The other array.
 * @return Boolean True when it does.
 */
private fun IntArray.startsWith(start: IntArray): Boolean = size >= start.size && start.indices.all { index -> this[index] == start[index] }