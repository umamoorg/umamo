package org.umamo.edit.modifier

import org.umamo.edit.ElementTopology
import org.umamo.edit.mesh.MeshTopologyEdit
import org.umamo.edit.mesh.VertexSource
import org.umamo.edit.mesh.editedMesh
import org.umamo.edit.mesh.remapPerVertex
import org.umamo.edit.mesh.withTopologyEdit
import org.umamo.geometry.packUndirectedPair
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

/** Per-mesh vertex limit after subdivision.  Each keyform stores a per-vertex offset, so each level uses roughly four times the memory of the previous one. */
internal const val SUBDIVIDE_VERTEX_LIMIT = 250_000

/** Combined vertex limit across all meshes targeted by a single Subdivide modifier, which on a part or deformer can span the entire puppet. */
internal const val SUBDIVIDE_TOTAL_VERTEX_LIMIT = 3_000_000

/**
 * Inserts a midpoint vertex on every edge, splitting each triangle into four so meshes deform more smoothly under
 * curved warps and multi-bone skins.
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
 * Refuses to subdivide [meshes] when their combined vertex count would exceed [vertexLimit].
 *
 * @param List<DrawableMesh> meshes      Meshes reached by the Subdivide modifier.
 * @param Int                levelCount  Number of subdivision levels.
 * @param Int                vertexLimit Maximum combined vertex count.
 * @return ModifierResult.Refused? Refusal result, or null if within the limit.
 */
internal fun refusalOfTotal(meshes: List<DrawableMesh>, levelCount: Int, vertexLimit: Int): ModifierResult.Refused? {
	// A mesh exceeding the per-mesh limit is skipped unchanged, so it contributes its current vertex count.
	val total = meshes.sumOf { mesh -> subdividedVertexCount(mesh, levelCount).takeIf { count -> count <= SUBDIVIDE_VERTEX_LIMIT } ?: mesh.vertexCount.toLong() }

	return if (total > vertexLimit) ModifierResult.Refused("notice.modifier.subdivide.tooManyVerticesTogether", listOf(vertexLimit.toString())) else null
}

/**
 * Subdivides one mesh by the configured level count, or refuses it entirely if it cannot complete all levels.
 *
 * @param ModifierInput input Target geometry and modifier settings.
 * @return ModifierResult The subdivided geometry, or a refusal explaining why it was skipped.
 */
private fun subdivide(input: ModifierInput): ModifierResult {
	val levels =
		subdivisionLevels(input.geometry.mesh, subdivideLevels.readFrom(input.settings), SUBDIVIDE_VERTEX_LIMIT)
			?: return ModifierResult.Refused("notice.modifier.subdivide.tooManyVertices", listOf(SUBDIVIDE_VERTEX_LIMIT.toString()))
	val subdivided = input.geometry.subdivided(levels, input.restsOf) ?: return ModifierResult.Refused("notice.modifier.subdivide.outOfReach")

	return ModifierResult.Modified(subdivided, midpointEnds = levels.fold(IntArray(0)) { ends, level -> ends + level.midpointEnds })
}

/**
 * Topology of one subdivision level, computed solely from triangle and edge indices independently of vertex positions.
 *
 * @property IntArray midpointEnds Endpoint vertex pairs for each new midpoint vertex, appended after prior vertices.
 * @property IntArray indices      Triangle indices after this level; each triangle's four children replace it in place.
 * @property IntArray looseEdges   Loose edges remaining after this level.
 */
