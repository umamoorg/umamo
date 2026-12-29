package org.umamo.ui.workspace.commands

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.mesh.MergeTarget
import org.umamo.edit.mesh.mergeSelectedVertices
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.meshOf
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.pasteHost
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.transform.StructureTestRig
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins Copy and Paste of vertices as commands: when each applies in Edit mode, and what each says and leaves. */
class VertexClipboardCommandsTest {
	private val rig = StructureTestRig
	private val left = DrawableId("left")
	private val right = DrawableId("right")
	private val clipboardIds = listOf("edit.cut", "edit.copy", "edit.paste")
	private val overViewport = HoveredSurface("viewport", SpaceKind.Viewport2D)

	/** One window with the pointer over [hovered], and the commands over whichever session is open. */
	private class Window(var hovered: HoveredSurface?) {
		val clipboard = EditorClipboard()
		val scrubCancel = ScrubCancelController()

		fun registryOver(session: EditorSession): CommandRegistry {
			val registry = CommandRegistry()
			registry.registerAll(clipboardCommands(session, SessionAvailability(session), clipboard, scrubCancel, CommandRouting({ hovered }, { HoveredSurface("lastViewport", SpaceKind.Viewport2D) }), KeyformSheetViews(), null, pasteObjectsLauncher(pasteHost(session), clipboard)))

			return registry
		}
	}

	private fun CommandRegistry.applying(argument: Any? = null): List<String> = clipboardIds.filter { id -> assertNotNull(this[id]).isAvailable(argument) }

	private fun EditorSession.vertexCountOf(id: DrawableId): Int = assertNotNull(model.value.meshOf(id)).vertexCount

	/** Selects [vertices] of [active], in an Edit session over [owners]. */
	private fun EditorSession.select(active: DrawableId, vertices: List<Int>, owners: List<DrawableId> = listOf(active)) {
		val owner = ElementOwner.Drawable(active)
		setMeshSelection(MeshSelection(owners = owners.map { id -> ElementOwner.Drawable(id) }, activeOwner = owner, elementsByOwner = mapOf(owner to vertices.mapTo(LinkedHashSet<MeshElement>()) { vertexIndex -> MeshElement.Vertex(vertexIndex) })))
	}

	/** An Edit session over both plain drawables of the rig, with every vertex of the left one selected. */
	private fun editing(): EditorSession =
		rig.sessionSelecting(rig.drawable("right"), rig.drawable("left")).apply {
			setMode(EditorMode.Edit)
			select(left, listOf(0, 1, 2), owners = listOf(right, left))
			assertEquals(EditorMode.Edit, mode.value, "probe: the rig can be in Edit mode")
		}

	@Test
	fun copyChangesNothingAndPasteAddsTheVerticesInOneStep() {
		val session = editing()
		val window = Window(overViewport)
		val commands = window.registryOver(session)
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertTrue(commands.invoke("edit.copy"))
		assertSame(before, session.model.value)
		assertEquals("notice.clipboard.copiedVertices" to listOf("3"), assertNotNull(session.notice.value).let { notice -> notice.messageKey to notice.arguments })
		assertSame(session.documentKey, assertIs<ClipboardContent.Vertices>(window.clipboard.content).document)

		assertTrue(commands.invoke("edit.paste"))
		assertEquals(6, session.vertexCountOf(left))
		assertEquals(3, session.vertexCountOf(right))
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("notice.clipboard.pastedVertices" to listOf("3"), assertNotNull(session.notice.value).let { notice -> notice.messageKey to notice.arguments })
		assertEquals(setOf<MeshElement>(MeshElement.Vertex(3), MeshElement.Vertex(4), MeshElement.Vertex(5)), session.meshSelection.value.elementsOf(left))
		assertEquals(null, session.activeOperator, "no grab follows")

		session.undo()
		assertSame(before, session.model.value)
	}

	/** Copy takes the active mesh's vertices alone, as Duplicate does, so with none on it there is nothing to copy. */
	@Test
	fun copyAppliesOnlyWithAVertexOfTheActiveMeshSelected() {
		val session = editing()
		val commands = Window(overViewport).registryOver(session)
		assertEquals(listOf("edit.copy"), commands.applying())

		val onTheOther = session.meshSelection.value.copy(activeOwner = ElementOwner.Drawable(right), activeElement = null)
		session.setMeshSelection(onTheOther)
		assertEquals(false, session.meshSelection.value.isEmpty, "probe: the other mesh has vertices selected")
		assertEquals(emptyList(), commands.applying())
	}

	@Test
	fun cutNeverAppliesInEditMode() {
		val session = editing()
		val commands = Window(overViewport).registryOver(session)
		commands.invoke("edit.copy")

		assertEquals(listOf("edit.copy", "edit.paste"), commands.applying())
		val before = session.model.value
		assertEquals(false, commands.invoke("edit.cut"))
		assertSame(before, session.model.value)
	}

