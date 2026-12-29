package org.umamo.edit

import org.umamo.runtime.model.DrawableMesh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies the pure topology queries: edge deduplication and canonicalization, per-element vertex
 * coverage, and the three derive-up rules the select-mode conversions and display highlights share.
 */
class MeshTopologyTest {
	// Two triangles sharing the (1, 2) edge - the minimal mesh with an interior edge.
	private val stripIndices = intArrayOf(0, 1, 2, 1, 3, 2)

	// The "spoke" fixture: center triangle T (face 0, vertices 0-1-2) shares each of its three edges with
	// exactly one neighbor - A (face 1) across (0,1), B (face 2) across (1,2), C (face 3) across (0,2).
	private val spokeIndices = intArrayOf(0, 1, 2, 0, 1, 3, 1, 2, 4, 2, 0, 5)

	// The two fixtures' topologies, as the queries take them.
	private val stripTopology = ElementTopology.ofTriangles(4, stripIndices)
	private val spokeTopology = ElementTopology.ofTriangles(6, spokeIndices)

	/** uniqueEdges canonicalizes to (low, high) and emits a shared interior edge once. */
	@Test
	fun uniqueEdgesDedupsAndCanonicalizes() {
		val edges = MeshTopology.uniqueEdges(stripIndices)
		assertEquals(5, edges.size, "two triangles sharing one edge have five unique edges")
		assertEquals(
			setOf(
				MeshElement.Edge(0, 1),
				MeshElement.Edge(1, 2),
				MeshElement.Edge(0, 2),
				MeshElement.Edge(1, 3),
				MeshElement.Edge(2, 3),
			),
			edges.toSet(),
		)
		assertTrue(edges.all { edge -> edge.endpointLow <= edge.endpointHigh }, "every edge is canonical")
	}

	/** A triangle topology's per-face accessors read one triangle's corners. */
	@Test
	fun perTriangleAccessors() {
		assertEquals(setOf(1, 2, 3), stripTopology.verticesOfFace(1))
		assertEquals(
			setOf(MeshElement.Edge(1, 3), MeshElement.Edge(2, 3), MeshElement.Edge(1, 2)),
			stripTopology.edgesOfFace(1).toSet(),
		)
	}

	/** coveredVertexIndices resolves each element kind: a vertex itself, an edge its endpoints, a face its corners. */
	@Test
	fun coveredVertexIndicesResolvesEachElementKind() {
		val elements =
			setOf(
				MeshElement.Vertex(5),
				MeshElement.Edge.of(3, 1),
				MeshElement.Face(0),
			)
		assertEquals(setOf(0, 1, 2, 3, 5), MeshTopology.coveredVertexIndices(elements, spokeTopology))
	}

	/** An edge derives from a vertex set only when both endpoints are selected. */
	@Test
	fun edgesWithBothEndpointsSelectedIsStrict() {
		val edges = MeshTopology.edgesWithBothEndpointsSelected(spokeTopology, setOf(0, 1, 3))
		assertEquals(
			setOf(MeshElement.Edge(0, 1), MeshElement.Edge(0, 3), MeshElement.Edge(1, 3)),
			edges,
		)
	}

	/** A face derives from a vertex set only when all three of its vertices are selected. */
	@Test
	fun facesWithAllVerticesSelectedIsStrict() {
		assertEquals(
			setOf(MeshElement.Face(0)),
			MeshTopology.facesWithAllVerticesSelected(spokeTopology, setOf(0, 1, 2)),
		)
		assertTrue(
			MeshTopology.facesWithAllVerticesSelected(spokeTopology, setOf(0, 1, 4)).isEmpty(),
			"two of three vertices never derive a face",
		)
	}

	/** A face derives from an edge set only when all three of its OWN edges are selected, never by coverage. */
	@Test
	fun facesWithAllEdgesSelectedIgnoresVertexCoverage() {
		val neighborEdges =
			setOf(
				MeshElement.Edge.of(0, 3),
				MeshElement.Edge.of(1, 3),
				MeshElement.Edge.of(1, 4),
				MeshElement.Edge.of(2, 4),
			)
		assertTrue(
			MeshTopology.facesWithAllEdgesSelected(spokeTopology, neighborEdges).isEmpty(),
			"edges covering T's vertices do not select T",
		)
		assertEquals(
			setOf(MeshElement.Face(0)),
			MeshTopology.facesWithAllEdgesSelected(
				spokeTopology,
				setOf(MeshElement.Edge.of(0, 1), MeshElement.Edge.of(1, 2), MeshElement.Edge.of(0, 2)),
			),
		)
	}

	/** The faces a selection holds are the ones its own select mode lights: T stays out while only its neighbors or two of its edges are selected. */
	@Test
	fun selectedFacesFollowTheSelectMode() {
		val neighbors = setOf(MeshElement.Face(1), MeshElement.Face(2), MeshElement.Face(3))
		val twoEdges = setOf(MeshElement.Edge.of(0, 1), MeshElement.Edge.of(1, 2))
		val corners = setOf(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(2))

		assertEquals(neighbors, MeshTopology.selectedFaces(neighbors, MeshSelectMode.Face, spokeTopology))
		assertEquals(emptySet(), MeshTopology.selectedFaces(twoEdges, MeshSelectMode.Edge, spokeTopology))
		assertEquals(setOf(MeshElement.Face(0)), MeshTopology.selectedFaces(twoEdges + MeshElement.Edge.of(0, 2), MeshSelectMode.Edge, spokeTopology))
		assertEquals(setOf(MeshElement.Face(0)), MeshTopology.selectedFaces(corners, MeshSelectMode.Vertex, spokeTopology))
	}

