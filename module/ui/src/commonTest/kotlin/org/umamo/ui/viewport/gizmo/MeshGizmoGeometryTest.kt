package org.umamo.ui.viewport.gizmo

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.MeshTopology
import org.umamo.edit.brush.BrushDab
import org.umamo.render.ViewportCamera
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The shared gizmo element queries over synthetic GizmoMeshGeometry - the geometry-source-agnostic
 * record the Edit overlay (deformer-projected world shapes) and the UV editor (raw texture
 * coordinates) both feed.  Camera at origin with zoom 1 over a 200x200 area, so world (x, y) lands at
 * screen (x + 100, 100 - y).
 */
class MeshGizmoGeometryTest {
	private val camera = ViewportCamera(centerX = 0f, centerY = 0f, zoom = 1f)
	private val size = IntSize(200, 200)

	// A two-triangle quad: v0 (0,0), v1 (20,0), v2 (0,20), v3 (20,20).
	private val quadIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val quadPositions = floatArrayOf(0f, 0f, 20f, 0f, 0f, 20f, 20f, 20f)

	/**
	 * Builds the standard test quad as one gizmo geometry.
	 *
	 * @param String     id        The drawable id.
	 * @param FloatArray positions The interleaved positions; defaults to the standard quad.
	 * @return GizmoMeshGeometry The geometry under test.
	 */
	private fun quad(id: String, positions: FloatArray = quadPositions): GizmoMeshGeometry =
		GizmoMeshGeometry(ElementOwner.Drawable(DrawableId(id)), ElementTopology.ofTriangles(positions.size / 2, quadIndices), positions)

	@Test
	fun hitTestPicksTheVertexUnderThePointer() {
		// v1 (20, 0) is at screen (120, 100); a pointer 1px off still hits within HIT_RADIUS_PX.
		val hit = hitTestMeshes(MeshSelectMode.Vertex, listOf(quad("a")), Offset(121f, 101f), camera, size)
		assertNotNull(hit)
		assertEquals(DrawableId("a"), hit.drawableId)
		assertEquals(MeshElement.Vertex(1), hit.element)
	}

	@Test
	fun hitTestMissesFarFromEveryVertex() {
		assertNull(hitTestMeshes(MeshSelectMode.Vertex, listOf(quad("a")), Offset(160f, 160f), camera, size))
	}

	@Test
	fun hitTestResolvesOverlappingMeshesToTheNearestElement() {
		// Mesh b is the same quad shifted +2 world x, so its v0 sits at screen (102, 100).  A pointer at
		// (103, 100) is within radius of both meshes' v0; the visually closest (mesh b) must win.
		val shifted = FloatArray(quadPositions.size) { index -> if (index % 2 == 0) quadPositions[index] + 2f else quadPositions[index] }
		val hit = hitTestMeshes(MeshSelectMode.Vertex, listOf(quad("a"), quad("b", shifted)), Offset(103f, 100f), camera, size)
		assertNotNull(hit)
		assertEquals(DrawableId("b"), hit.drawableId)
		assertEquals(MeshElement.Vertex(0), hit.element)
	}

	/**
	 * The quad with v0 marked as facing away.
	 *
	 * @param String     id        The drawable id.
	 * @param FloatArray positions The interleaved positions.
	 * @param Boolean    hidden    Whether the area hides the back.
	 * @return GizmoMeshGeometry The geometry.
	 */
	private fun quadWithBackFirstVertex(id: String, positions: FloatArray = quadPositions, hidden: Boolean = false): GizmoMeshGeometry {
		val topology = ElementTopology.ofTriangles(positions.size / 2, quadIndices)
		val back = BackFacingElements(booleanArrayOf(true, false, false, false), BooleanArray(topology.edges.size), BooleanArray(topology.faceCount), hidden)

		return GizmoMeshGeometry(ElementOwner.Drawable(DrawableId(id)), topology, positions, back)
	}

	@Test
	fun aFrontVertexWithinReachBeatsANearerBackOne() {
		// v0 (0, 0) faces away and sits under the pointer; v1 moved to (3, 0) faces the viewer three pixels off.
		val positions = floatArrayOf(0f, 0f, 3f, 0f, 0f, 20f, 20f, 20f)
		val hit = assertNotNull(hitTestMeshes(MeshSelectMode.Vertex, listOf(quadWithBackFirstVertex("a", positions)), Offset(100f, 100f), camera, size))
		assertEquals(MeshElement.Vertex(1), hit.element, "the front point wins inside the radius")

		val unmarked = assertNotNull(hitTestMeshes(MeshSelectMode.Vertex, listOf(quad("a", positions)), Offset(100f, 100f), camera, size))
		assertEquals(MeshElement.Vertex(0), unmarked.element, "with nothing marked the nearest wins, as before")
	}

