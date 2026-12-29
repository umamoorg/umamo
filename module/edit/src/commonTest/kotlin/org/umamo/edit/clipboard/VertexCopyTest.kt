package org.umamo.edit.clipboard

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.MeshTopologyOps
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.edit.mesh.mergeSelectedVertices
import org.umamo.edit.mesh.selectedTrianglesOf
import org.umamo.edit.setMeshSelectMode
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.meshOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins what a copy of vertices holds, when it still fits the mesh it is from, and what pasting it there makes. */
class VertexCopyTest {
	private val parameterId = ParameterId("P")
	private val sheet = DrawableId("sheet")
	private val other = DrawableId("other")

	/** Two triangles over the edge between vertices 1 and 2, each vertex with a key delta and texture coordinates of its own. */
	private fun drawable(id: DrawableId): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(floatArrayOf(0f, 0f, 20f, 0f, 0f, 20f, 20f, 20f), floatArrayOf(0f, 0f, 0.5f, 0f, 0f, 0.5f, 0.5f, 0.5f), intArrayOf(0, 1, 2, 1, 3, 2)),
			geometryGrid = KeyformGrid(listOf(KeyformAxis(parameterId, floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(floatArrayOf(1f, 0f, 2f, 0f, 3f, 0f, 4f, 0f))))),
		)

	private fun model(): PuppetModel =
		PuppetModel(
			parameters = listOf(Parameter(parameterId, "P", -1f, 1f, 0f)),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = listOf(drawable(sheet), drawable(other)),
			rootChildren = listOf(OrgChild.Drawable(sheet), OrgChild.Drawable(other)),
			rootPartId = null,
			glues = listOf(Glue(meshA = sheet, meshB = other, pairs = listOf(GluePair(1, 1, 0.5f, 0.5f)))),
			worldOriginX = 7f,
			worldOriginZ = 9f,
		)

	/** An Edit session over the sheet with [vertices] selected. */
	private fun editing(vararg vertices: Int): EditorSession =
		EditorSession(model()).apply {
			setSelection(Selection(setOf(SelectionTarget.Drawable(sheet)), SelectionTarget.Drawable(sheet)))
			setMode(EditorMode.Edit)
			select(*vertices)
		}

	private fun EditorSession.select(vararg vertices: Int) {
		val owner = ElementOwner.Drawable(sheet)
		setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to vertices.mapTo(LinkedHashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) })))
	}

	/** This session in edge mode with [edges] selected. */
	private fun EditorSession.withEdges(vararg edges: MeshElement.Edge): EditorSession {
		setMeshSelectMode(MeshSelectMode.Edge)
		setMeshSelection(meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Drawable(sheet) to edges.toSet<MeshElement>())))

		return this
	}

	private fun EditorSession.sheetMesh(): DrawableMesh = assertNotNull(model.value.meshOf(sheet))

	/** Places that say which vertex they are of. */
	private fun placesFor(vertexCount: Int): FloatArray = FloatArray(vertexCount * 2) { component -> component.toFloat() }

	/** A copy of [vertices] with the faces the session's selection holds. */
	private fun EditorSession.copyOf(vararg vertices: Int): VertexCopy = assertNotNull(model.value.vertexCopyOf(sheet, vertices, selectedTrianglesOf(sheet), placesFor(sheetMesh().vertexCount)))

	/** A paste that leaves every vertex where the original is now. */
	private fun EditorSession.pasteInPlace(copy: VertexCopy): Int = commitVerticesPastedIntoTheirMesh(copy) { edited, _ -> edited }

	// What a copy holds.

	@Test
	fun aCopyHoldsItsVerticesInOrderWithTheirPlacesAndTheFacesGiven() {
		val copy = assertNotNull(model().vertexCopyOf(sheet, intArrayOf(3, 1, 2, 1, 99), intArrayOf(1, 3, 2), placesFor(4)))

		assertEquals(sheet, copy.drawableId)
		assertContentEquals(intArrayOf(1, 2, 3), copy.vertices)
		assertContentEquals(floatArrayOf(2f, 3f, 4f, 5f, 6f, 7f), copy.world)
		assertContentEquals(intArrayOf(0, 2, 1), copy.triangles, "vertices 1, 3, and 2, as places in the copy")
		assertEquals(7f to 9f, copy.worldOriginX to copy.worldOriginZ)
	}

	/** The faces are those the overlay fills: a vertex selection's, or with edges only the ones selected all around. */
	@Test
	fun theFacesOfACopyAreTheSelectedOnes() {
		assertContentEquals(intArrayOf(1, 3, 2), editing(1, 2, 3).selectedTrianglesOf(sheet))
		assertContentEquals(intArrayOf(), editing(0, 1, 3).selectedTrianglesOf(sheet), "vertex 2 is not selected")
		assertContentEquals(intArrayOf(), editing(1, 2, 3).selectedTrianglesOf(other), "a drawable the session does not edit")
		assertContentEquals(intArrayOf(), editing().withEdges(MeshElement.Edge(1, 3), MeshElement.Edge(2, 3)).selectedTrianglesOf(sheet))
		assertContentEquals(intArrayOf(1, 3, 2), editing().withEdges(MeshElement.Edge(1, 3), MeshElement.Edge(2, 3), MeshElement.Edge(1, 2)).selectedTrianglesOf(sheet))
	}

	@Test
	fun withNoVertexOfTheMeshThereIsNoCopy() {
		assertNull(model().vertexCopyOf(sheet, intArrayOf(), intArrayOf(), placesFor(4)))
		assertNull(model().vertexCopyOf(sheet, intArrayOf(4), intArrayOf(), placesFor(4)))
		assertNull(model().vertexCopyOf(DrawableId("absent"), intArrayOf(0), intArrayOf(), placesFor(4)))
	}

	// When it still fits its mesh.

	@Test
	fun aCopyFitsItsMeshAfterVerticesAreAddedAndNotAfterTheyAreMerged() {
		val session = editing(1, 2, 3)
		val copy = session.copyOf(1, 2, 3)
		assertTrue(copy.hasIndicesOf(session.sheetMesh()))

		session.duplicateSelectedElements()
		assertEquals(7, session.sheetMesh().vertexCount, "probe: the mesh grew")
		assertTrue(copy.hasIndicesOf(session.sheetMesh()))
		session.undo()

		session.select(0, 1)
		session.mergeSelectedVertices(MergeTarget.AtCenter)
		assertEquals(3, session.sheetMesh().vertexCount, "probe: two vertices are one")
		assertFalse(copy.hasIndicesOf(session.sheetMesh()))
		val merged = session.model.value
		assertEquals(0, session.pasteInPlace(copy))
		assertSame(merged, session.model.value)

		session.undo()
		assertTrue(copy.hasIndicesOf(session.sheetMesh()), "an undo brings the numbering back")
	}

	/** The faces are as many as before and the vertices no fewer, so only their corners tell the two apart. */
	@Test
	fun aCopyDoesNotFitAMeshWithOtherFaces() {
		val mesh = assertNotNull(model().meshOf(sheet))
		val copy = assertNotNull(model().vertexCopyOf(sheet, intArrayOf(0), intArrayOf(), placesFor(4)))

		assertFalse(copy.hasIndicesOf(DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, intArrayOf(0, 1, 3, 0, 3, 2))))
		assertFalse(copy.hasIndicesOf(DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, intArrayOf(0, 1, 2))))
	}

	/** With no face left to go by, the vertex count is what says that some are gone. */
	@Test
	fun aCopyOfLooseVerticesDoesNotFitAMeshWithFewer() {
		val loose = model().let { model -> model.copy(drawables = model.drawables.map { drawable -> drawable.copy(mesh = DrawableMesh.withLocalEqualToCanvas(FloatArray(8), FloatArray(8), intArrayOf())) }) }
		val copy = assertNotNull(loose.vertexCopyOf(sheet, intArrayOf(0, 1), intArrayOf(), placesFor(4)))

		assertTrue(copy.hasIndicesOf(DrawableMesh.withLocalEqualToCanvas(FloatArray(8), FloatArray(8), intArrayOf())))
		assertFalse(copy.hasIndicesOf(DrawableMesh.withLocalEqualToCanvas(FloatArray(6), FloatArray(6), intArrayOf())))
	}

	// What a paste into that mesh makes.

	@Test
	fun aPasteWithNothingMovedIsWhatDuplicateMakes() {
		for (mode in listOf(MeshSelectMode.Vertex, MeshSelectMode.Edge, MeshSelectMode.Face)) {
			val pasted = editing(1, 2, 3).apply { setMeshSelectMode(mode) }
			val duplicated = editing(1, 2, 3).apply { setMeshSelectMode(mode) }
			assertEquals(3, pasted.pasteInPlace(pasted.copyOf(1, 2, 3)))
			assertTrue(duplicated.duplicateSelectedElements())

			val (ours, theirs) = listOf(pasted, duplicated).map { session -> session.model.value.drawables.single { drawable -> drawable.id == sheet } }
			assertContentEquals(assertNotNull(theirs.mesh).positions, assertNotNull(ours.mesh).positions)
			assertContentEquals(assertNotNull(theirs.mesh).uvs, assertNotNull(ours.mesh).uvs)
			assertContentEquals(assertNotNull(theirs.mesh).indices, assertNotNull(ours.mesh).indices)
			assertContentEquals(
				assertNotNull(theirs.geometryGrid).cells.single().form.positionDeltas,
				assertNotNull(ours.geometryGrid).cells.single().form.positionDeltas,
			)
			assertEquals(duplicated.meshSelection.value, pasted.meshSelection.value, "in $mode mode")
			assertEquals(mode, pasted.meshSelection.value.selectMode, "probe: the select mode stays")
		}
	}

	@Test
	fun aPasteIsOneStepUnderItsOwnNameAndLeavesTheGlueOnTheOriginals() {
		val session = editing(1)
		val before = session.model.value
		val copy = session.copyOf(1)
		val stepsBefore = session.historyView.value.steps.size

		assertEquals(1, session.pasteInPlace(copy))
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("change.mesh.paste", session.historyView.value.steps.last().labelKey)
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(4)), session.meshSelection.value.elementsOf(sheet))
		assertEquals(listOf(1 to 1), session.model.value.glues.single().pairs.map { pair -> pair.indexA to pair.indexB })

		session.undo()
		assertSame(before, session.model.value)
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(1)), session.meshSelection.value.elementsOf(sheet))
	}

	/** Two edges of a triangle, copied and pasted: their three vertices with no face, as Duplicate leaves them. */
	@Test
	fun twoEdgesOfATriangleArePastedWithoutItsFace() {
		val edges = arrayOf(MeshElement.Edge(1, 3), MeshElement.Edge(2, 3))
		val pasted = editing().withEdges(*edges)
		val duplicated = editing().withEdges(*edges)

		assertEquals(3, pasted.pasteInPlace(pasted.copyOf(1, 2, 3)))
		assertTrue(duplicated.duplicateSelectedElements())

		assertContentEquals(intArrayOf(0, 1, 2, 1, 3, 2), pasted.sheetMesh().indices)
		assertContentEquals(duplicated.sheetMesh().indices, pasted.sheetMesh().indices)
		assertEquals(duplicated.meshSelection.value, pasted.meshSelection.value)
	}

	/** The place step works on the mesh that already has the vertices, and what it answers is what the step records. */
	@Test
	fun theVerticesArePlacedBeforeTheStepIsRecorded() {
		val session = editing(1, 3)
		val copy = session.copyOf(1, 3)
		session.pasteInPlace(copy)
		var given: Pair<Int, Int>? = null
		var placed: PuppetModel? = null

		session.commitVerticesPastedIntoTheirMesh(copy) { edited, firstPasted ->
			given = assertNotNull(edited.meshOf(sheet)).vertexCount to firstPasted
			edited.copy(worldOriginX = 11f).also { model -> placed = model }
		}

		assertEquals(8 to 6, given, "after the four of the mesh and the two of the paste before")
		assertSame(placed, session.model.value)
	}

	/** The faces go by the mesh as it is, so a copy whose faces a paste added to still pastes just its own. */
	@Test
	fun pastingAgainAddsTheSameVerticesAndFacesAgain() {
		val session = editing(0, 1, 2)
		val copy = session.copyOf(0, 1, 2)

		repeat(2) { session.pasteInPlace(copy) }

		assertEquals(10, session.sheetMesh().vertexCount)
		assertContentEquals(intArrayOf(0, 1, 2, 1, 3, 2, 4, 5, 6, 7, 8, 9), session.sheetMesh().indices)
		assertContentEquals(assertNotNull(MeshTopologyOps.duplicateElements(session.sheetMesh(), setOf(0, 1, 2), intArrayOf(0, 1, 2))).edit.newMesh.positions.copyOfRange(20, 26), session.sheetMesh().positions.copyOfRange(14, 20))
	}
}