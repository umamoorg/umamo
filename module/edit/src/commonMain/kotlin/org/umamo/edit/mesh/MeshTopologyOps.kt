package org.umamo.edit.mesh

import org.umamo.edit.MeshElement
import org.umamo.edit.MeshTopology
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.looseEdgesOf
import kotlin.math.abs

/** Threshold below which a cut parameter or crossing offset is treated as endpoint-coincident. */
private const val CUT_EPSILON = 1e-4f

/** Target position for a vertex merge's surviving vertex. */
enum class MergeTarget {
	AtCenter,
	AtFirst,
	AtLast,
}

/**
 * Pairs the replacement mesh edit with the post-edit selection elements returned by a topology op builder.
 *
 * @property MeshTopologyEdit edit        The mesh edit to commit.
 * @property Set<MeshElement> newElements Elements to select after the edit.
 */
class TopologyOpResult(
	val edit: MeshTopologyEdit,
	val newElements: Set<MeshElement>,
)

/**
 * Pure builders for mesh topology operations (duplicate, merge, rip, and connect).
 * Each returns a [TopologyOpResult] for [withMeshTopologyEdit], or null to refuse.
 */
object MeshTopologyOps {
	/**
	 * Duplicates [coveredVertices] and the given [triangles] and [edges] in place.
	 * Edges not belonging to a copied face are kept as loose edges.
	 *
	 * @param DrawableMesh mesh            The source mesh.
	 * @param Set<Int>     coveredVertices Vertex indices covered by the selection.
	 * @param IntArray     triangles       Face indices to duplicate (three vertices per face).
	 * @param IntArray     edges           Edge indices to duplicate (two vertices per edge).
	 * @return TopologyOpResult? The edit and copied-vertex selection, or null if nothing is covered.
	 */
	fun duplicateElements(mesh: DrawableMesh, coveredVertices: Set<Int>, triangles: IntArray, edges: IntArray): TopologyOpResult? {
		val orderedCovered = coveredVertices.filter { vertexIndex -> vertexIndex in 0 until mesh.vertexCount }.sorted()

		if (orderedCovered.isEmpty()) {
			return null
		}

		val oldCount = mesh.vertexCount
		val copyIndexByOld = HashMap<Int, Int>(orderedCovered.size)
		orderedCovered.forEachIndexed { copyOrdinal, oldIndex -> copyIndexByOld[oldIndex] = oldCount + copyOrdinal }

		val newCount = oldCount + orderedCovered.size
		val newPositions = FloatArray(newCount * 2)
		val newUvs = FloatArray(newCount * 2)
		mesh.positions.copyInto(newPositions)
		mesh.uvs.copyInto(newUvs, endIndex = minOf(mesh.uvs.size, newUvs.size))
		orderedCovered.forEachIndexed { copyOrdinal, oldIndex ->
			val newIndex = oldCount + copyOrdinal
			newPositions[newIndex * 2] = mesh.positions[oldIndex * 2]
			newPositions[newIndex * 2 + 1] = mesh.positions[oldIndex * 2 + 1]

			if (oldIndex * 2 + 1 < mesh.uvs.size) {
				newUvs[newIndex * 2] = mesh.uvs[oldIndex * 2]
				newUvs[newIndex * 2 + 1] = mesh.uvs[oldIndex * 2 + 1]
			}
		}

		val newIndices = mesh.indices + IntArray(triangles.size) { corner -> copyIndexByOld.getValue(triangles[corner]) }
		val newEdges = mesh.looseEdges + IntArray(edges.size) { end -> copyIndexByOld.getValue(edges[end]) }

		val sources = ArrayList<VertexSource>(newCount)

		for (oldIndex in 0 until oldCount) {
			sources.add(VertexSource.FromOld(oldIndex))
		}

		for (oldIndex in orderedCovered) {
			sources.add(VertexSource.FromOld(oldIndex))
		}

		val newElements = copyIndexByOld.values.map { copyIndex -> MeshElement.Vertex(copyIndex) }.toSet<MeshElement>()
		val newMesh = editedMesh(mesh, newPositions, newUvs, newIndices, newEdges, sources) ?: return null

		return TopologyOpResult(MeshTopologyEdit(newMesh, sources), newElements)
	}

