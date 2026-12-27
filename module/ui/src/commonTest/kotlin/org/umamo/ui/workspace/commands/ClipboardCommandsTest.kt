package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.canCopyObjects
import org.umamo.edit.clipboard.objectCopyOf
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.pasteHost
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.transform.StructureTestRig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins Cut, Copy, and Paste as commands: when each applies, what it says, and what a paste after a paste does. */
class ClipboardCommandsTest {
	private val rig = StructureTestRig
	private val left = rig.drawable("left")
	private val clipboardIds = listOf("edit.cut", "edit.copy", "edit.paste")

	/** One window: the clipboard it keeps, the scrub it may be in, and the commands over whichever session is open. */
	private class Window {
		val clipboard = EditorClipboard()
		val scrubCancel = ScrubCancelController()

		fun registryOver(session: EditorSession?): CommandRegistry {
			val registry = CommandRegistry()
			registry.registerAll(clipboardCommands(session, SessionAvailability(session), clipboard, scrubCancel, session?.let { live -> pasteObjectsLauncher(pasteHost(live), clipboard) }))

			return registry
		}
	}

	private fun CommandRegistry.applies(id: String): Boolean = assertNotNull(this[id]).availability.isAvailable()

	private fun PuppetModel.childrenOf(id: PartId): List<OrgChild> = partById.getValue(id).children

	private fun EditorSession.lastNotice(): Pair<String, List<String>> = assertNotNull(notice.value).let { notice -> notice.messageKey to notice.arguments }

	// What each does.

	@Test
	fun copyChangesNothingInTheDocumentAndPasteIsOneStep() {
		val session = rig.sessionSelecting(left, rig.deformer(rig.spin))
		val window = Window()
		val commands = window.registryOver(session)
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertTrue(commands.invoke("edit.copy"))
		assertSame(before, session.model.value)
		assertEquals(stepsBefore, session.historyView.value.steps.size)
		assertEquals("notice.clipboard.copied" to listOf("2"), session.lastNotice())

		assertTrue(commands.invoke("edit.paste"))
		assertEquals(before.drawables.size + 1, session.model.value.drawables.size)
		assertEquals(before.deformers.size + 1, session.model.value.deformers.size)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("notice.clipboard.pasted" to listOf("2"), session.lastNotice())

		session.undo()
		assertSame(before, session.model.value)
		assertTrue(commands.applies("edit.paste"), "an undo leaves the clipboard alone")
	}

