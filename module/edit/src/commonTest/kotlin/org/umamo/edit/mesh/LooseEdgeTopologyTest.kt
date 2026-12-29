package org.umamo.edit.mesh

import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshTopology
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.NO_LOOSE_EDGES
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Verifies how topology operations handle loose edges across merge, rip, connect, duplicate, and
 * mesh generation.
 *
 * ```
 *   v2 - v3
 *   |  / |
 *   v0 - v1 - v4 - v5 - v6
 * ```
 */
class LooseEdgeTopologyTest {
	private val positions = floatArrayOf(0f, 0f, 2f, 0f, 0f, 2f, 2f, 2f, 4f, 0f, 6f, 0f, 8f, 0f)
	private val quadIndices = intArrayOf(0, 1, 3, 0, 3, 2)

	/** Quad plus line vertices connected only by [looseEdges]. */
	private fun quadWith(vararg looseEdges: Int): DrawableMesh = DrawableMesh.withLocalEqualToCanvas(positions, FloatArray(positions.size), quadIndices, looseEdges)

	private val withLine = quadWith(1, 4, 4, 5, 5, 6)

	/** Vertices reachable from [seed] via mesh edges. */
	private fun linkedTo(mesh: DrawableMesh, seed: Int): Set<Int> = MeshTopology.connectedVertices(ElementTopology.ofMesh(mesh).adjacency, seed)

	@Test
	fun aLineIsLinkedToTheMeshItComesOff() {
		assertEquals(setOf(0, 1, 2, 3, 4, 5, 6), linkedTo(withLine, 6))
		assertEquals(listOf(MeshElement.Edge(1, 4), MeshElement.Edge(4, 5), MeshElement.Edge(5, 6)), ElementTopology.ofMesh(withLine).edges.takeLast(3), "after the faces' sides")
	}

	/** Merging a line endpoint onto a mesh vertex attaches the line. */
	@Test
	fun aMergeAttachesALine() {
		// The line stands apart, and v4 is merged onto v1: v0, v2, v3, v5, v6 keep their order and the survivor is 5.
		val apart = quadWith(4, 5, 5, 6)
		val merged = MeshTopologyOps.mergeVertices(apart, listOf(4, 1), MergeTarget.AtLast)!!.edit.newMesh

		assertEquals(setOf(4, 5, 6), linkedTo(apart, 6), "apart before")
		assertContentEquals(intArrayOf(3, 5, 3, 4), merged.looseEdges)
		assertEquals(2, merged.triangleCount, "both triangles stay")
		assertEquals(setOf(0, 1, 2, 3, 4, 5), linkedTo(merged, 4), "one piece after")
	}

	/** Parallel edges collapse into one; edges connecting merged vertices are dropped. */
	@Test
	fun aMergeJoinsEdgesThatCoincide() {
		val merged = MeshTopologyOps.mergeVertices(quadWith(4, 5, 4, 6, 5, 6), listOf(5, 6), MergeTarget.AtCenter)!!.edit.newMesh

		assertContentEquals(intArrayOf(4, 5), merged.looseEdges)
	}

	/** A loose edge moved onto a triangle side becomes part of that face. */
	@Test
	fun aMergeOntoATrianglesSideLeavesNoLooseEdge() {
		val merged = MeshTopologyOps.mergeVertices(quadWith(1, 4), listOf(4, 3), MergeTarget.AtLast)!!.edit.newMesh

		assertSame(NO_LOOSE_EDGES, merged.looseEdges)
	}

	/** Remaining edges of a collapsed triangle stay attached to the survivor. */
	@Test
	fun aCollapsedTriangleLeavesItsEdge() {
		// v0 and v3 are the ends of the diagonal, a side of both triangles.
		val merged = MeshTopologyOps.mergeVertices(quadWith(), listOf(0, 3), MergeTarget.AtCenter)!!.edit.newMesh

		assertEquals(0, merged.triangleCount)
		assertContentEquals(intArrayOf(0, 5, 1, 5), merged.looseEdges, "v1 and v2 to the survivor")

		// Merging v0 with v1 collapses one triangle, whose edge is a side of the other one.
		val oneLeft = MeshTopologyOps.mergeVertices(quadWith(), listOf(0, 1), MergeTarget.AtCenter)!!.edit.newMesh

		assertEquals(1, oneLeft.triangleCount)
		assertSame(NO_LOOSE_EDGES, oneLeft.looseEdges)
	}