	/**
	 * Merges [orderedVertices] into a single survivor appended after the unmerged vertices.
	 * Edges of collapsed triangles are preserved as loose edges where no remaining triangle uses them.
	 *
	 * @param DrawableMesh mesh            The source mesh.
	 * @param List<Int>    orderedVertices Vertices to merge, in selection order.
	 * @param MergeTarget  target          Where the surviving vertex lands.
	 * @return TopologyOpResult? The edit and survivor selection, or null if fewer than two valid vertices.
	 */
	fun mergeVertices(mesh: DrawableMesh, orderedVertices: List<Int>, target: MergeTarget): TopologyOpResult? {
		val merged = orderedVertices.filter { vertexIndex -> vertexIndex in 0 until mesh.vertexCount }.distinct()

		if (merged.size < 2) {
			return null
		}

		val mergedSet = merged.toSet()
		val oldCount = mesh.vertexCount
		val keptOld = (0 until oldCount).filter { oldIndex -> oldIndex !in mergedSet }
		val survivorIndex = keptOld.size
		val newCount = keptOld.size + 1

		val oldToNew = IntArray(oldCount) { -1 }
		keptOld.forEachIndexed { newIndex, oldIndex -> oldToNew[oldIndex] = newIndex }

		for (oldIndex in merged) {
			oldToNew[oldIndex] = survivorIndex
		}

		val newPositions = FloatArray(newCount * 2)
		val newUvs = FloatArray(newCount * 2)

		/**
		 * Reads an old vertex's U, or 0 when the mesh stores no UV for it.
		 *
		 * @param Int oldIndex The old vertex index.
		 * @return Float The U coordinate, or 0.
		 */
		fun uvX(oldIndex: Int): Float = if (oldIndex * 2 < mesh.uvs.size) mesh.uvs[oldIndex * 2] else 0f

		/**
		 * Reads an old vertex's V, or 0 when the mesh stores no UV for it.
		 *
		 * @param Int oldIndex The old vertex index.
		 * @return Float The V coordinate, or 0.
		 */
		fun uvY(oldIndex: Int): Float = if (oldIndex * 2 + 1 < mesh.uvs.size) mesh.uvs[oldIndex * 2 + 1] else 0f
		keptOld.forEachIndexed { newIndex, oldIndex ->
			newPositions[newIndex * 2] = mesh.positions[oldIndex * 2]
			newPositions[newIndex * 2 + 1] = mesh.positions[oldIndex * 2 + 1]
			newUvs[newIndex * 2] = uvX(oldIndex)
			newUvs[newIndex * 2 + 1] = uvY(oldIndex)
		}
		val survivorSource: VertexSource

		when (target) {
			MergeTarget.AtCenter -> {
				var sumX = 0f
				var sumY = 0f
				var sumU = 0f
				var sumV = 0f

				for (oldIndex in merged) {
					sumX += mesh.positions[oldIndex * 2]
					sumY += mesh.positions[oldIndex * 2 + 1]
					sumU += uvX(oldIndex)
					sumV += uvY(oldIndex)
				}

				newPositions[survivorIndex * 2] = sumX / merged.size
				newPositions[survivorIndex * 2 + 1] = sumY / merged.size
				newUvs[survivorIndex * 2] = sumU / merged.size
				newUvs[survivorIndex * 2 + 1] = sumV / merged.size
				survivorSource = VertexSource.AverageOf(merged)
			}

			MergeTarget.AtFirst, MergeTarget.AtLast -> {
				val keeper = if (target == MergeTarget.AtFirst) merged.first() else merged.last()
				newPositions[survivorIndex * 2] = mesh.positions[keeper * 2]
				newPositions[survivorIndex * 2 + 1] = mesh.positions[keeper * 2 + 1]
				newUvs[survivorIndex * 2] = uvX(keeper)
				newUvs[survivorIndex * 2 + 1] = uvY(keeper)
				survivorSource = VertexSource.FromOld(keeper)
			}
		}

		// Remap triangles onto the survivor; keep sides of collapsed triangles as loose edges.
		val newIndices = ArrayList<Int>(mesh.indices.size)
		val collapsedSides = ArrayList<Int>()
		val triangleCount = mesh.indices.size / 3

		for (triangleIndex in 0 until triangleCount) {
			val cornerA = oldToNew[mesh.indices[triangleIndex * 3]]
			val cornerB = oldToNew[mesh.indices[triangleIndex * 3 + 1]]
			val cornerC = oldToNew[mesh.indices[triangleIndex * 3 + 2]]

			if (cornerA != cornerB && cornerB != cornerC && cornerC != cornerA) {
				newIndices.add(cornerA)
				newIndices.add(cornerB)
				newIndices.add(cornerC)
			} else {
				collapsedSides.addAll(listOf(cornerA, cornerB, cornerB, cornerC, cornerC, cornerA))
			}
		}

		val sources = ArrayList<VertexSource>(newCount)

		for (oldIndex in keptOld) {
			sources.add(VertexSource.FromOld(oldIndex))
		}

		sources.add(survivorSource)
		val edges = IntArray(mesh.looseEdges.size) { end -> oldToNew[mesh.looseEdges[end]] } + collapsedSides
		val newMesh = editedMesh(mesh, newPositions, newUvs, newIndices.toIntArray(), edges, sources) ?: return null

		return TopologyOpResult(MeshTopologyEdit(newMesh, sources), setOf(MeshElement.Vertex(survivorIndex)))
	}

