package org.umamo.edit.clipboard

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.meshOf

/**
 * Copied vertices of one mesh, and the faces copied with them.
 *
 * It says where the vertices were and holds nothing else of them: a paste takes their keys, weights, and texture
 * coordinates from the mesh it goes into, as that mesh is by then.
 *
 * @property DrawableId drawableId      The drawable they were copied from.
 * @property IntArray   vertices        Their indices in its mesh, ascending.
 * @property FloatArray world           Where each was drawn at the default pose: x right and z up, in [vertices]' order.
 * @property IntArray   triangles       The copied faces, three corners each, every corner as a place in [vertices].
 * @property IntArray   meshIndices     Every triangle of that mesh at the copy.
 * @property Int        meshVertexCount How many vertices the mesh had.
 * @property Float      worldOriginX    The world origin of the puppet they were copied from.
 * @property Float      worldOriginZ    That origin's z.
 */
class VertexCopy(
	val drawableId: DrawableId,
	val vertices: IntArray,
	val world: FloatArray,
	val triangles: IntArray,
	val meshIndices: IntArray,
	val meshVertexCount: Int,
	val worldOriginX: Float,
	val worldOriginZ: Float,
)

/**
 * Copies vertices of a drawable's mesh, with some of the faces over them.
 *
 * @param DrawableId drawableId The drawable.
 * @param IntArray   vertices   The vertices, in any order.
 * @param IntArray   triangles  The faces, three of [vertices] each.
 * @param FloatArray world      Where each vertex of the whole mesh is drawn at the default pose, x right and z up.
 * @return VertexCopy? The copy, or null when the mesh has none of [vertices].
 */
fun PuppetModel.vertexCopyOf(drawableId: DrawableId, vertices: IntArray, triangles: IntArray, world: FloatArray): VertexCopy? {
	val mesh = meshOf(drawableId) ?: return null
	val copied = vertices.filter { vertexIndex -> vertexIndex in 0 until mesh.vertexCount }.distinct().sorted()

	if (copied.isEmpty()) {
		return null
	}

	val placeByVertex = copied.withIndex().associate { (place, vertexIndex) -> vertexIndex to place }

	return VertexCopy(
		drawableId = drawableId,
		vertices = copied.toIntArray(),
		world = FloatArray(copied.size * 2) { component -> world[copied[component / 2] * 2 + component % 2] },
		triangles = IntArray(triangles.size) { corner -> placeByVertex.getValue(triangles[corner]) },
		meshIndices = mesh.indices,
		meshVertexCount = mesh.vertexCount,
		worldOriginX = worldOriginX,
		worldOriginZ = worldOriginZ,
	)
}

/**
 * Whether the copied vertices still have the indices in [mesh] that they were copied under.  What adds vertices, such as
 * Duplicate, puts them after the others and leaves every triangle in place.  What removes some numbers the rest anew.
 *
 * @param DrawableMesh mesh The mesh of the drawable they were copied from, as it is now.
 * @return Boolean True when they do.
 */
fun VertexCopy.hasIndicesOf(mesh: DrawableMesh): Boolean =
	mesh.vertexCount >= meshVertexCount && mesh.indices.size >= meshIndices.size && meshIndices.indices.all { corner -> mesh.indices[corner] == meshIndices[corner] }