	/** Ripping at the junction detaches whichever side the predicate selects. */
	@Test
	fun aRipWhereALineMeetsTheMeshSeparatesThem() {
		val lineAway = MeshTopologyOps.ripElements(withLine, setOf(1)) { vertices -> 4 in vertices }!!

		assertEquals(setOf<MeshElement>(MeshElement.Vertex(7)), lineAway.newElements)
		assertContentEquals(intArrayOf(4, 7, 4, 5, 5, 6), lineAway.edit.newMesh.looseEdges, "the line has the copy")
		assertContentEquals(quadIndices, lineAway.edit.newMesh.indices)
		assertEquals(setOf(4, 5, 6, 7), linkedTo(lineAway.edit.newMesh, 6))

		val meshAway = MeshTopologyOps.ripElements(withLine, setOf(1)) { vertices -> 4 !in vertices }!!

		assertContentEquals(withLine.looseEdges, meshAway.edit.newMesh.looseEdges, "the line keeps its vertex")
		assertContentEquals(intArrayOf(0, 7, 3, 0, 3, 2), meshAway.edit.newMesh.indices, "the mesh has the copy")
	}

	@Test
	fun aRipInTheMiddleOfALineBreaksItThere() {
		val ripped = MeshTopologyOps.ripElements(withLine, setOf(5)) { vertices -> 6 in vertices }!!.edit.newMesh

		assertContentEquals(intArrayOf(1, 4, 4, 5, 6, 7), ripped.looseEdges)
		assertEquals(setOf(6, 7), linkedTo(ripped, 6))
		assertNull(MeshTopologyOps.ripElements(withLine, setOf(6)) { true }, "a line's end has nothing to come away from")
	}

	/** A cut crossing open canvas and faces keeps edge connectivity along the full path. */
	@Test
	fun aCutFromALinesEndReachesTheMesh() {
		// v6 at (8, 0) to v2 at (0, 2) enters through the side v1-v3 and crosses the diagonal.
		val result = assertNotNull(MeshTopologyOps.connectVertices(withLine, 6, 2))
		val mesh = result.edit.newMesh
		val added = mesh.looseEdges.toList().drop(6)

		assertContentEquals(withLine.looseEdges, mesh.looseEdges.copyOf(6), "the line is kept")
		assertEquals(2, added.size, "one stretch over no face")
		assertEquals(6, added[0], "from the line's end")
		assertEquals(2f, mesh.positions[added[1] * 2], 1e-4f, "to where the cut meets the mesh's side")

		val cut = (result.newElements.map { element -> (element as MeshElement.Vertex).index }).sortedByDescending { vertexIndex -> mesh.positions[vertexIndex * 2] }
		val edges = ElementTopology.ofMesh(mesh).edges.toSet()

		assertEquals(4, cut.size)
		assertEquals(emptyList(), cut.zipWithNext().filterNot { (from, to) -> MeshElement.Edge.of(from, to) in edges }, "every stretch of the cut is an edge")
	}

	/** A cut replaces a loose edge joining its endpoints while leaving crossing loose edges intact. */
	@Test
	fun aCutReplacesTheLooseEdgeBetweenItsEnds() {
		val mesh = MeshTopologyOps.connectVertices(quadWith(1, 2, 0, 4), 1, 2)!!.edit.newMesh

		assertContentEquals(intArrayOf(0, 4), mesh.looseEdges)
		assertEquals(4, mesh.triangleCount)
		assertNull(MeshTopologyOps.connectVertices(withLine, 4, 6), "a cut over no face at all")
	}