	/**
	 * Rips [coveredVertices] apart by duplicating each vertex that has incident elements on both
	 * sides of [takesCopy] and re-pointing the marked side at the copies.
	 *
	 * @param DrawableMesh mesh            The source mesh.
	 * @param Set<Int>     coveredVertices Vertex indices covered by the selection.
	 * @param Function     takesCopy       Returns true for triangles or loose edges that should move to the ripped copies.
	 * @return TopologyOpResult? The edit and copied-vertex selection, or null if no vertex can rip.
	 */
	fun ripElements(mesh: DrawableMesh, coveredVertices: Set<Int>, takesCopy: (IntArray) -> Boolean): TopologyOpResult? {
		val orderedCovered = coveredVertices.filter { vertexIndex -> vertexIndex in 0 until mesh.vertexCount }.sorted()

		if (orderedCovered.isEmpty()) {
			return null
		}

		val oldCount = mesh.vertexCount
		// Counts of incident triangles and loose edges assigned to the copy vs. kept side.
		val following = IntArray(oldCount)
		val staying = IntArray(oldCount)

		/**
		 * Marks elements using [takesCopy] and tallies incident counts on [following] and [staying].
		 *
		 * @param IntArray vertices Interleaved element vertex indices.
		 * @param Int      corners  Vertices per element.
		 * @return BooleanArray Per-element flag indicating assignment to the ripped copies.
		 */
		fun markedOf(vertices: IntArray, corners: Int): BooleanArray =
			BooleanArray(vertices.size / corners) { element ->
				val ends = vertices.copyOfRange(element * corners, (element + 1) * corners)
				val marked = takesCopy(ends)

				for (vertexIndex in ends) {
					if (marked) {
						following[vertexIndex]++
					} else {
						staying[vertexIndex]++
					}
				}

				marked
			}

		val triangleFollows = markedOf(mesh.indices, 3)
		val edgeFollows = markedOf(mesh.looseEdges, 2)
		// A vertex rips only when it has something on each side.
		val copyIndexByOld = LinkedHashMap<Int, Int>()

		for (oldIndex in orderedCovered) {
			if (following[oldIndex] > 0 && staying[oldIndex] > 0) {
				copyIndexByOld[oldIndex] = oldCount + copyIndexByOld.size
			}
		}

		if (copyIndexByOld.isEmpty()) {
			return null
		}

		val newCount = oldCount + copyIndexByOld.size
		val newPositions = FloatArray(newCount * 2)
		val newUvs = FloatArray(newCount * 2)
		mesh.positions.copyInto(newPositions)
		mesh.uvs.copyInto(newUvs, endIndex = minOf(mesh.uvs.size, newUvs.size))

		for ((oldIndex, copyIndex) in copyIndexByOld) {
			newPositions[copyIndex * 2] = mesh.positions[oldIndex * 2]
			newPositions[copyIndex * 2 + 1] = mesh.positions[oldIndex * 2 + 1]

			if (oldIndex * 2 + 1 < mesh.uvs.size) {
				newUvs[copyIndex * 2] = mesh.uvs[oldIndex * 2]
				newUvs[copyIndex * 2 + 1] = mesh.uvs[oldIndex * 2 + 1]
			}
		}

		val newIndices = IntArray(mesh.indices.size) { corner -> mesh.indices[corner].let { old -> if (triangleFollows[corner / 3]) copyIndexByOld[old] ?: old else old } }
		val edges = IntArray(mesh.looseEdges.size) { end -> mesh.looseEdges[end].let { old -> if (edgeFollows[end / 2]) copyIndexByOld[old] ?: old else old } }

		val sources = ArrayList<VertexSource>(newCount)

		for (oldIndex in 0 until oldCount) {
			sources.add(VertexSource.FromOld(oldIndex))
		}

		for (oldIndex in copyIndexByOld.keys) {
			sources.add(VertexSource.FromOld(oldIndex))
		}

		val newElements = copyIndexByOld.values.map { copyIndex -> MeshElement.Vertex(copyIndex) }.toSet<MeshElement>()
		val newMesh = editedMesh(mesh, newPositions, newUvs, newIndices, edges, sources) ?: return null

		return TopologyOpResult(MeshTopologyEdit(newMesh, sources), newElements)
	}

