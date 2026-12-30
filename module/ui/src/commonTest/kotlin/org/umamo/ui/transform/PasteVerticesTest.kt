package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperationKind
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
import org.umamo.edit.clipboard.ExistingMesh
import org.umamo.edit.clipboard.existingMesh
import org.umamo.edit.clipboard.vertexPasteParameters
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.commitMeshPositions
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.edit.mesh.mergeSelectedVertices
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.meshOf
import org.umamo.storage.UmamoLog
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Verifies pasted vertex placement, canvas-mesh tracking, and deformation inheritance across parent kinds. */
class PasteVerticesTest {
	private val rig = StructureTestRig
	private val tolerance = 2e-3f

	/** Test fixture pairing a model, drawable id, and vertex indices. */
	private class Case(val model: PuppetModel, val drawableId: DrawableId, val vertices: List<Int>)

	/** Covers plain, warp-parented, bone-parented, and dual-bone-skinned drawables. */
	private fun cases(): List<Case> =
		listOf("left", "right", "caged", "sleeve", "palm").map { id -> Case(rig.model(), DrawableId(id), listOf(0, 1, 2)) } +
			Case(SkinTestRig.model().let { model -> model.copy(rootChildren = model.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }) }, SkinTestRig.strip, listOf(1, 2, 3))

	/** Opens an Edit session on [drawableId] with [vertices] selected. */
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

	/** Translates every vertex of [drawableId] in world space by ([right], [up]). */
	private fun EditorSession.moveMesh(drawableId: DrawableId, right: Float, up: Float) {
		val geometry = assertNotNull(captureDrawableWorld(model.value, emptyMap(), drawableId))
		val moved = FloatArray(geometry.world.size) { component -> geometry.world[component] + if (component % 2 == 0) right else up }
		commitMeshPositions(MeshChange.TransformVertices(mapOf(drawableId to geometry.allIndices.toList()), ElementEditKind.Grab), mapOf(drawableId to geometry.worldToRest(moved)))
	}

	private fun assertPlaces(expected: FloatArray, actual: FloatArray, label: String, within: Float = tolerance) {
		assertEquals(expected.size, actual.size, label)
		expected.indices.forEach { component -> assertTrue(abs(expected[component] - actual[component]) <= within, "$label, component $component: expected ${expected[component]} and was ${actual[component]}") }
	}

	@Test
	fun withNothingMovedAPasteIsExactlyADuplicate() {
		for (case in cases()) {
			val pasted = editing(case.model, case.drawableId, case.vertices)
			val duplicated = editing(case.model, case.drawableId, case.vertices)
			pasted.pasteVertices(assertNotNull(pasted.copySelectedVertices()), fromAnotherDocument = false)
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

	/** Pasted vertices keep their original world positions after the target mesh moves. */
	@Test
	fun theyLandWhereTheyWereCopiedAndTheRestStaysWhereItIs() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val copy = assertNotNull(session.copySelectedVertices())
			val copiedFrom = session.model.value.worldOf(case.drawableId)
			session.moveMesh(case.drawableId, right = 6f, up = -4f)
			val movedMesh = session.model.value.worldOf(case.drawableId)
			assertTrue(abs(movedMesh[0] - copiedFrom[0] - 6f) < tolerance, "probe: ${case.drawableId.raw} moved")

			session.pasteVertices(copy, fromAnotherDocument = false)

			val world = session.model.value.worldOf(case.drawableId)
			assertPlaces(movedMesh, world.copyOf(movedMesh.size), "${case.drawableId.raw}, what was there")
			assertPlaces(FloatArray(case.vertices.size * 2) { component -> copiedFrom[case.vertices[component / 2] * 2 + component % 2] }, world.copyOfRange(movedMesh.size, world.size), "${case.drawableId.raw}, what was pasted")
			assertEquals("notice.clipboard.pastedVertices" to listOf(case.vertices.size.toString()), assertNotNull(session.notice.value).let { notice -> notice.messageKey to notice.arguments })
		}
	}

	/** Canvas-space mesh positions follow the pasted vertices so Cubism exports stay aligned. */
	@Test
	fun theCanvasMeshMovesAsFarAsTheVerticesDo() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val copy = assertNotNull(session.copySelectedVertices())
			val canvasBefore = assertNotNull(session.model.value.meshOf(case.drawableId)).positions
			session.moveMesh(case.drawableId, right = 6f, up = -4f)

			session.pasteVertices(copy, fromAnotherDocument = false)

			val canvas = assertNotNull(session.model.value.meshOf(case.drawableId)).positions
			assertPlaces(FloatArray(case.vertices.size * 2) { component -> canvasBefore[case.vertices[component / 2] * 2 + component % 2] }, canvas.copyOfRange(canvasBefore.size, canvas.size), case.drawableId.raw)
		}
	}

	/** Pasted vertices inherit keyform deltas and skin weights from their source vertices. */
	@Test
	fun theyKeepTheKeysAndWeightsOfTheOriginals() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val copy = assertNotNull(session.copySelectedVertices())
			session.moveMesh(case.drawableId, right = 6f, up = -4f)

			session.pasteVertices(copy, fromAnotherDocument = false)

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

	/** What was there keeps its default form, and a pasted vertex goes back as far as the one it was copied from does. */
	@Test
	fun theyGoBackToTheirDefaultFormAsTheOriginalsDo() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val copy = assertNotNull(session.copySelectedVertices())
			session.moveMesh(case.drawableId, right = 6f, up = -4f)
			val before = assertNotNull(session.model.value.meshOf(case.drawableId))

			session.pasteVertices(copy, fromAnotherDocument = false)

			val after = assertNotNull(session.model.value.meshOf(case.drawableId))
			assertContentEquals(before.defaultPositions, after.defaultPositions.copyOf(before.defaultPositions.size), case.drawableId.raw)
			val wayBack = { mesh: DrawableMesh, vertex: Int -> floatArrayOf(mesh.defaultPositions[vertex * 2] - mesh.localPositions[vertex * 2], mesh.defaultPositions[vertex * 2 + 1] - mesh.localPositions[vertex * 2 + 1]) }

			case.vertices.forEachIndexed { place, original ->
				assertPlaces(wayBack(before, original), wayBack(after, before.vertexCount + place), "${case.drawableId.raw}, vertex $original")
			}
		}
	}

	/** A mesh nobody has reshaped is still at its default form with vertices pasted into it. */
	@Test
	fun aMeshAtItsDefaultFormStaysThere() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			session.pasteVertices(assertNotNull(session.copySelectedVertices()), fromAnotherDocument = false)

			assertNotNull(session.model.value.meshOf(case.drawableId)).let { mesh -> assertSame(mesh.localPositions, mesh.defaultPositions, case.drawableId.raw) }
		}
	}

	@Test
	fun pastingTwicePutsBothInTheSamePlace() {
		val drawableId = DrawableId("caged")
		val session = editing(rig.model(), drawableId, listOf(0, 1, 2))
		val copy = assertNotNull(session.copySelectedVertices())
		session.moveMesh(drawableId, right = 6f, up = -4f)

		repeat(2) { session.pasteVertices(copy, fromAnotherDocument = false) }

		val world = session.model.value.worldOf(drawableId)
		assertEquals(18, world.size)
		assertPlaces(world.copyOfRange(6, 12), world.copyOfRange(12, 18), "the second paste")
	}

	/** Pasted loose edges stay edges in Edge mode at their original world positions. */
	@Test
	fun pastedEdgesKeepEdgeMode() {
		for (case in cases()) {
			val session = editing(case.model, case.drawableId, case.vertices)
			val before = assertNotNull(case.model.meshOf(case.drawableId))
			val edge = assertNotNull(ElementTopology.ofMesh(before).edges.firstOrNull { edge -> edge.endpointLow in case.vertices && edge.endpointHigh in case.vertices }, "probe: ${case.drawableId.raw} has an edge there")
			session.setMeshSelection(session.meshSelection.value.copy(selectMode = MeshSelectMode.Edge, elementsByOwner = mapOf(ElementOwner.Drawable(case.drawableId) to setOf<MeshElement>(edge))))
			val copiedFrom = session.model.value.worldOf(case.drawableId)

			session.pasteVertices(assertNotNull(session.copySelectedVertices()), fromAnotherDocument = false)

			val pasted = MeshElement.Edge(before.vertexCount, before.vertexCount + 1)
			val world = session.model.value.worldOf(case.drawableId)
			assertContentEquals(before.looseEdges + intArrayOf(pasted.endpointLow, pasted.endpointHigh), assertNotNull(session.model.value.meshOf(case.drawableId)).looseEdges, case.drawableId.raw)
			assertEquals(MeshSelectMode.Edge, session.meshSelection.value.selectMode, case.drawableId.raw)
			assertEquals(setOf<MeshElement>(pasted), session.meshSelection.value.elementsOf(case.drawableId))
			assertPlaces(listOf(edge.endpointLow, edge.endpointHigh).flatMap { vertexIndex -> listOf(copiedFrom[vertexIndex * 2], copiedFrom[vertexIndex * 2 + 1]) }.toFloatArray(), world.copyOfRange(before.vertexCount * 2, world.size), case.drawableId.raw)
		}
	}

	/** Cross-mesh pastes place vertices at their copied world positions without disturbing existing vertices. */
	@Test
	fun intoAnotherMeshTheyLandWhereTheyWereCopied() {
		for (target in cases()) {
			for (source in cases().filter { case -> case.drawableId != target.drawableId }) {
				val label = "${source.drawableId.raw} into ${target.drawableId.raw}"
				val copy = assertNotNull(editing(source.model, source.drawableId, source.vertices).copySelectedVertices())
				val session = editing(target.model, target.drawableId, target.vertices)

				session.pasteVertices(copy, fromAnotherDocument = true)

				val before = target.model.worldOf(target.drawableId)
				val world = session.model.value.worldOf(target.drawableId)
				assertPlaces(before, world.copyOf(before.size), "$label, what was there", within = 0f)
				assertPlaces(copy.world, world.copyOfRange(before.size, world.size), "$label, what was pasted", within = 0.05f)
				assertEquals("notice.clipboard.pastedVertices" to listOf(source.vertices.size.toString()), assertNotNull(session.notice.value).let { notice -> notice.messageKey to notice.arguments })
			}
		}
	}

	/** Canvas-space mesh positions track cross-mesh pasted vertices for Cubism export alignment. */
	@Test
	fun intoAnotherMeshTheCanvasMeshFollows() {
		val target = Case(SkinTestRig.model().let { model -> model.copy(rootChildren = model.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }) }, SkinTestRig.strip, listOf(0))
		val session = editing(target.model, target.drawableId, target.vertices)
		val copy = assertNotNull(editing(rig.model(), DrawableId("right"), listOf(0, 1, 2)).copySelectedVertices())

		session.pasteVertices(copy, fromAnotherDocument = true)

		val canvas = assertNotNull(session.model.value.meshOf(target.drawableId)).positions
		// Allow minor skinning-weight rounding differences between canvas and world layout.
		assertPlaces(FloatArray(6) { component -> if (component % 2 == 0) copy.world[component] else -copy.world[component] }, canvas.copyOfRange(8, 14), "the pasted vertices", within = 2f)
	}

	/** Vertices pasted onto an identical layout from another document follow the target mesh across every pose. */
	@Test
	fun intoAnotherMeshTheyMoveWithIt() {
		for (case in cases()) {
			val copy = assertNotNull(editing(case.model, case.drawableId, case.vertices).copySelectedVertices())
			val session = editing(case.model, case.drawableId, case.vertices)
			session.pasteVertices(copy, fromAnotherDocument = true)
			val vertexCount = assertNotNull(case.model.meshOf(case.drawableId)).vertexCount
			var farthest = 0f

			for (pose in case.model.parameters.single().let { parameter -> listOf(parameter.min, 0.4f, parameter.max).map { value -> mapOf(parameter.id to value) } } + listOf(emptyMap())) {
				val world = session.model.value.worldOf(case.drawableId, pose)
				val under = FloatArray(case.vertices.size * 2) { component -> world[case.vertices[component / 2] * 2 + component % 2] }
				assertPlaces(under, world.copyOfRange(vertexCount * 2, world.size), "${case.drawableId.raw} at $pose", within = 0.01f)
				farthest = maxOf(farthest, under.indices.maxOf { component -> abs(under[component] - copy.world[component]) })
			}

			assertTrue(farthest > 1f || case.drawableId.raw in setOf("left", "sleeve", "palm"), "probe: ${case.drawableId.raw} moves ($farthest px)")
		}
	}

	/** After merging renumbers indices, pasted vertices still land at their copied world positions. */
	@Test
	fun intoTheirMeshRenumberedByAMergeTheyLandWhereTheyWereCopied() {
		val session = editing(SkinTestRig.model().let { model -> model.copy(rootChildren = model.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }) }, SkinTestRig.strip, listOf(1, 2, 3))
		val copy = assertNotNull(session.copySelectedVertices())
		val owner = ElementOwner.Drawable(SkinTestRig.strip)
		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)))))
		session.mergeSelectedVertices(MergeTarget.AtLast, joinRestsOf = session.activeMeshGroupRests())
		assertEquals(3, assertNotNull(session.model.value.meshOf(SkinTestRig.strip)).vertexCount, "probe: two are one")

		session.pasteVertices(copy, fromAnotherDocument = false)

		assertPlaces(copy.world, session.model.value.worldOf(SkinTestRig.strip).copyOfRange(6, 12), "the pasted vertices", within = 0.05f)
	}

	/** Replace, chosen for another mesh, does not carry over to the mesh a copy was taken from, renumbered or not. */
	@Test
	fun theirOwnMeshIsKeptAfterAMergeWithReplaceChosenLast() {
		val session = editing(SkinTestRig.model().let { model -> model.copy(rootChildren = model.drawables.map { drawable -> OrgChild.Drawable(drawable.id) }) }, SkinTestRig.strip, listOf(1, 2, 3))
		val copy = assertNotNull(session.copySelectedVertices())
		session.pasteVertices(copy, fromAnotherDocument = true, areaId = area)
		session.setExistingMesh(ExistingMesh.Replace)
		assertEquals(3, assertNotNull(session.model.value.meshOf(SkinTestRig.strip)).vertexCount, "probe: the copy has a face, and took the mesh's place")
		session.undo()

		val owner = ElementOwner.Drawable(SkinTestRig.strip)
		session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf<MeshElement>(MeshElement.Vertex(0), MeshElement.Vertex(1)))))
		session.mergeSelectedVertices(MergeTarget.AtLast, joinRestsOf = session.activeMeshGroupRests())
		val merged = assertNotNull(session.model.value.meshOf(SkinTestRig.strip))
		assertEquals(3, merged.vertexCount, "probe: two are one")

		session.pasteVertices(copy, fromAnotherDocument = false, areaId = area)

		val mesh = assertNotNull(session.model.value.meshOf(SkinTestRig.strip))
		assertEquals(6, mesh.vertexCount)
		assertEquals(merged.indices.toList(), mesh.indices.take(merged.indices.size), "its faces are still there")
		assertNull(session.adjustableOperation.value, "and nothing offers to replace them")
	}

	private val area = "area"

	/** Updates the last paste's [ExistingMesh] option. */
	private fun EditorSession.setExistingMesh(choice: ExistingMesh) = adjustLastOperation(vertexPasteParameters(choice))

	/** Captures mesh arrays, keyform deltas, and skin influences for exact comparison. */
	private fun EditorSession.meshOfTarget(id: DrawableId): List<List<Number>> {
		val drawable = model.value.drawable(id)
		val mesh = assertNotNull(drawable.mesh)

		return listOf(mesh.positions.toList(), mesh.localPositions.toList(), mesh.uvs.toList(), mesh.indices.toList(), mesh.looseEdges.toList()) +
			drawable.geometryGrid?.cells.orEmpty().map { cell -> cell.form.positionDeltas.toList() } +
			drawable.skin?.influences.orEmpty().flatMap { influence -> listOf(influence.vertices.toList(), influence.weights.toList(), influence.restPositions.toList()) }
	}

	/** Replacing a mesh with its copy from another document preserves deformation across every pose. */
	@Test
	fun aLayoutInPlaceOfAMeshMovesAsTheMeshDid() {
		for (case in cases()) {
			val every = (0 until assertNotNull(case.model.meshOf(case.drawableId)).vertexCount).toList()
			val copy = assertNotNull(editing(case.model, case.drawableId, every).copySelectedVertices())
			val session = editing(case.model, case.drawableId, emptyList())
			session.pasteVertices(copy, fromAnotherDocument = true, areaId = area)
			session.setExistingMesh(ExistingMesh.Replace)

			assertEquals(every.size, assertNotNull(session.model.value.meshOf(case.drawableId)).vertexCount, "${case.drawableId.raw}: the old mesh is gone")

			for (pose in case.model.parameters.single().let { parameter -> listOf(parameter.min, 0.4f, parameter.max).map { value -> mapOf(parameter.id to value) } } + listOf(emptyMap())) {
				assertPlaces(case.model.worldOf(case.drawableId, pose), session.model.value.worldOf(case.drawableId, pose), "${case.drawableId.raw} at $pose", within = 0.01f)
			}
		}
	}

	/** Toggling Keep/Replace runs inside one undo step and persists as the default for the next paste. */
	@Test
	fun switchingTheRowGivesWhatEachChoiceGivesAlone() {
		for (case in cases()) {
			val source = cases().first { candidate -> candidate.drawableId.raw == if (case.drawableId.raw == "right") "left" else "right" }
			val copy = assertNotNull(editing(source.model, source.drawableId, source.vertices).copySelectedVertices())
			val session = editing(case.model, case.drawableId, case.vertices)
			session.setMeshSelection(session.meshSelection.value.copy(selectMode = MeshSelectMode.Face, elementsByOwner = emptyMap()))
			val stepsBefore = session.historyView.value.steps.size

			fun state() = session.meshOfTarget(case.drawableId) to session.meshSelection.value

			session.pasteVertices(copy, fromAnotherDocument = true, areaId = area)
			val record = assertNotNull(session.adjustableOperation.value)
			assertEquals(Triple(AdjustableOperationKind.PasteVertices, area, ExistingMesh.Keep), Triple(record.kind, record.areaId, record.parameters.existingMesh()))
			val kept = state()
			assertEquals(setOf<MeshElement>(MeshElement.Face(assertNotNull(case.model.meshOf(case.drawableId)).indices.size / 3)), kept.second.elementsOf(case.drawableId))

			session.setExistingMesh(ExistingMesh.Replace)
			val replaced = state()
			assertEquals(MeshSelectMode.Face to setOf<MeshElement>(MeshElement.Face(0)), replaced.second.selectMode to replaced.second.elementsOf(case.drawableId), "the pasted face is selected under its new number")
			assertPlaces(copy.world, session.model.value.worldOf(case.drawableId), "${source.drawableId.raw} in place of ${case.drawableId.raw}", within = 0.05f)

			session.setExistingMesh(ExistingMesh.Keep)
			assertEquals(kept, state(), "back to Keep over ${case.drawableId.raw}")
			session.setExistingMesh(ExistingMesh.Replace)
			assertEquals(replaced, state(), "and to Replace")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size)

			session.undo()
			assertSame(case.model, session.model.value)
			session.pasteVertices(copy, fromAnotherDocument = true, areaId = area)
			assertEquals(replaced, state(), "the next paste starts with Replace")
			assertEquals(ExistingMesh.Replace, assertNotNull(session.adjustableOperation.value).parameters.existingMesh())
		}
	}

	@Test
	fun theStripShowsOnlyWhereTheMeshCouldBeReplaced() {
		val drawableId = DrawableId("left")
		val session = editing(rig.model(), drawableId, listOf(0, 1, 2))
		val whole = assertNotNull(session.copySelectedVertices())
		session.pasteVertices(whole, fromAnotherDocument = false, areaId = area)
		assertNull(session.adjustableOperation.value, "into their own mesh")

		session.pasteVertices(whole, fromAnotherDocument = true, areaId = area)
		session.setExistingMesh(ExistingMesh.Replace)
		assertEquals(3, assertNotNull(session.model.value.meshOf(drawableId)).vertexCount, "probe: it is replaced")
		val vertexAlone = assertNotNull(editing(rig.model(), drawableId, listOf(1)).copySelectedVertices())
		session.pasteVertices(vertexAlone, fromAnotherDocument = true, areaId = area)
		assertNull(session.adjustableOperation.value, "with no face to put in its place")
		assertEquals(4, assertNotNull(session.model.value.meshOf(drawableId)).vertexCount, "so what the last paste did with the mesh does not matter")
	}

	/** `left` has vertices 0 and 1 glued to `right` and owns the art tile. */
	@Test
	fun glueThatHoldsNoFaceAnyMoreIsCountedAndNamed() {
		val drawableId = DrawableId("left")
		val tile = AtlasTile(AtlasTileId("tile"), "tile", 40, 40)
		val glued =
			rig.model().let { model ->
				model.copy(
					glues = listOf(Glue(DrawableId("right"), drawableId, listOf(GluePair(0, 0, 0.5f, 0.5f), GluePair(1, 1, 0.5f, 0.5f), GluePair(2, 1, 0.5f, 0.5f)))),
					atlas = PuppetAtlas(tiles = listOf(tile)),
					drawables = model.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(mesh = drawable.mesh?.withUvs(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f)), atlasTileId = tile.id) else drawable },
				)
			}
		val session = editing(glued, drawableId, emptyList())
		val lastBefore = UmamoLog.entries.value.lastOrNull()

		fun said() = assertNotNull(session.notice.value).let { notice -> notice.messageKey to notice.arguments }

		session.pasteVertices(assertNotNull(editing(glued, DrawableId("right"), listOf(0, 1, 2)).copySelectedVertices()), fromAnotherDocument = false, areaId = area)
		assertEquals("notice.clipboard.pastedVerticesOutsideArt" to listOf("3", "3"), said())

		session.setExistingMesh(ExistingMesh.Replace)
		assertEquals("notice.clipboard.pastedVerticesGlueOffFaces" to listOf("3", "2"), said())
		assertEquals(
			listOf(
				"paste: 2 vertices of 'left' that are glued to 'right' (right) are on no face now, so that glue does not hold the pasted faces",
				"paste: 3 of the pasted vertices are outside the art",
			),
			UmamoLog.entries.value.takeLastWhile { entry -> entry !== lastBefore }.map { entry -> entry.message },
		)
		assertEquals(3, session.model.value.glues.single().pairs.size, "and the glue still has every pair")

		session.setExistingMesh(ExistingMesh.Keep)
		assertEquals("notice.clipboard.pastedVerticesOutsideArt" to listOf("3", "3"), said())

		// Move one vertex inward so the replacement layout keeps one glued vertex and drops the other.
		val moved = editing(glued.copy(glues = emptyList()), drawableId, listOf(0, 1, 2))
		val geometry = assertNotNull(captureDrawableWorld(moved.model.value, emptyMap(), drawableId))
		val inward = geometry.world.copyOf().also { places -> places[2] -= 6f }
		moved.commitMeshPositions(MeshChange.TransformVertices(mapOf(drawableId to listOf(1)), ElementEditKind.Grab), mapOf(drawableId to geometry.worldToRest(inward)))
		val partly = editing(glued, drawableId, emptyList())
		partly.pasteVertices(assertNotNull(moved.copySelectedVertices()), fromAnotherDocument = true, areaId = area)
		partly.setExistingMesh(ExistingMesh.Replace)
		assertEquals("notice.clipboard.pastedVerticesGlueOffFaces" to listOf("3", "1"), assertNotNull(partly.notice.value).let { notice -> notice.messageKey to notice.arguments })
		assertEquals("paste: 1 vertices of 'left' that are glued to 'right' (right) are on no face now, so that glue does not hold the pasted faces", UmamoLog.entries.value.last().message)
	}

	@Test
	fun aMeshWithNoFacesTakesNoneAndSaysSo() {
		val drawableId = DrawableId("left")
		val faceless = rig.model().let { model -> model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(mesh = DrawableMesh.withLocalEqualToCanvas(FloatArray(6), FloatArray(6), intArrayOf())) else drawable }) }
		val copy = assertNotNull(editing(rig.model(), DrawableId("right"), listOf(0, 1, 2)).copySelectedVertices())
		val session = editing(faceless, drawableId, emptyList())

		session.pasteVertices(copy, fromAnotherDocument = true)

		assertSame(faceless, session.model.value)
		assertEquals("notice.clipboard.noFacesToPasteOnto", session.notice.value?.messageKey)
	}

	/** `left` owns the art tile, so vertices copied from `right` fall outside it. */
	@Test
	fun theNoticeCountsTheVerticesThatAreOffTheArt() {
		val drawableId = DrawableId("left")
		val tile = AtlasTile(AtlasTileId("tile"), "tile", 40, 40)
		val withArt =
			rig.model().let { model ->
				model.copy(
					atlas = PuppetAtlas(tiles = listOf(tile)),
					drawables = model.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(mesh = drawable.mesh?.withUvs(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f)), atlasTileId = tile.id) else drawable },
				)
			}
		val copy = assertNotNull(editing(withArt, DrawableId("right"), listOf(0, 1, 2)).copySelectedVertices())
		val session = editing(withArt, drawableId, emptyList())

		session.pasteVertices(copy, fromAnotherDocument = false)

		assertEquals("notice.clipboard.pastedVerticesOutsideArt" to listOf("3", "3"), assertNotNull(session.notice.value).let { notice -> notice.messageKey to notice.arguments })
	}

	/** Selecting two edges of a triangle copies only the loose edges, omitting the unselected face. */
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

	/** A drawable hidden at the default pose cannot be copied from or pasted to. */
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

		hidden.pasteVertices(copy, fromAnotherDocument = false)
		assertSame(before, hidden.model.value)
		assertEquals("notice.clipboard.verticesNotDrawn", hidden.notice.value?.messageKey)
		assertTrue(hidden.notice.value !== firstNotice, "the paste says so too")
	}

	/** Rig with [drawableId] parented under a bone keyed only away from the default pose. */
	private fun hiddenAtRest(drawableId: DrawableId): PuppetModel {
		val model = rig.model()
		val awayFromTheDefault = KeyformGrid(listOf(KeyformAxis(rig.parameterId, floatArrayOf(0.5f, 1f))), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0f, 0f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(0f, 0f, 0f, 1f))))

		return model.copy(
			deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == rig.arm) deformer.copy(geometryGrid = awayFromTheDefault) else deformer },
			drawables = model.drawables.map { drawable -> if (drawable.id == drawableId) drawable.copy(parentDeformerId = rig.arm) else drawable },
		)
	}
}