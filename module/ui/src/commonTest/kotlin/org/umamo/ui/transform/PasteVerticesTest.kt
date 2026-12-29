package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.commitMeshPositions
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.meshOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins where vertices pasted into their own mesh land, under every kind of parent, and that they keep what moves them. */
class PasteVerticesTest {
	private val rig = StructureTestRig
	private val tolerance = 2e-3f

	/** One drawable of a rig to copy vertices in. */
	private class Case(val model: PuppetModel, val drawableId: DrawableId, val vertices: List<Int>)

	/** A plain drawable, one under a warp and one under a bone with keys of their own, and one weighted to two bones. */
	private fun cases(): List<Case> =
		listOf("left", "right", "caged", "sleeve", "palm").map { id -> Case(rig.model(), DrawableId(id), listOf(0, 1, 2)) } +
			Case(SkinTestRig.model().let { model -> model.copy(rootChildren = model.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }) }, SkinTestRig.strip, listOf(1, 2, 3))

	/** An Edit session over a drawable of [model] with [vertices] selected. */
	private fun editing(model: PuppetModel, drawableId: DrawableId, vertices: List<Int>): EditorSession {
		val session = EditorSession(model)
		val owner = ElementOwner.Drawable(drawableId)
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(drawableId)), SelectionTarget.Drawable(drawableId)))
		session.setMode(EditorMode.Edit)
		session.setMeshSelection(MeshSelection(owners = listOf(owner), activeOwner = owner, elementsByOwner = mapOf(owner to vertices.mapTo(LinkedHashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) })))
		assertEquals(drawableId, session.meshSelection.value.activeDrawableId, "probe: the session edits ${drawableId.raw}")

		return session
	}

	private fun PuppetModel.drawable(id: DrawableId): Drawable = drawables.single { drawable -> drawable.id == id }

	private fun PuppetModel.worldOf(id: DrawableId, pose: Map<ParameterId, Float> = emptyMap()): FloatArray = assertNotNull(captureDrawableWorld(this, pose, id)).world

	/** Moves every vertex of the drawable by a grab over the viewport. */
	private fun EditorSession.moveMesh(drawableId: DrawableId, right: Float, up: Float) {
		val geometry = assertNotNull(captureDrawableWorld(model.value, emptyMap(), drawableId))
		val moved = FloatArray(geometry.world.size) { component -> geometry.world[component] + if (component % 2 == 0) right else up }
		commitMeshPositions(MeshChange.TransformVertices(mapOf(drawableId to geometry.allIndices.toList()), ElementEditKind.Grab), mapOf(drawableId to geometry.worldToRest(moved)))
	}

	private fun assertPlaces(expected: FloatArray, actual: FloatArray, label: String) {
		assertEquals(expected.size, actual.size, label)
		expected.indices.forEach { component -> assertTrue(abs(expected[component] - actual[component]) <= tolerance, "$label, component $component: expected ${expected[component]} and was ${actual[component]}") }
	}

	@Test
	fun withNothingMovedAPasteIsExactlyADuplicate() {
		for (case in cases()) {
			val pasted = editing(case.model, case.drawableId, case.vertices)
			val duplicated = editing(case.model, case.drawableId, case.vertices)
			pasted.pasteVertices(assertNotNull(pasted.copySelectedVertices()))
			assertTrue(duplicated.duplicateSelectedElements())

			val ours = pasted.model.value.drawable(case.drawableId)
			val theirs = duplicated.model.value.drawable(case.drawableId)
			assertContentEquals(assertNotNull(theirs.mesh).positions, assertNotNull(ours.mesh).positions, case.drawableId.raw)
			assertContentEquals(assertNotNull(theirs.mesh).localPositions, assertNotNull(ours.mesh).localPositions, case.drawableId.raw)
			assertContentEquals(assertNotNull(theirs.mesh).uvs, assertNotNull(ours.mesh).uvs, case.drawableId.raw)
			assertEquals(duplicated.meshSelection.value, pasted.meshSelection.value)
			theirs.skin?.influences?.zip(assertNotNull(ours.skin).influences)?.forEach { (expected, actual) -> assertContentEquals(expected.restPositions, actual.restPositions, case.drawableId.raw) }
		}
	}

	/** The mesh is moved after the copy, and the pasted vertices still go where they were copied from. */
	@Test
	fun theyLandWhereTheyWereCopiedAndTheRestStaysWhereItIs() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val copy = assertNotNull(session.copySelectedVertices())
			val copiedFrom = session.model.value.worldOf(case.drawableId)
			session.moveMesh(case.drawableId, right = 6f, up = -4f)
			val movedMesh = session.model.value.worldOf(case.drawableId)
			assertTrue(abs(movedMesh[0] - copiedFrom[0] - 6f) < tolerance, "probe: ${case.drawableId.raw} moved")

			session.pasteVertices(copy)

			val world = session.model.value.worldOf(case.drawableId)
			assertPlaces(movedMesh, world.copyOf(movedMesh.size), "${case.drawableId.raw}, what was there")
			assertPlaces(FloatArray(case.vertices.size * 2) { component -> copiedFrom[case.vertices[component / 2] * 2 + component % 2] }, world.copyOfRange(movedMesh.size, world.size), "${case.drawableId.raw}, what was pasted")
			assertEquals("notice.clipboard.pastedVertices" to listOf(case.vertices.size.toString()), assertNotNull(session.notice.value).let { notice -> notice.messageKey to notice.arguments })
		}
	}

	/** The canvas mesh is what the Cubism file stores beside the keyforms, so it has to follow to the same place. */
	@Test
	fun theCanvasMeshMovesAsFarAsTheVerticesDo() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val copy = assertNotNull(session.copySelectedVertices())
			val canvasBefore = assertNotNull(session.model.value.meshOf(case.drawableId)).positions
			session.moveMesh(case.drawableId, right = 6f, up = -4f)

			session.pasteVertices(copy)

			val canvas = assertNotNull(session.model.value.meshOf(case.drawableId)).positions
			assertPlaces(FloatArray(case.vertices.size * 2) { component -> canvasBefore[case.vertices[component / 2] * 2 + component % 2] }, canvas.copyOfRange(canvasBefore.size, canvas.size), case.drawableId.raw)
		}
	}

	/** Their keys and weights are the ones the original vertices have at the paste. */
	@Test
	fun theyKeepTheKeysAndWeightsOfTheOriginals() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val copy = assertNotNull(session.copySelectedVertices())
			session.moveMesh(case.drawableId, right = 6f, up = -4f)

			session.pasteVertices(copy)

			val drawable = session.model.value.drawable(case.drawableId)
			val vertexCount = assertNotNull(case.model.meshOf(case.drawableId)).vertexCount

			case.vertices.forEachIndexed { place, original ->
				val pasted = vertexCount + place

				drawable.geometryGrid?.cells?.forEach { cell ->
					assertEquals(cell.form.positionDeltas[original * 2] to cell.form.positionDeltas[original * 2 + 1], cell.form.positionDeltas[pasted * 2] to cell.form.positionDeltas[pasted * 2 + 1], case.drawableId.raw)
				}

				drawable.skin?.influences?.forEach { influence ->
					assertEquals(influence.vertices.indexOf(original).takeIf { member -> member >= 0 }?.let(influence.weights::get), influence.vertices.indexOf(pasted).takeIf { member -> member >= 0 }?.let(influence.weights::get), "${case.drawableId.raw} under ${influence.deformerId.raw}")
				}
			}
		}
	}

	@Test
	fun pastingTwicePutsBothInTheSamePlace() {
		val drawableId = DrawableId("caged")
		val session = editing(rig.model(), drawableId, listOf(0, 1, 2))
		val copy = assertNotNull(session.copySelectedVertices())
		session.moveMesh(drawableId, right = 6f, up = -4f)

		repeat(2) { session.pasteVertices(copy) }

		val world = session.model.value.worldOf(drawableId)
		assertEquals(18, world.size)
		assertPlaces(world.copyOfRange(6, 12), world.copyOfRange(12, 18), "the second paste")
	}

	/** Pasted edges stay edges and stay selected as edges, on each kind of mesh, and are drawn where they were copied. */
	@Test
	fun pastedEdgesKeepEdgeMode() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val before = assertNotNull(case.model.meshOf(case.drawableId))
			val edge = assertNotNull(ElementTopology.ofMesh(before).edges.firstOrNull { edge -> edge.endpointLow in case.vertices && edge.endpointHigh in case.vertices }, "probe: ${case.drawableId.raw} has an edge there")
			session.setMeshSelection(session.meshSelection.value.copy(selectMode = MeshSelectMode.Edge, elementsByOwner = mapOf(ElementOwner.Drawable(case.drawableId) to setOf<MeshElement>(edge))))
			val copiedFrom = session.model.value.worldOf(case.drawableId)

			session.pasteVertices(assertNotNull(session.copySelectedVertices()))

			val pasted = MeshElement.Edge(before.vertexCount, before.vertexCount + 1)
			val world = session.model.value.worldOf(case.drawableId)
			assertContentEquals(before.looseEdges + intArrayOf(pasted.endpointLow, pasted.endpointHigh), assertNotNull(session.model.value.meshOf(case.drawableId)).looseEdges, case.drawableId.raw)
			assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode, case.drawableId.raw)
			assertEquals(setOf<MeshElement>(pasted), session.meshSelection.value.elementsOf(case.drawableId))
			assertPlaces(listOf(edge.endpointLow, edge.endpointHigh).flatMap { vertexIndex -> listOf(copiedFrom[vertexIndex * 2], copiedFrom[vertexIndex * 2 + 1]) }.toFloatArray(), world.copyOfRange(before.vertexCount * 2, world.size), case.drawableId.raw)
		}
	}

	/** Two edges of a triangle select its corners and not the face, and the clipboard holds just that. */
	@Test
	fun aCopyTakesTheSelectedFacesAndNotEveryOneItCovers() {
		val drawableId = DrawableId("left")
		val session = editing(rig.model(), drawableId, listOf(0, 1, 2))
		val whole = assertNotNull(session.copySelectedVertices())
		val edges = setOf<MeshElement>(MeshElement.Edge.of(0, 1), MeshElement.Edge.of(1, 2))
		session.setMeshSelection(session.meshSelection.value.copy(selectMode = MeshSelectMode.Edge, elementsByOwner = mapOf(ElementOwner.Drawable(drawableId) to edges)))
		val open = assertNotNull(session.copySelectedVertices())

		assertEquals(3, whole.triangles.size)
		assertContentEquals(whole.vertices, open.vertices)
		assertEquals(0, open.triangles.size)
		assertContentEquals(intArrayOf(0, 1, 1, 2), open.looseEdges)
		assertEquals(0, whole.looseEdges.size, "its edges are the face's")
	}

	@Test
	fun withNothingSelectedThereIsNoCopyAndNothingIsSaid() {
		val session = editing(rig.model(), DrawableId("left"), emptyList())

		assertNull(session.copySelectedVertices())
		assertNull(session.notice.value)
	}

	/** The bone over the drawable has no keys at the default pose, so there is no place to copy from or paste to. */
	@Test
	fun aDrawableThatIsNotDrawnAtTheDefaultPoseIsLeftAlone() {
		val drawableId = DrawableId("left")
		val session = editing(rig.model(), drawableId, listOf(0, 1, 2))
		val copy = assertNotNull(session.copySelectedVertices())
		val hidden = editing(hiddenAtRest(drawableId), drawableId, listOf(0, 1, 2))
		assertNull(captureDrawableWorld(hidden.model.value, emptyMap(), drawableId), "probe: the drawable is not drawn")
		val before = hidden.model.value

		assertNull(hidden.copySelectedVertices())
		assertEquals("notice.clipboard.verticesNotDrawn", hidden.notice.value?.messageKey)
		val firstNotice = hidden.notice.value

		hidden.pasteVertices(copy)
		assertSame(before, hidden.model.value)
		assertEquals("notice.clipboard.verticesNotDrawn", hidden.notice.value?.messageKey)
		assertTrue(hidden.notice.value !== firstNotice, "the paste says so too")
	}

	/** The rig with a drawable under a bone that is keyed only away from the default pose. */
	private fun hiddenAtRest(drawableId: DrawableId): PuppetModel {
		val model = rig.model()
		val awayFromTheDefault = KeyformGrid(listOf(KeyformAxis(rig.parameterId, floatArrayOf(0.5f, 1f))), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0f, 0f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(0f, 0f, 0f, 1f))))

		return model.copy(
			deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == rig.arm) deformer.copy(geometryGrid = awayFromTheDefault) else deformer },
			drawables = model.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(parentDeformerId = rig.arm) else drawable },
		)
	}
}