	/** Overlapping faces do not produce extra loose edges inside covered spans. */
	@Test
	fun aCutOverLappingFacesAddsNoEdgeWhereThereIsAFace() {
		// Two overlapping quads plus an inner triangle, cut horizontally across all three.
		val firstQuad = floatArrayOf(0f, 0f, 4f, 0f, 0f, 4f, 4f, 4f)
		val secondQuad = floatArrayOf(2f, 0f, 6f, 0f, 2f, 4f, 6f, 4f)
		val lapping = firstQuad + secondQuad + floatArrayOf(-2f, 1f, 9f, 1f) + floatArrayOf(4.5f, 0.5f, 5.5f, 0.5f, 5f, 2f)
		val mesh = DrawableMesh.withLocalEqualToCanvas(lapping, FloatArray(lapping.size), intArrayOf(0, 1, 3, 0, 3, 2, 4, 5, 7, 4, 7, 6, 10, 11, 12))
		val cut = assertNotNull(MeshTopologyOps.connectVertices(mesh, 8, 9)).edit.newMesh
		val stretches = cut.looseEdges.toList().chunked(2).map { ends -> ends.map { vertexIndex -> cut.positions[vertexIndex * 2] }.sorted() }

		assertEquals(listOf(listOf(-2f, 0f), listOf(6f, 9f)), stretches, "to the first quad and from the second")
	}

	@Test
	fun aDuplicateLeavesTheMeshsOwnLooseEdges() {
		val mesh = MeshTopologyOps.duplicateElements(withLine, setOf(0, 1, 3), intArrayOf(0, 1, 3), intArrayOf())!!.edit.newMesh

		assertContentEquals(withLine.looseEdges, mesh.looseEdges)
	}

	/** Duplicating a line alone creates a separate connected chain. */
	@Test
	fun aDuplicatedLineIsALineOfItsOwn() {
		val mesh = MeshTopologyOps.duplicateElements(withLine, setOf(1, 4, 5, 6), intArrayOf(), withLine.looseEdges)!!.edit.newMesh

		assertContentEquals(withLine.looseEdges + intArrayOf(7, 8, 8, 9, 9, 10), mesh.looseEdges)
		assertEquals(setOf(7, 8, 9, 10), linkedTo(mesh, 10))
		assertEquals(setOf(0, 1, 2, 3, 4, 5, 6), linkedTo(mesh, 6), "the original is not joined to the copy")
	}

	/** Duplicating a line with its parent face attaches the copied line to the copied face. */
	@Test
	fun aLineDuplicatedWithItsFaceComesOffTheCopiedFace() {
		val edges = intArrayOf(0, 1, 1, 3, 0, 3) + withLine.looseEdges
		val mesh = MeshTopologyOps.duplicateElements(withLine, setOf(0, 1, 3, 4, 5, 6), intArrayOf(0, 1, 3), edges)!!.edit.newMesh

		assertContentEquals(quadIndices + intArrayOf(7, 8, 9), mesh.indices)
		assertContentEquals(withLine.looseEdges + intArrayOf(8, 10, 10, 11, 11, 12), mesh.looseEdges)
		assertEquals((7..12).toSet(), linkedTo(mesh, 12))
	}

	/** Regeneration replaces the mesh without loose edges while preserving glued vertices. */
	@Test
	fun aGeneratedMeshHasNoLooseEdges() {
		val model = RegenerationFixtures.model()
		val edged =
			model.copy(
				drawables =
					model.drawables.map { drawable ->
						val mesh = checkNotNull(drawable.mesh)

						// The glued vertices 2 and 4, on opposite corners of a cell.
						if (drawable.id == RegenerationFixtures.drawableId) drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices, intArrayOf(2, 4))) else drawable
					},
			)
		val pins = RegenerationFixtures.readyInput(edged).pinPoints
		val built = RegenerationFixtures.built(edged, RegenerationFixtures.generated(RegenerationFixtures.pointGrid(4.0, 12.0, 5), pins))

		assertSame(NO_LOOSE_EDGES, built.edit.newMesh.looseEdges)
		assertEquals(4, pins.size, "the two glued vertices are kept")
	}
}