	@Test
	fun cutTakesTheSelectionOutAndPasteBringsItBackTwice() {
		val session = rig.sessionSelecting(left, SelectionTarget.Deformer(rig.spin))
		val window = Window()
		val commands = window.registryOver(session)
		val before = session.model.value

		assertTrue(commands.invoke("edit.cut"))
		assertEquals("notice.clipboard.cut" to listOf("2"), session.lastNotice())
		assertTrue(session.selection.value.isEmpty)
		assertFalse(commands.applies("edit.cut") || commands.applies("edit.copy"), "nothing is selected any more")

		commands.invoke("edit.paste")
		assertEquals(before.childrenOf(rig.partId), session.model.value.childrenOf(rig.partId))
		assertEquals(before.deformers.map { deformer -> deformer.id }, session.model.value.deformers.map { deformer -> deformer.id })
		commands.invoke("edit.paste")
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(DrawableId("left")), OrgChild.Drawable(DrawableId("left_001"))), session.model.value.childrenOf(rig.partId).take(2))
	}

	@Test
	fun undoingACutLeavesTheClipboardAlone() {
		val session = rig.sessionSelecting(left)
		val window = Window()
		val commands = window.registryOver(session)
		val before = session.model.value
		commands.invoke("edit.cut")
		val held = window.clipboard.content

		session.undo()
		assertSame(before, session.model.value)
		assertSame(assertNotNull(held), window.clipboard.content)
		assertTrue(commands.applies("edit.paste"))
	}

	/** The count is of everything a part brought, since that is what the paste adds. */
	@Test
	fun aPartPastedTwiceGivesTwoBesideEachOther() {
		val session = rig.sessionSelecting(SelectionTarget.Part(rig.partId))
		val commands = Window().registryOver(session)

		commands.invoke("edit.copy")
		assertEquals(listOf("${rig.drawableIds.size + 1}"), session.lastNotice().second)
		commands.invoke("edit.paste")
		commands.invoke("edit.paste")

		assertEquals(listOf<OrgChild>(OrgChild.Part(rig.partId), OrgChild.Part(PartId("body_001")), OrgChild.Part(PartId("body_002"))), session.model.value.rootChildren)
		assertEquals(rig.drawableIds.size, session.model.value.childrenOf(PartId("body_001")).size)
	}

	@Test
	fun aNewCopyForgetsWhatTheLastPasteMade() {
		val session = rig.sessionSelecting(left)
		val window = Window()
		val commands = window.registryOver(session)

		commands.invoke("edit.copy")
		commands.invoke("edit.paste")
		assertEquals(mapOf<SelectionTarget, SelectionTarget>(left to rig.drawable("left_001")), assertIs<ClipboardContent.Objects>(window.clipboard.content).lastPaste)

		commands.invoke("edit.copy")
		assertEquals(emptyMap(), assertIs<ClipboardContent.Objects>(window.clipboard.content).lastPaste)
	}

	@Test
	fun aMaskThatIsGoneIsCountedInTheNotice() {
		val clipped = rig.model().let { model -> model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == DrawableId("left")) drawable.copy(maskedBy = listOf(DrawableId("right"))) else drawable }) }
		val session = EditorSession(clipped)
		session.setSelection(Selection(setOf(left), left))
		val window = Window()
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")

		val held = assertIs<ClipboardContent.Objects>(window.clipboard.content)
		val withoutMask = EditorSession(clipped.withDrawableDeleted(DrawableId("right")))
		window.clipboard.content = held.copy(document = withoutMask.documentKey)
		window.registryOver(withoutMask).invoke("edit.paste")

		assertEquals("notice.clipboard.pastedWithoutLinks" to listOf("1", "1"), withoutMask.lastNotice())
	}

	// When each applies.

	@Test
	fun noneAppliesOutsideObjectMode() {
		for (mode in listOf(EditorMode.Edit, EditorMode.Pose)) {
			val session = rig.sessionSelecting(left)
			val window = Window()
			val commands = window.registryOver(session)
			commands.invoke("edit.copy")
			assertTrue(clipboardIds.all { id -> commands.applies(id) }, "probe: all apply in Object mode")

			session.setMode(mode)
			assertEquals(mode, session.mode.value, "probe: the rig can be in $mode")
			assertEquals(emptyList(), clipboardIds.filter { id -> commands.applies(id) }, "in $mode")
		}
	}

	@Test
	fun noneAppliesDuringAGesture() {
		val session = rig.sessionSelecting(left)
		val window = Window()
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")

		session.beginObjectOperator(MeshOperatorKind.Grab, "viewport-1")
		assertNotNull(session.activeOperator, "probe: the grab runs")
		assertEquals(emptyList(), clipboardIds.filter { id -> commands.applies(id) }, "during a grab")
		session.clearActiveOperator()
		assertTrue(clipboardIds.all { id -> commands.applies(id) })

		window.scrubCancel.cancel = {}
		assertEquals(emptyList(), clipboardIds.filter { id -> commands.applies(id) }, "during a number field's scrub")
	}

	@Test
	fun cutAndCopyApplyOnlyWithSomethingToCopy() {
		val session = rig.sessionSelecting()
		val commands = Window().registryOver(session)
		assertFalse(commands.applies("edit.cut") || commands.applies("edit.copy"), "nothing is selected")

		val meshless = EditorSession(rig.model().let { model -> model.copy(drawables = model.drawables.map { drawable -> drawable.copy(mesh = null) }) })

		for (target in listOf(left, SelectionTarget.Part(rig.partId), rig.deformer(rig.cage))) {
			for (live in listOf(rig.sessionSelecting(target), meshless.apply { setSelection(Selection(setOf(target), target)) })) {
				assertEquals(live.model.value.objectCopyOf(listOf(target)) != null, live.canCopyObjects(), "the test and the copy agree over $target")
			}
		}
	}

	@Test
	fun pasteAppliesOnlyInTheDocumentTheCopyIsFrom() {
		val window = Window()
		val session = rig.sessionSelecting(left)
		assertFalse(window.registryOver(session).applies("edit.paste"), "nothing was copied")
		window.registryOver(session).invoke("edit.copy")

		val other = rig.sessionSelecting(left)
		assertFalse(window.registryOver(other).applies("edit.paste"), "the same puppet opened again is another document")
		assertTrue(window.registryOver(session).applies("edit.paste"))

		window.registryOver(other).invoke("edit.copy")
		assertTrue(window.registryOver(other).applies("edit.paste"), "a copy taken there replaces the last")
		assertFalse(window.registryOver(session).applies("edit.paste"))
	}

	@Test
	fun withNoDocumentNoneApplies() {
		val window = Window()
		val commands = window.registryOver(null)

		assertEquals(emptyList(), clipboardIds.filter { id -> commands.applies(id) })
		assertNull(window.clipboard.content)
	}
}