	/**
	 * Connects [vertexA] and [vertexB] with a straight cut, splitting crossed edges and retriangulating
	 * crossed triangles.  Uncovered stretches become loose edges.  Returns null when no edge is crossed,
	 * an edge already exists, or the crossing pattern is unsupported.
	 *
	 * @param DrawableMesh mesh    The source mesh.
	 * @param Int          vertexA First cut endpoint.
	 * @param Int          vertexB Second cut endpoint.
	 * @return TopologyOpResult? The edit and cut-path selection, or null if refused.
	 */
	fun connectVertices(mesh: DrawableMesh, vertexA: Int, vertexB: Int): TopologyOpResult? {
		val vertexCount = mesh.vertexCount

		if (vertexA == vertexB || vertexA !in 0 until vertexCount || vertexB !in 0 until vertexCount) {
			return null
		}

		if (MeshTopology.uniqueEdges(mesh.indices).contains(MeshElement.Edge.of(vertexA, vertexB))) {
			return null
		}

		val startX = mesh.positions[vertexA * 2]
		val startY = mesh.positions[vertexA * 2 + 1]
		val endX = mesh.positions[vertexB * 2]
		val endY = mesh.positions[vertexB * 2 + 1]

		// One crossing per unique edge, shared by both triangles on that edge.
		val crossingByEdge = LinkedHashMap<MeshElement.Edge, Int>()
		val crossingSources = ArrayList<VertexSource.LerpOf>()

		for (edge in MeshTopology.uniqueEdges(mesh.indices)) {
			if (edge.endpointLow == vertexA || edge.endpointLow == vertexB || edge.endpointHigh == vertexA || edge.endpointHigh == vertexB) {
				continue
			}

			val crossing =
				properSegmentCrossing(
					startX,
					startY,
					endX,
					endY,
					mesh.positions[edge.endpointLow * 2],
					mesh.positions[edge.endpointLow * 2 + 1],
					mesh.positions[edge.endpointHigh * 2],
					mesh.positions[edge.endpointHigh * 2 + 1],
				) ?: continue
			crossingByEdge[edge] = vertexCount + crossingSources.size
			crossingSources.add(VertexSource.LerpOf(edge.endpointLow, edge.endpointHigh, crossing))
		}

		if (crossingByEdge.isEmpty()) {
			return null
		}

		val newCount = vertexCount + crossingSources.size
		val newPositions = FloatArray(newCount * 2)
		val newUvs = FloatArray(newCount * 2)
		mesh.positions.copyInto(newPositions)
		mesh.uvs.copyInto(newUvs, endIndex = minOf(mesh.uvs.size, newUvs.size))
		crossingSources.forEachIndexed { crossingOrdinal, source ->
			val newIndex = vertexCount + crossingOrdinal
			val fraction = source.fraction
			newPositions[newIndex * 2] = mesh.positions[source.oldA * 2] + (mesh.positions[source.oldB * 2] - mesh.positions[source.oldA * 2]) * fraction
			newPositions[newIndex * 2 + 1] =
				mesh.positions[source.oldA * 2 + 1] + (mesh.positions[source.oldB * 2 + 1] - mesh.positions[source.oldA * 2 + 1]) * fraction

			if (source.oldA * 2 + 1 < mesh.uvs.size && source.oldB * 2 + 1 < mesh.uvs.size) {
				newUvs[newIndex * 2] = mesh.uvs[source.oldA * 2] + (mesh.uvs[source.oldB * 2] - mesh.uvs[source.oldA * 2]) * fraction
				newUvs[newIndex * 2 + 1] = mesh.uvs[source.oldA * 2 + 1] + (mesh.uvs[source.oldB * 2 + 1] - mesh.uvs[source.oldA * 2 + 1]) * fraction
			}
		}

		// Retriangulate the crossed triangles; refuse on any pattern the split rules do not cover.
		val newIndices = ArrayList<Int>(mesh.indices.size + crossingSources.size * 6)
		val stretchesOverFaces = ArrayList<IntArray>()
		val triangleCount = mesh.indices.size / 3

		for (triangleIndex in 0 until triangleCount) {
			val corners = intArrayOf(mesh.indices[triangleIndex * 3], mesh.indices[triangleIndex * 3 + 1], mesh.indices[triangleIndex * 3 + 2])
			val crossedSlots = ArrayList<Int>(2)
			val crossingIndices = ArrayList<Int>(2)

			for (cornerSlot in 0 until 3) {
				val edge = MeshElement.Edge.of(corners[cornerSlot], corners[(cornerSlot + 1) % 3])
				val crossingIndex = crossingByEdge[edge]

				if (crossingIndex != null) {
					crossedSlots.add(cornerSlot)
					crossingIndices.add(crossingIndex)
				}
			}

			val hasEndpointCorner = corners.contains(vertexA) || corners.contains(vertexB)

			when {
				crossedSlots.isEmpty() -> {
					newIndices.add(corners[0])
					newIndices.add(corners[1])
					newIndices.add(corners[2])
				}

				// The cut enters at an endpoint corner and exits through the opposite edge: a two-way fan.
				crossedSlots.size == 1 && hasEndpointCorner -> {
					val slot = crossedSlots[0]
					val crossing = crossingIndices[0]
					val apex = corners[(slot + 2) % 3]

					if (apex != vertexA && apex != vertexB) {
						// Crossing lies on an edge whose opposite corner is neither cut endpoint.
						return null
					}

					stretchesOverFaces.add(intArrayOf(apex, crossing))
					newIndices.add(apex)
					newIndices.add(corners[slot])
					newIndices.add(crossing)
					newIndices.add(apex)
					newIndices.add(crossing)
					newIndices.add(corners[(slot + 1) % 3])
				}

				// The cut passes straight through two crossed edges sharing a corner - one triangle at that
				// corner plus a fan over the remaining quad.
				crossedSlots.size == 2 -> {
					val slotFirst = crossedSlots[0]
					val slotSecond = crossedSlots[1]
					val crossingFirst = crossingIndices[0]
					val crossingSecond = crossingIndices[1]
					// The corner both crossed edges share.
					val sharedCorner =
						when {
							slotFirst == 0 && slotSecond == 1 -> 1
							slotFirst == 1 && slotSecond == 2 -> 2
							slotFirst == 0 && slotSecond == 2 -> 0
							else -> return null
						}
					val previousCorner = corners[(sharedCorner + 2) % 3]
					val nextCorner = corners[(sharedCorner + 1) % 3]
					// Distinguish entering vs. leaving edge crossings around the shared corner in winding order.
					val firstLeaves = slotFirst == sharedCorner
					val entering = if (firstLeaves) crossingSecond else crossingFirst
					val leaving = if (firstLeaves) crossingFirst else crossingSecond

					stretchesOverFaces.add(intArrayOf(entering, leaving))
					newIndices.add(corners[sharedCorner])
					newIndices.add(leaving)
					newIndices.add(entering)
					newIndices.add(entering)
					newIndices.add(leaving)
					newIndices.add(nextCorner)
					newIndices.add(entering)
					newIndices.add(nextCorner)
					newIndices.add(previousCorner)
				}

				else -> {
					return null
				}
			}
		}

		val sources = ArrayList<VertexSource>(newCount)

		for (oldIndex in 0 until vertexCount) {
			sources.add(VertexSource.FromOld(oldIndex))
		}

		sources.addAll(crossingSources)
		val newElements =
			buildSet<MeshElement> {
				add(MeshElement.Vertex(vertexA))
				add(MeshElement.Vertex(vertexB))

				for (crossingIndex in crossingByEdge.values) {
					add(MeshElement.Vertex(crossingIndex))
				}
			}
		val keptEdges = mesh.looseEdges.toList().chunked(2).filterNot { (low, high) -> low == minOf(vertexA, vertexB) && high == maxOf(vertexA, vertexB) }.flatten()
		val edges = keptEdges + stretchesOverNoFace(newPositions, vertexA, vertexB, stretchesOverFaces)
		val newMesh = editedMesh(mesh, newPositions, newUvs, newIndices.toIntArray(), edges.toIntArray(), sources) ?: return null

		return TopologyOpResult(MeshTopologyEdit(newMesh, sources), newElements)
	}

