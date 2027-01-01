package org.umamo.edit.modifier

import org.umamo.edit.ElementTopology
import org.umamo.edit.mesh.MeshTopologyEdit
import org.umamo.edit.mesh.VertexSource
import org.umamo.edit.mesh.editedMesh
import org.umamo.edit.mesh.remapPerVertex
import org.umamo.edit.mesh.withTopologyEdit
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.modifier.ModifierInput
import org.umamo.runtime.modifier.ModifierKind
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierOwnerKind
import org.umamo.runtime.modifier.ModifierResult
import org.umamo.runtime.modifier.ModifierSetting

/** How many times every triangle is split into four. */
val subdivideLevels = ModifierSetting.Whole("levels", default = 1, range = 1..4)

/** The most vertices a mesh may have once subdivided.  Every keyform holds an offset per vertex, so each level takes about four times the memory of the one before. */
internal const val SUBDIVIDE_VERTEX_LIMIT = 250_000

/** The most vertices all the meshes of one Subdivide may have together, since one on a part or a deformer can reach a whole puppet. */
internal const val SUBDIVIDE_TOTAL_VERTEX_LIMIT = 3_000_000

/**
 * Puts a vertex in the middle of every edge, so each triangle becomes four.  A mesh under a bent warp or on several
 * bones then follows the bend instead of cutting across it.
 */
val subdivideKind =
	ModifierKind(
		ModifierKindId("umamo.subdivide"),
		ModifierOwnerKind.entries.toSet(),
		listOf(subdivideLevels),
		refusal = { meshes, settings -> refusalOfTotal(meshes, subdivideLevels.readFrom(settings), SUBDIVIDE_TOTAL_VERTEX_LIMIT) },
		modify = ::subdivide,
	)

/**
 * Refuses to subdivide any of [meshes] when they would have too many vertices together.
 *
 * @param List<DrawableMesh> meshes      The meshes one Subdivide reaches.
 * @param Int                levelCount  How many levels it makes.
 * @param Int                vertexLimit The most vertices they may have together.
 * @return ModifierResult.Refused? The refusal, or null within the limit.
 */
internal fun refusalOfTotal(meshes: List<DrawableMesh>, levelCount: Int, vertexLimit: Int): ModifierResult.Refused? {
	// A mesh that is too large on its own is left as it is, and then counts as it is.
	val total = meshes.sumOf { mesh -> subdividedVertexCount(mesh, levelCount).takeIf { count -> count <= SUBDIVIDE_VERTEX_LIMIT } ?: mesh.vertexCount.toLong() }

	return if (total > vertexLimit) ModifierResult.Refused("notice.modifier.subdivide.tooManyVerticesTogether", listOf(vertexLimit.toString())) else null
}

/**
 * Subdivides one mesh, or refuses it whole rather than giving it fewer levels than asked for.
 *
 * @param ModifierInput input The mesh and the settings.
 * @return ModifierResult The subdivided mesh, or why it is left as it is.
 */
private fun subdivide(input: ModifierInput): ModifierResult {
	val levels =
		subdivisionLevels(input.geometry.mesh, subdivideLevels.readFrom(input.settings), SUBDIVIDE_VERTEX_LIMIT)
			?: return ModifierResult.Refused("notice.modifier.subdivide.tooManyVertices", listOf(SUBDIVIDE_VERTEX_LIMIT.toString()))
	val subdivided = input.geometry.subdivided(levels, input.restsOf) ?: return ModifierResult.Refused("notice.modifier.subdivide.outOfReach")

	return ModifierResult.Modified(subdivided, midpointEnds = levels.fold(IntArray(0)) { ends, level -> ends + level.midpointEnds })
}

/**
 * One level of subdividing a mesh, worked out from its triangles and edges alone, so it holds wherever the vertices are.
 *
 * @property IntArray midpointEnds The two vertices each new vertex lies between.  New vertices follow those of the level before.
 * @property IntArray indices      The triangles after this level.  The four made from one triangle take its place in the order.
 * @property IntArray looseEdges   The edges that belong to no triangle after this level.
 */
internal class SubdivisionLevel(
	val midpointEnds: IntArray,
	val indices: IntArray,
	val looseEdges: IntArray,
) {
	/**
	 * Where each vertex after this level comes from.
	 *
	 * @param Int vertexCount The vertex count before this level.
	 * @return List<VertexSource> One source per vertex: the vertices before this level, then the midpoints.
	 */
	fun vertexSources(vertexCount: Int): List<VertexSource> =
		List(vertexCount + midpointEnds.size / 2) { vertexIndex ->
			val midpoint = vertexIndex - vertexCount

			if (midpoint < 0) {
				VertexSource.FromOld(vertexIndex)
			} else {
				VertexSource.LerpOf(midpointEnds[midpoint * 2], midpointEnds[midpoint * 2 + 1], 0.5f)
			}
		}
}

/**
 * Works out every level of subdividing [mesh] before any of its data is touched.
 *
 * @param DrawableMesh mesh        The mesh.
 * @param Int          levelCount  How many levels to make.
 * @param Int          vertexLimit The most vertices the result may have.
 * @return List<SubdivisionLevel>? The levels in order, none for a mesh with no edges, or null past [vertexLimit].
 */