internal class SubdivisionLevel(
	val midpointEnds: IntArray,
	val indices: IntArray,
	val looseEdges: IntArray,
) {
	/**
	 * Maps each vertex after this level back to its source vertices before this level.
	 *
	 * @param Int vertexCount Vertex count before this level.
	 * @return List<VertexSource> Sources for prior vertices followed by midpoint sources.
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
 * Precomputes the topology of each subdivision level for [mesh] without modifying vertex data.
 *
 * @param DrawableMesh mesh        Target mesh.
 * @param Int          levelCount  Number of subdivision levels.
 * @param Int          vertexLimit Maximum permitted vertex count.
 * @return List<SubdivisionLevel>? Ordered levels, an empty list for a mesh with no edges, or null if the result exceeds [vertexLimit].
 */
internal fun subdivisionLevels(mesh: DrawableMesh, levelCount: Int, vertexLimit: Int): List<SubdivisionLevel>? {
	val levels = ArrayList<SubdivisionLevel>(levelCount)
	var topology = ElementTopology.ofMesh(mesh)

	// Reject oversized meshes upfront because cost grows roughly fourfold per level.
	if (subdividedVertexCount(topology, levelCount) > vertexLimit) {
		return null
	}

	while (levels.size < levelCount) {
		val edgeEndpoints = topology.edgeEndpoints
		val edgeCount = edgeEndpoints.size / 2

		if (edgeCount == 0) {
			break
		}

		val midpointBySide = HashMap<Long, Int>(edgeEndpoints.size)

		for (edgeIndex in 0 until edgeCount) {
			midpointBySide[packUndirectedPair(edgeEndpoints[edgeIndex * 2], edgeEndpoints[edgeIndex * 2 + 1])] = topology.vertexCount + edgeIndex
		}

		val level = SubdivisionLevel(edgeEndpoints, splitTriangles(topology.faceCorners, midpointBySide), splitEdges(topology.looseEdges, midpointBySide))
		levels.add(level)
		topology = ElementTopology(topology.vertexCount + edgeCount, level.indices, cornersPerFace = 3, level.looseEdges)
	}

	return levels
}

/**
 * Estimates the vertex count of [mesh] after [levelCount] subdivisions.
 *
 * @param DrawableMesh mesh       Target mesh.
 * @param Int          levelCount Number of subdivision levels.
 * @return Long Exact vertex count, or slightly higher when duplicate triangles share the same corners.
 */
fun subdividedVertexCount(mesh: DrawableMesh, levelCount: Int): Long = subdividedVertexCount(ElementTopology.ofMesh(mesh), levelCount)

/**
 * Estimates the vertex count of a triangle mesh after [levelCount] subdivisions, sharing edges the caller already built.
 *
 * @param ElementTopology topology   The mesh's topology.
 * @param Int             levelCount Number of subdivision levels.
 * @return Long Exact vertex count, or slightly higher when duplicate triangles share the same corners.
 */
private fun subdividedVertexCount(topology: ElementTopology, levelCount: Int): Long {
	var vertexCount = topology.vertexCount.toLong()
	var edgeCount = topology.edgeEndpoints.size / 2L
	var triangleCount = topology.faceCount.toLong()

	repeat(levelCount) {
		vertexCount += edgeCount
		// Each edge splits into two, and each triangle adds three interior edges for its center sub-triangle.
		edgeCount = edgeCount * 2 + triangleCount * 3
		triangleCount *= 4
	}

	return vertexCount
}

/**
 * Splits each triangle into three corner sub-triangles and one center sub-triangle, preserving winding order.
 *
 * @param IntArray       indices        Source triangle indices.
 * @param Map<Long, Int> midpointBySide Midpoint vertex index for each edge, keyed by [packUndirectedPair].
 * @return IntArray Subdivided triangle indices.
 */
private fun splitTriangles(indices: IntArray, midpointBySide: Map<Long, Int>): IntArray {
	val split = IntArray(indices.size * 4)

	for (triangleStart in indices.indices step 3) {
		val first = indices[triangleStart]
		val second = indices[triangleStart + 1]
		val third = indices[triangleStart + 2]
		val firstToSecond = midpointBySide.getValue(packUndirectedPair(first, second))
		val secondToThird = midpointBySide.getValue(packUndirectedPair(second, third))
		val thirdToFirst = midpointBySide.getValue(packUndirectedPair(third, first))

		// The triangle at each corner in turn, then the middle one.
		intArrayOf(first, firstToSecond, thirdToFirst, firstToSecond, second, secondToThird, thirdToFirst, secondToThird, third, firstToSecond, secondToThird, thirdToFirst)
			.copyInto(split, triangleStart * 4)
	}

	return split
}

/**
 * Splits each loose edge into two segments meeting at its midpoint.
 *
 * @param IntArray       looseEdges     Source loose-edge endpoint pairs.
 * @param Map<Long, Int> midpointBySide Midpoint vertex index for each edge, keyed by [packUndirectedPair].
 * @return IntArray Split loose-edge pairs, low vertex index first.
 */
private fun splitEdges(looseEdges: IntArray, midpointBySide: Map<Long, Int>): IntArray =
	IntArray(looseEdges.size * 2) { slot ->
		// Each original endpoint pairs with the midpoint, which always has the higher index.
		val end = slot / 2

		if (slot % 2 == 0) {
			looseEdges[end]
		} else {
			midpointBySide.getValue(packUndirectedPair(looseEdges[end], looseEdges[end xor 1]))
		}
	}

/**
 * Applies [levels] to this geometry, linearly interpolating base positions, default form, UVs, keyforms,
 * blend shapes, and skin weights at each midpoint.
 *
 * @param List<SubdivisionLevel> levels  Precomputed levels matching this geometry's mesh.
 * @param Function               restsOf Rest positions for this geometry's vertices, matching [ModifierInput.restsOf].
 * @return DrawableGeometry? The subdivided geometry, [this] if [levels] is empty, or null if a cross-deformer edge lacks rest positions.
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
				// The evaluator only supplies rests for the original vertices, so interpolate midpoints across prior levels.
				val given = givenRests.getOrPut(deformerId) { restsOf(deformerId)?.takeIf { rests -> rests.size == mesh.positions.size } }

				earlierSources.fold(given) { rests, earlier -> rests?.let { remapPerVertex(rests, earlier, rests.size / 2) } }
			} ?: return null
		earlierSources.add(sources)
	}

	return geometry
}