	/**
	 * Finds stretches of the cut segment not covered by any triangle, returned as vertex-index pairs.
	 * Walks along the cut parameter so overlapping triangles are merged accurately.
	 *
	 * @param FloatArray     positions Interleaved vertex positions of the cut mesh.
	 * @param Int            vertexA   First cut endpoint.
	 * @param Int            vertexB   Second cut endpoint.
	 * @param List<IntArray> covered   Triangle-covered stretches as vertex-index pairs.
	 * @return List<Int> Interleaved endpoint pairs for uncovered stretches.
	 */
	private fun stretchesOverNoFace(positions: FloatArray, vertexA: Int, vertexB: Int, covered: List<IntArray>): List<Int> {
		val cutX = positions[vertexB * 2] - positions[vertexA * 2]
		val cutY = positions[vertexB * 2 + 1] - positions[vertexA * 2 + 1]

		/**
		 * How far along the cut a vertex on it is.
		 *
		 * @param Int vertexIndex The vertex.
		 * @return Float The share of the cut before it, 0 at the first endpoint and 1 at the second.
		 */
		fun along(vertexIndex: Int): Float =
			((positions[vertexIndex * 2] - positions[vertexA * 2]) * cutX + (positions[vertexIndex * 2 + 1] - positions[vertexA * 2 + 1]) * cutY) / (cutX * cutX + cutY * cutY)

		val open = ArrayList<Int>()
		var reached = vertexA

		for ((start, end) in covered.map { ends -> ends.sortedBy(::along) }.sortedBy { (start, _) -> along(start) } + listOf(listOf(vertexB, vertexB))) {
			if (along(start) > along(reached) + CUT_EPSILON) {
				open.add(reached)
				open.add(start)
			}

			if (along(end) > along(reached)) {
				reached = end
			}
		}

		return open
	}