	/** They go into the active mesh, whichever they are from, and into the one of another puppet. */
	@Test
	fun pasteAppliesWithAnyMeshActive() {
		val session = editing()
		val window = Window(overViewport)
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")

		session.select(right, emptyList(), owners = listOf(right, left))
		assertEquals(listOf("edit.paste"), commands.applying(), "another mesh, with nothing selected")
		assertTrue(commands.invoke("edit.paste"))
		assertEquals(6 to 3, session.vertexCountOf(right) to session.vertexCountOf(left))
		assertEquals(AdjustableOperationKind.PasteVertices to "viewport", session.adjustableOperation.value?.let { record -> record.kind to record.areaId }, "the strip is where the pointer is")

		session.select(left, listOf(0, 1))
		session.mergeSelectedVertices(MergeTarget.AtCenter)
		assertEquals(2, session.vertexCountOf(left), "probe: two vertices were merged")
		assertEquals(listOf("edit.copy", "edit.paste"), commands.applying(), "their mesh, renumbered")

		val elsewhere = editing()
		val commandsElsewhere = window.registryOver(elsewhere)
		assertEquals(listOf("edit.copy", "edit.paste"), commandsElsewhere.applying(), "a mesh in another puppet")
		assertTrue(commandsElsewhere.invoke("edit.paste"))
		assertEquals(6, elsewhere.vertexCountOf(left))
	}

	/** A mesh with the same id in another puppet is not theirs, so the paste goes by that puppet's world origin. */
	@Test
	fun fromAnotherPuppetTheyKeepTheirDistanceFromTheWorldOrigin() {
		val window = Window(overViewport)
		window.registryOver(editing()).invoke("edit.copy")
		val elsewhere = EditorSession(rig.model().copy(worldOriginX = 50f, worldOriginZ = -20f)).apply { setSelection(Selection(setOf(rig.drawable("left")), rig.drawable("left"))) }
		elsewhere.setMode(EditorMode.Edit)

		window.registryOver(elsewhere).invoke("edit.paste")

		val positions = assertNotNull(elsewhere.model.value.meshOf(left)).positions
		assertEquals(listOf(positions[0] + 50f, positions[1] + 20f), positions.slice(6..7), "canvas y runs down")
	}

	/** There the pointer is on keys or objects, which these commands leave alone in Edit mode. */
	@Test
	fun noneAppliesOverAKeyformSheetOrOnAnOutlinerRow() {
		val session = editing()
		val window = Window(overViewport)
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")

		assertEquals(emptyList(), commands.applying(SelectionTarget.Drawable(left).let { target -> Selection(setOf(target), target) }), "on a row")

		window.hovered = HoveredSurface("sheet", SpaceKind.KeyformSheet)
		assertEquals(emptyList(), commands.applying(), "over a keyform sheet")

		for (hovered in listOf(null, HoveredSurface("uv", SpaceKind.UvEditor), HoveredSurface("outliner", SpaceKind.Outliner))) {
			window.hovered = hovered
			assertEquals(listOf("edit.copy", "edit.paste"), commands.applying(), "over ${hovered?.kind}")
		}
	}

	@Test
	fun verticesPasteInEditModeAloneAndObjectsOutsideIt() {
		val session = editing()
		val window = Window(overViewport)
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")

		for (mode in listOf(EditorMode.Object, EditorMode.Pose)) {
			session.setMode(mode)
			assertEquals(mode, session.mode.value, "probe: the rig can be in $mode")
			assertTrue("edit.paste" !in commands.applying(), "in $mode")
		}

		session.setMode(EditorMode.Object)
		commands.invoke("edit.copy")
		assertIs<ClipboardContent.Objects>(window.clipboard.content, "Object mode copies objects")
		assertTrue("edit.paste" in commands.applying())
		session.setMode(EditorMode.Edit)
		assertTrue("edit.paste" !in commands.applying())
	}

	@Test
	fun noneAppliesOverALatticeAndPasteNotOverABone() {
		val window = Window(overViewport)
		window.registryOver(editing()).invoke("edit.copy")
		assertIs<ClipboardContent.Vertices>(window.clipboard.content, "probe: vertices are held")

		for ((target, applying) in listOf(rig.deformer(rig.cage) to emptyList(), rig.deformer(rig.arm) to listOf("edit.copy"))) {
			val session = rig.sessionSelecting(target)
			session.setMode(EditorMode.Edit)
			val owner = assertNotNull(session.meshSelection.value.activeOwner, "probe: the session edits $target")
			session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf(MeshElement.Vertex(0), MeshElement.Vertex(1)))))

			assertEquals(applying, window.registryOver(session).applying(), "over $target")
		}
	}

	@Test
	fun noneAppliesDuringAGesture() {
		val session = editing()
		val window = Window(overViewport)
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")

		session.beginMeshOperator(MeshOperatorKind.Grab, "viewport")
		assertNotNull(session.activeOperator, "probe: the grab runs")
		assertEquals(emptyList(), commands.applying(), "during a grab")
		session.clearActiveOperator()
		assertEquals(listOf("edit.copy", "edit.paste"), commands.applying())

		window.scrubCancel.cancel = {}
		assertEquals(emptyList(), commands.applying(), "during a number field's scrub")
	}
}