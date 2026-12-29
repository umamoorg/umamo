package org.umamo.edit.mesh

import org.umamo.edit.MeshElement
import org.umamo.edit.MeshTopology
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.looseEdgesOf
import kotlin.math.abs

/** The share of a cut, or of an edge it crosses, too short to tell from nothing. */
private const val CUT_EPSILON = 1e-4f

/**
 * Where a merge's surviving vertex lands (Blender's Merge menu): the merged vertices' centroid, or the
 * first / last vertex of the selection order.
 */
enum class MergeTarget {
	AtCenter,
	AtFirst,
	AtLast,
}

/**
 * One topology operation's outcome, ready for the session to commit: the mesh edit plus the elements
 * that should be selected afterwards (the duplicated copies, the merge survivor, the rip copies, the
 * cut path).  Null from a builder means the operation refused (nothing applicable, or a degenerate
 * geometry it will not guess at).
 *
 * @property MeshTopologyEdit edit        The mesh edit to commit.
 * @property Set<MeshElement> newElements The elements selected after the edit (the new topology's ids).
 */
class TopologyOpResult(
	val edit: MeshTopologyEdit,
	val newElements: Set<MeshElement>,
)

/**
 * Pure builders for the topology operations (Shift+D duplicate, M merge, V rip, J connect): each reads
 * one mesh and produces a [TopologyOpResult] for [withMeshTopologyEdit] to commit, or null to refuse.
 * They never touch the model - the session's commitMeshTopology is the single mutation path.
 */