	/**
	 * Returns the crossing parameter along the edge when the two segments properly intersect
	 * strictly inside both endpoints, or null otherwise.
	 *
	 * @param Float startX     Segment start x.
	 * @param Float startY     Segment start y.
	 * @param Float endX       Segment end x.
	 * @param Float endY       Segment end y.
	 * @param Float edgeStartX Edge start x.
	 * @param Float edgeStartY Edge start y.
	 * @param Float edgeEndX   Edge end x.
	 * @param Float edgeEndY   Edge end y.
	 * @return Float? Edge interpolation parameter at the crossing, or null.
	 */
	private fun properSegmentCrossing(
		startX: Float,
		startY: Float,
		endX: Float,
		endY: Float,
		edgeStartX: Float,
		edgeStartY: Float,
		edgeEndX: Float,
		edgeEndY: Float,
	): Float? {
		val segmentX = endX - startX
		val segmentY = endY - startY
		val edgeX = edgeEndX - edgeStartX
		val edgeY = edgeEndY - edgeStartY
		val denominator = segmentX * edgeY - segmentY * edgeX

		if (abs(denominator) < 1e-6f) {
			return null
		}

		val betweenX = edgeStartX - startX
		val betweenY = edgeStartY - startY
		val segmentT = (betweenX * edgeY - betweenY * edgeX) / denominator
		val edgeT = (betweenX * segmentY - betweenY * segmentX) / denominator

		if (segmentT <= CUT_EPSILON || segmentT >= 1f - CUT_EPSILON || edgeT <= CUT_EPSILON || edgeT >= 1f - CUT_EPSILON) {
			return null
		}

		return edgeT
	}
}