	@Test
	fun aFrontVertexOfAnotherMeshBeatsANearerBackOne() {
		// Mesh b is the plain quad shifted +3 world x: its front v0 sits three pixels from mesh a's back v0.
		val shifted = FloatArray(quadPositions.size) { index -> if (index % 2 == 0) quadPositions[index] + 3f else quadPositions[index] }
		val hit = assertNotNull(hitTestMeshes(MeshSelectMode.Vertex, listOf(quadWithBackFirstVertex("a"), quad("b", shifted)), Offset(100f, 100f), camera, size))
		assertEquals(DrawableId("b"), hit.drawableId)
		assertEquals(MeshElement.Vertex(0), hit.element)
	}

	@Test
	fun aBackVertexAloneWithinReachIsStillPicked() {
		val hit = assertNotNull(hitTestMeshes(MeshSelectMode.Vertex, listOf(quadWithBackFirstVertex("a")), Offset(101f, 101f), camera, size))
		assertEquals(MeshElement.Vertex(0), hit.element, "nothing in front covers it")

		val boxed = elementsInBox(MeshSelectMode.Vertex, quadWithBackFirstVertex("a"), Offset(95f, 95f), Offset(125f, 105f), camera, size)
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)), boxed, "a box takes it with the rest")
	}

	/** A single circular dab at the given world-space coordinates. */
	private fun dabAt(x: Float, z: Float, radius: Float): List<BrushDab> = listOf(BrushDab(x, z, radius, pressure = 1f, fromX = x, fromY = z))

	@Test
	fun aHiddenBackVertexIsNeverPickedBoxedOrPainted() {
		val hidden = quadWithBackFirstVertex("a", hidden = true)
		assertNull(hitTestMeshes(MeshSelectMode.Vertex, listOf(hidden), Offset(101f, 101f), camera, size), "alone within reach, it is still not there to click")

		val boxed = elementsInBox(MeshSelectMode.Vertex, hidden, Offset(95f, 95f), Offset(125f, 105f), camera, size)
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(1)), boxed, "a box takes the front alone")

		val painted = circleSelection(MeshSelection(owners = listOf(hidden.owner), selectMode = MeshSelectMode.Vertex), erasing = false, dabAt(0f, 0f, 4f), listOf(hidden))
		assertEquals(emptySet(), painted.elementsOf(hidden.owner), "and a brush over it paints nothing")
	}

	/** A brush covering a mesh with hidden back faces skips its back-facing edges and faces. */
	@Test
	fun hiddenBackEdgesAndFacesAreNeverPainted() {
		val topology = ElementTopology.ofTriangles(quadPositions.size / 2, quadIndices)
		val backEdge = topology.edges.first()
		val back = BackFacingElements(BooleanArray(topology.vertexCount), BooleanArray(topology.edges.size) { edgeOrdinal -> edgeOrdinal == 0 }, booleanArrayOf(true, false), hidden = true)
		val geometry = GizmoMeshGeometry(ElementOwner.Drawable(DrawableId("a")), topology, quadPositions, back)

		fun paintedIn(selectMode: MeshSelectMode): Set<MeshElement> =
			circleSelection(MeshSelection(owners = listOf(geometry.owner), selectMode = selectMode), erasing = false, dabAt(10f, 10f, 100f), listOf(geometry)).elementsOf(geometry.owner)

		assertEquals(topology.edges.toSet<MeshElement>() - backEdge, paintedIn(MeshSelectMode.Edge))
		assertEquals(setOf<MeshElement>(MeshElement.Face(1)), paintedIn(MeshSelectMode.Face))
	}

	@Test
	fun boxEnclosesVerticesByScreenPosition() {
		// A screen box over the quad's bottom edge (v0, v1 at screen y=100; v2, v3 sit higher at y=80).
		val inside = elementsInBox(MeshSelectMode.Vertex, quad("a"), Offset(95f, 95f), Offset(125f, 105f), camera, size)
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)), inside)
	}

	@Test
	fun boxEnclosesOnlyEdgesWithBothEndpointsInside() {
		val inside = elementsInBox(MeshSelectMode.Edge, quad("a"), Offset(95f, 95f), Offset(125f, 105f), camera, size)
		assertEquals(setOf<MeshElement>(MeshElement.Edge(0, 1)), inside)
	}

	@Test
	fun aCircleAddsThenErasesElements() {
		val geometry = quad("a")
		val seed = MeshSelection.editingDrawables(listOf(DrawableId("a")))
		// A small brush over v3 at (20, 20) selects only it.
		val painted = circleSelection(seed, erasing = false, dabAt(20f, 20f, 5f), listOf(geometry))
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(3)), painted.elementsOf(DrawableId("a")))
		// Erasing over the same spot removes it again.
		val erased = circleSelection(painted, erasing = true, dabAt(20f, 20f, 5f), listOf(geometry))
		assertTrue(erased.elementsOf(DrawableId("a")).isEmpty())
	}

	@Test
	fun highlightSetsDeriveUpFromSelectedVertices() {
		// All three vertices of the first triangle selected: its edges and the face light up derived.
		val highlight =
			buildHighlightSets(
				elements = setOf(MeshElement.Vertex(0), MeshElement.Vertex(1), MeshElement.Vertex(2)),
				active = MeshElement.Vertex(2),
				selectMode = MeshSelectMode.Vertex,
				topology = ElementTopology.ofTriangles(4, quadIndices),
			)
		assertEquals(setOf(0, 1, 2), highlight.selectedVertexIndices)
		assertEquals(2, highlight.activeVertexIndex)
		assertTrue(MeshElement.Edge(0, 1) in highlight.selectedEdges)
		assertEquals(setOf(0), highlight.selectedFaceIndices)
	}

	/** Highlighted edges match [MeshTopology.selectedEdges] in every select mode. */
	@Test
	fun theEdgesThatLightUpAreTheSelectedOnes() {
		// Quad with a loose edge from vertex 3 to vertex 4.
		val topology = ElementTopology.ofMesh(DrawableMesh.withLocalEqualToCanvas(FloatArray(10), FloatArray(10), quadIndices, intArrayOf(3, 4)))
		val selections =
			mapOf(
				MeshSelectMode.Vertex to setOf(MeshElement.Vertex(0), MeshElement.Vertex(3), MeshElement.Vertex(4)),
				MeshSelectMode.Edge to setOf(MeshElement.Edge(0, 1), MeshElement.Edge(3, 4)),
				MeshSelectMode.Face to setOf(MeshElement.Face(1)),
			)

		for ((selectMode, elements) in selections) {
			val drawn = buildHighlightSets(elements, active = null, selectMode = selectMode, topology = topology).selectedEdges

			assertEquals(MeshTopology.selectedEdges(elements, selectMode, topology), drawn, "in $selectMode mode")
			assertEquals(selectMode != MeshSelectMode.Face, MeshElement.Edge(3, 4) in drawn, "the loose edge in $selectMode mode")
		}
	}

	/** The active vertex's median is the vertex; an active edge's is its midpoint. */
	@Test
	fun theActiveElementMedianIsWhatTheElementCovers() {
		val geometries = listOf(quad("a"))
		val vertexActive = MeshSelection(listOf(ElementOwner.Drawable(DrawableId("a"))), ElementOwner.Drawable(DrawableId("a")), activeElement = ActiveMeshElement(ElementOwner.Drawable(DrawableId("a")), MeshElement.Vertex(3)))
		assertEquals(20f to 20f, activeElementMedian(vertexActive, geometries))
		val edgeActive = vertexActive.copy(selectMode = MeshSelectMode.Edge, activeElement = ActiveMeshElement(ElementOwner.Drawable(DrawableId("a")), MeshElement.Edge(0, 1)))
		assertEquals(10f to 0f, activeElementMedian(edgeActive, geometries))
	}

	/** Nothing active, or an active element on a mesh that is not shown, has no median. */
	@Test
	fun noShownActiveElementHasNoMedian() {
		val geometries = listOf(quad("a"))
		assertNull(activeElementMedian(MeshSelection(listOf(ElementOwner.Drawable(DrawableId("a"))), ElementOwner.Drawable(DrawableId("a"))), geometries))
		val elsewhere = MeshSelection(listOf(ElementOwner.Drawable(DrawableId("b"))), ElementOwner.Drawable(DrawableId("b")), activeElement = ActiveMeshElement(ElementOwner.Drawable(DrawableId("b")), MeshElement.Vertex(0)))
		assertNull(activeElementMedian(elsewhere, geometries))
	}
}