object MeshTopologyOps {
	/**
	 * Duplicates the covered vertices and the given faces and edges between them in place, the copies appended
	 * after the existing vertices and selected, ready for the auto-grab that follows a Blender Shift+D.
	 * An edge that is no side of a copied face is copied as a loose edge.  Refuses (null) when nothing is covered.
	 *
	 * @param DrawableMesh mesh            The mesh to duplicate within.
	 * @param Set<Int>     coveredVertices The vertices the selection covers.
	 * @param IntArray     triangles       The faces to duplicate, three of [coveredVertices] each.
	 * @param IntArray     edges           The edges to duplicate, two of [coveredVertices] each.  Those of [triangles] may be
	 *   among them.
	 * @return TopologyOpResult? The edit + the copies as the new selection, or null.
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
	 * Merges the given vertices into one survivor (Blender's M): AtCenter lands on their centroid with
	 * averaged keyform deltas and UVs; AtFirst / AtLast keep the first / last vertex of the selection
	 * order verbatim.  Unmerged vertices keep their order and the survivor appends last, so its index is
	 * the same for every target.  An edge outlives the triangle a merge collapses, as a loose edge where no
	 * other triangle has it, so the corner at its far end stays connected.  Refuses (null) with fewer than two
	 * vertices.
	 *
	 * @param DrawableMesh mesh            The mesh to merge within.
	 * @param List<Int>    orderedVertices The vertices to merge, in selection order (first / last matter).
	 * @param MergeTarget  target          Where the survivor lands.
	 * @return TopologyOpResult? The edit + the survivor as the new selection, or null.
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

		// Remap the triangles onto the survivor, dropping the ones the merge degenerates and offering their sides as
		// loose edges.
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
	 * Rips the covered vertices apart (Blender's V): each covered vertex with triangles or loose edges on both sides
	 * is duplicated, and the ones the caller marks (the cursor's side) re-point at the copy - so the following grab
	 * pulls that side away, opening a seam or letting go of a line.  Refuses (null) when no covered vertex has
	 * something on each side.
	 *
	 * @param DrawableMesh mesh            The mesh to rip within.
	 * @param Set<Int>     coveredVertices The vertices the selection covers.
	 * @param Function     takesCopy       Given a triangle's three vertices or a loose edge's two, true when it should
	 *   follow the ripped copies (the overlay marks the ones on the pointer's side).
	 * @return TopologyOpResult? The edit + the copies as the new selection, or null.
	 */
	fun ripElements(mesh: DrawableMesh, coveredVertices: Set<Int>, takesCopy: (IntArray) -> Boolean): TopologyOpResult? {
		val orderedCovered = coveredVertices.filter { vertexIndex -> vertexIndex in 0 until mesh.vertexCount }.sorted()

		if (orderedCovered.isEmpty()) {
			return null
		}

		val oldCount = mesh.vertexCount
		// How many triangles and loose edges at each vertex follow the copies, and how many stay.
		val following = IntArray(oldCount)
		val staying = IntArray(oldCount)

		/**
		 * The corners of each element of a vertex list, those that follow the copies told apart by a flag each.
		 *
		 * @param IntArray vertices The vertex list.
		 * @param Int      corners  How many vertices one element has.
		 * @return BooleanArray Per element, whether it follows the copies.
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
	 * Connects two vertices with a cut (Blender's J): splits every edge the straight segment between them
	 * properly crosses and retriangulates the crossed triangles so the cut becomes real edges.  A stretch of the
	 * cut over no triangle, such as from the end of a line to the mesh's outline, becomes a loose edge, and a loose
	 * edge that already joined the two vertices is replaced by the cut.
	 * Deliberately strict: an existing edge, nothing crossed, or a crossing pattern the split rules do
	 * not cover refuses (null), since a refusal with a notice beats emitting a broken mesh.
	 *
	 * @param DrawableMesh mesh    The mesh to cut within.
	 * @param Int          vertexA The cut's first endpoint.
	 * @param Int          vertexB The cut's second endpoint.
	 * @return TopologyOpResult? The edit + the cut path as the new selection, or null.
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
						// The crossing sits on an edge whose opposite corner is not the endpoint - a graze the
						// split rules do not cover.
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

				// The cut passes straight through: two crossed edges sharing a corner - one triangle at that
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
					// Crossing on the edge ENTERING the shared corner vs LEAVING it, in winding order.  An edge's slot is
					// the corner it leaves, so one of the two is always the shared corner's own.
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
	 * The stretches of a cut that no triangle covers, each between two vertices on the cut.
	 *
	 * The covered ones may lap over each other, where a mesh lies over itself, so what is left is found by walking
	 * along the cut and not by joining its vertices in turn.
	 *
	 * @param FloatArray     positions The positions of the cut mesh, x then y per vertex.
	 * @param Int            vertexA   The cut's first endpoint.
	 * @param Int            vertexB   The cut's second endpoint.
	 * @param List<IntArray> covered   The stretches over triangles, two vertices each, in either order.
	 * @return List<Int> Two vertices per stretch.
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
	 * The proper-crossing parameter of the segment from start to end against the edge from edgeStart to
	 * edgeEnd, or null: strictly interior on BOTH (an epsilon inside the endpoints) and non-parallel - the
	 * strictness is what lets [connectVertices] refuse grazes and on-vertex hits instead of guessing.
	 *
	 * @param Float startX     The segment's start x.
	 * @param Float startY     The segment's start y.
	 * @param Float endX       The segment's end x.
	 * @param Float endY       The segment's end y.
	 * @param Float edgeStartX The edge's start x.
	 * @param Float edgeStartY The edge's start y.
	 * @param Float edgeEndX   The edge's end x.
	 * @param Float edgeEndY   The edge's end y.
	 * @return Float? The parameter along the edge at the crossing, or null when there is no proper crossing.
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
 * The replacement mesh a topology op ends with: [newPositions] as the canvas mesh, and the old keyform-space
 * base carried to the new vertex count through the same [sources] the keyform deltas follow, so every
 * rebuilt keyform (base plus delta) keeps the shape it had at each kept vertex.  Null when [sources] does
 * not name one source per new vertex, so the op refuses rather than build a mesh whose two arrays disagree
 * in length.
 *
 * @param DrawableMesh       mesh         The mesh before the op.
 * @param FloatArray         newPositions The op's canvas positions, two per new vertex.
 * @param FloatArray         newUvs       The op's texture coordinates.
 * @param IntArray           newIndices   The op's triangle indices.
 * @param IntArray           edges        The edges that may belong to no triangle, two new vertices each; those that do are
 *   left out ([looseEdgesOf]).
 * @param List<VertexSource> sources      One source per new vertex.
 * @return DrawableMesh? The replacement mesh, or null when the sources do not match the vertices.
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

	return DrawableMesh(positions = newPositions, localPositions = newLocal, uvs = newUvs, indices = newIndices, looseEdges = looseEdgesOf(edges, newIndices, newPositions.size / 2))
}