	/** The edges a selection holds are the ones its own select mode draws, a loose edge like any other. */
	@Test
	fun selectedEdgesFollowTheSelectMode() {
		// One triangle, with a loose edge from its corner 2 to vertex 3.
		val topology = ElementTopology.ofMesh(DrawableMesh.withLocalEqualToCanvas(FloatArray(8), FloatArray(8), intArrayOf(0, 1, 2), intArrayOf(2, 3)))
		val twoEdges = setOf(MeshElement.Edge(0, 1), MeshElement.Edge(1, 2))

		assertEquals(twoEdges, MeshTopology.selectedEdges(twoEdges, MeshSelectMode.Edge, topology), "not the third one between their ends")
		assertEquals(setOf(MeshElement.Edge(0, 1)), MeshTopology.selectedEdges(setOf(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(3)), MeshSelectMode.Vertex, topology), "vertex 3 has no edge to either")
		assertEquals(setOf(MeshElement.Edge(2, 3)), MeshTopology.selectedEdges(setOf(MeshElement.Vertex(2), MeshElement.Vertex(3)), MeshSelectMode.Vertex, topology))
		assertEquals(setOf(MeshElement.Edge(0, 1), MeshElement.Edge(1, 2), MeshElement.Edge(0, 2)), MeshTopology.selectedEdges(setOf(MeshElement.Face(0)), MeshSelectMode.Face, topology))
	}

	// Two disconnected components: the strip (vertices 0-3) plus a lone triangle (vertices 4-6).
	private val twoIslandIndices = intArrayOf(0, 1, 2, 1, 3, 2, 4, 5, 6)

	/** A topology's adjacency lists each vertex's edge-sharing neighbors once, empty for unused vertices. */
	@Test
	fun adjacencyListsEdgeNeighborsOnce() {
		val adjacency = ElementTopology.ofTriangles(5, stripIndices).adjacency
		assertEquals(setOf(1, 2), adjacency[0].toSet(), "vertex 0 neighbors")
		assertEquals(setOf(0, 2, 3), adjacency[1].toSet(), "vertex 1 neighbors")
		assertEquals(setOf(0, 1, 3), adjacency[2].toSet(), "vertex 2 neighbors; the shared (1,2) edge appears once")
		assertEquals(setOf(1, 2), adjacency[3].toSet(), "vertex 3 neighbors")
		assertEquals(emptySet(), adjacency[4].toSet(), "a vertex outside every triangle has no neighbors")
	}

	/** connectedVertices floods a whole component and never crosses to a disconnected one. */
	@Test
	fun connectedVerticesFloodsOneComponent() {
		val adjacency = ElementTopology.ofTriangles(7, twoIslandIndices).adjacency
		assertEquals(setOf(0, 1, 2, 3), MeshTopology.connectedVertices(adjacency, 0), "the strip floods from vertex 0")
		assertEquals(setOf(4, 5, 6), MeshTopology.connectedVertices(adjacency, 5), "the lone triangle floods from vertex 5")
		assertEquals(emptySet(), MeshTopology.connectedVertices(adjacency, 99), "an out-of-range seed yields nothing")
	}

	/** selectionIslands splits by connectivity WITHIN the subset: an unselected bridge vertex separates islands. */
	@Test
	fun selectionIslandsSplitOnUnselectedBridges() {
		val adjacency = ElementTopology.ofTriangles(7, twoIslandIndices).adjacency

		// The whole strip selected is one island; adding the lone triangle's vertices makes a second.
		val islands = MeshTopology.selectionIslands(adjacency, setOf(0, 1, 2, 3, 4, 5, 6))
		assertEquals(2, islands.size, "two mesh components make two islands")
		assertEquals(setOf(setOf(0, 1, 2, 3), setOf(4, 5, 6)), islands.toSet())

		// Selecting the strip's two ends WITHOUT the middle vertices splits them: 0 and 3 share no
		// direct edge, so the sub-graph induced on {0, 3} is two singleton islands.
		val split = MeshTopology.selectionIslands(adjacency, setOf(0, 3))
		assertEquals(setOf(setOf(0), setOf(3)), split.toSet(), "an unselected bridge separates the ends")

		// A connected sub-selection stays one island even when more of the mesh exists around it.
		val joined = MeshTopology.selectionIslands(adjacency, setOf(0, 1, 3))
		assertEquals(setOf(setOf(0, 1, 3)), joined.toSet(), "0-1 and 1-3 edges join all three")

		assertEquals(emptyList(), MeshTopology.selectionIslands(adjacency, emptySet()), "an empty selection has no islands")
	}

	/**
	 * uniqueEdgeEndpoints is uniqueEdges flattened: the same edges in the same first-encounter order, low
	 * endpoint first, so an edge's ordinal means the same thing to the overlay and to the selection.
	 */
	@Test
	fun uniqueEdgeEndpointsMatchesUniqueEdges() {
		// A triangle listed twice, wound the other way the second time, adds no edges.
		val repeatedIndices = intArrayOf(0, 1, 2, 2, 1, 0)

		for (indices in listOf(stripIndices, spokeIndices, repeatedIndices, IntArray(0))) {
			val expected = MeshTopology.uniqueEdges(indices).flatMap { edge -> listOf(edge.endpointLow, edge.endpointHigh) }
			assertEquals(expected, MeshTopology.uniqueEdgeEndpoints(indices).toList(), "edges of ${indices.toList()}")
		}
	}
}