/**
 * Builds the replacement mesh for a topology op, remapping the base and the default form through [sources].
 * Returns null if [sources] does not match the vertex count of [newPositions].
 *
 * @param DrawableMesh       mesh         The mesh before the op.
 * @param FloatArray         newPositions New canvas positions (two floats per vertex).
 * @param FloatArray         newUvs       New texture coordinates.
 * @param IntArray           newIndices   New triangle indices.
 * @param IntArray           edges        Candidate loose edges (two vertices each); triangle edges are stripped by [looseEdgesOf].
 * @param List<VertexSource> sources      One source per new vertex.
 * @return DrawableMesh? The replacement mesh, or null on count mismatch.
 */
internal fun editedMesh(mesh: DrawableMesh, newPositions: FloatArray, newUvs: FloatArray, newIndices: IntArray, edges: IntArray, sources: List<VertexSource>): DrawableMesh? {
	if (sources.size * 2 != newPositions.size) {
		return null
	}

	val newLocal =
		if (mesh.localPositions === mesh.positions) {
			newPositions
		} else {
			remapPerVertex(mesh.localPositions, sources, mesh.vertexCount)
		}

	return DrawableMesh(
		positions = newPositions,
		localPositions = newLocal,
		uvs = newUvs,
		indices = newIndices,
		looseEdges = looseEdgesOf(edges, newIndices, newPositions.size / 2),
		defaultPositions = mesh.defaultMovedWith(newLocal) { default -> remapPerVertex(default, sources, mesh.vertexCount) },
	)
}