internal fun subdivisionLevels(mesh: DrawableMesh, levelCount: Int, vertexLimit: Int): List<SubdivisionLevel>? {
	val levels = ArrayList<SubdivisionLevel>(levelCount)
	var vertexCount = mesh.vertexCount
	var indices = mesh.indices
	var looseEdges = mesh.looseEdges

	// Each level takes about four times as long as the one before, so a mesh that is too large is refused before the first.
	if (subdividedVertexCount(mesh, levelCount) > vertexLimit) {
		return null
	}

	while (levels.size < levelCount) {
		val edgeEndpoints = ElementTopology(vertexCount, indices, cornersPerFace = 3, looseEdges).edgeEndpoints
		val edgeCount = edgeEndpoints.size / 2

		if (edgeCount == 0) {
			break
		}

		val midpointBySide = HashMap<Long, Int>(edgeEndpoints.size)

		for (edgeIndex in 0 until edgeCount) {
			midpointBySide[ElementTopology.sideKey(edgeEndpoints[edgeIndex * 2], edgeEndpoints[edgeIndex * 2 + 1])] = vertexCount + edgeIndex
		}

		val level = SubdivisionLevel(edgeEndpoints, splitTriangles(indices, midpointBySide), splitEdges(looseEdges, midpointBySide))
		levels.add(level)
		vertexCount += edgeCount
		indices = level.indices
		looseEdges = level.looseEdges
	}

	return levels
}

/**
 * How many vertices a mesh has once subdivided.
 *
 * @param DrawableMesh mesh       The mesh.
 * @param Int          levelCount The number of levels.
 * @return Long The count, or a little over it where two triangles have the same corners.
 */
internal fun subdividedVertexCount(mesh: DrawableMesh, levelCount: Int): Long {
	var vertexCount = mesh.vertexCount.toLong()
	var edgeCount = ElementTopology.ofMesh(mesh).edgeEndpoints.size / 2L
	var triangleCount = mesh.indices.size / 3L

	repeat(levelCount) {
		vertexCount += edgeCount
		// Every edge becomes two, and every triangle gains the three sides of its middle one.
		edgeCount = edgeCount * 2 + triangleCount * 3
		triangleCount *= 4
	}

	return vertexCount
}

/**
 * Splits every triangle into one at each corner and one in the middle, all wound as it was.
 *
 * @param IntArray       indices        The triangles.
 * @param Map<Long, Int> midpointBySide The new vertex on each edge, by [ElementTopology.sideKey].
 * @return IntArray The split triangles.
 */
private fun splitTriangles(indices: IntArray, midpointBySide: Map<Long, Int>): IntArray {
	val split = IntArray(indices.size * 4)

	for (triangleStart in indices.indices step 3) {
		val first = indices[triangleStart]
		val second = indices[triangleStart + 1]
		val third = indices[triangleStart + 2]
		val firstToSecond = midpointBySide.getValue(ElementTopology.sideKey(first, second))
		val secondToThird = midpointBySide.getValue(ElementTopology.sideKey(second, third))
		val thirdToFirst = midpointBySide.getValue(ElementTopology.sideKey(third, first))

		// The triangle at each corner in turn, then the middle one.
		intArrayOf(first, firstToSecond, thirdToFirst, firstToSecond, second, secondToThird, thirdToFirst, secondToThird, third, firstToSecond, secondToThird, thirdToFirst)
			.copyInto(split, triangleStart * 4)
	}

	return split
}

/**
 * Splits every loose edge in two.
 *
 * @param IntArray       looseEdges     Two vertices per edge.
 * @param Map<Long, Int> midpointBySide The new vertex on each edge, by [ElementTopology.sideKey].
 * @return IntArray The split edges, low vertex first.
 */
private fun splitEdges(looseEdges: IntArray, midpointBySide: Map<Long, Int>): IntArray =
	IntArray(looseEdges.size * 2) { slot ->
		// Each end makes one edge with the midpoint, whose index is always the higher.
		val end = slot / 2

		if (slot % 2 == 0) {
			looseEdges[end]
		} else {
			midpointBySide.getValue(ElementTopology.sideKey(looseEdges[end], looseEdges[end xor 1]))
		}
	}

/**
 * Carries a mesh and its per-vertex data through [levels]: every midpoint is halfway between its two ends in the base,
 * the default form, the texture coordinates, each keyform and blend shape, and the weights.
 *
 * @param List<SubdivisionLevel> levels  The levels, worked out from this geometry's mesh.
 * @param Function               restsOf Rest positions for this geometry's vertices, as [ModifierInput.restsOf] has them.
 * @return DrawableGeometry? The subdivided geometry, this one when there are no levels, or null when an edge joins two
 *                           deformers and one of them has no rest position for its vertex.
 */
internal fun DrawableGeometry.subdivided(levels: List<SubdivisionLevel>, restsOf: (DeformerId) -> FloatArray?): DrawableGeometry? {
	val givenRests = HashMap<DeformerId, FloatArray?>()
	val earlierSources = ArrayList<List<VertexSource>>(levels.size)
	var geometry = this

	for (level in levels) {
		val before = geometry.mesh
		val sources = level.vertexSources(before.vertexCount)
		val positions = remapPerVertex(before.positions, sources, before.vertexCount)
		val uvs = remapPerVertex(before.uvs, sources, before.vertexCount)
		val split = checkNotNull(editedMesh(before, positions, uvs, level.indices, level.looseEdges, sources)) { "one source per position" }

		geometry =
			geometry.withTopologyEdit(MeshTopologyEdit(split, sources)) { deformerId ->
				// The evaluator only knows the vertices it was given, so a midpoint rests halfway between its ends here too.
				val given = givenRests.getOrPut(deformerId) { restsOf(deformerId)?.takeIf { rests -> rests.size == mesh.positions.size } }

				earlierSources.fold(given) { rests, earlier -> rests?.let { remapPerVertex(rests, earlier, rests.size / 2) } }
			} ?: return null
		earlierSources.add(sources)
	}

	return geometry
}