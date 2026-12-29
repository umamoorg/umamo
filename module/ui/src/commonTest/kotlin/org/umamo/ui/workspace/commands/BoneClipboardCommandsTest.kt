package org.umamo.ui.workspace.commands

import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.MatchingParameters
import org.umamo.edit.clipboard.objectPasteParameters
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.RotationPivotForm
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
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins Copy and Paste of bones in Edit mode as commands: which bones a copy takes, where a paste can go, and what each says. */
class BoneClipboardCommandsTest {
	private val rig = StructureTestRig
	private val head = MeshElement.Vertex(BONE_HEAD_VERTEX)
	private val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
	private val clipboardIds = listOf("edit.cut", "edit.copy", "edit.paste")
	private val handCopy = DeformerId("hand_001")

	/** One window with the pointer over [hovered], and the commands over whichever session is open. */
	private class Window(var hovered: HoveredSurface? = HoveredSurface("viewport", SpaceKind.Viewport2D)) {
		val clipboard = EditorClipboard()
		val scrubCancel = ScrubCancelController()

		fun registryOver(session: EditorSession): CommandRegistry {
			val registry = CommandRegistry()
			registry.registerAll(clipboardCommands(session, SessionAvailability(session), clipboard, scrubCancel, CommandRouting({ hovered }, { HoveredSurface("lastViewport", SpaceKind.Viewport2D) }), KeyformSheetViews(), null, pasteObjectsLauncher(pasteHost(session), clipboard)))

			return registry
		}
	}

	private fun CommandRegistry.applying(argument: Any? = null): List<String> = clipboardIds.filter { id -> assertNotNull(this[id]).isAvailable(argument) }

	private fun EditorSession.lastNotice(): Pair<String, List<String>> = assertNotNull(notice.value).let { notice -> notice.messageKey to notice.arguments }

	private fun EditorSession.boneIds(): List<DeformerId> = model.value.deformers.filterIsInstance<Deformer.Rotation>().map { bone -> bone.id }

	/** An Edit session over the bones [points] names, the last active, with those points of each selected. */
	private fun editing(vararg points: Pair<DeformerId, List<MeshElement>>, session: EditorSession = EditorSession(rig.model())): EditorSession =
		session.apply {
			val targets = points.map { (boneId, _) -> rig.deformer(boneId) }
			setSelection(Selection(targets.toSet(), targets.last()))
			setMode(EditorMode.Edit)
			assertEquals(points.map { (boneId, _) -> boneId }, meshSelection.value.boneIds, "probe: the session edits the bones")
			setMeshSelection(meshSelection.value.copy(elementsByOwner = points.associate { (boneId, elements) -> ElementOwner.Bone(boneId) to elements.toSet() }))
		}

	@Test
	fun copyChangesNothingAndPasteAddsTheBoneInOneStepWhereItWas() {
		val session = editing(rig.hand to listOf(head, tail))
		val window = Window()
		val commands = window.registryOver(session)
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertTrue(commands.invoke("edit.copy"))
		assertSame(before, session.model.value)
		assertEquals("notice.clipboard.copied" to listOf("1"), session.lastNotice())
		assertEquals(setOf(rig.deformer(rig.hand)), assertIs<ClipboardContent.Objects>(window.clipboard.content).objects.targets)

		assertTrue(commands.invoke("edit.paste"))
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("notice.clipboard.pasted" to listOf("1"), session.lastNotice())
		assertEquals(rig.arm, assertNotNull(session.model.value.deformerById[handCopy]).parent, "in the bone its original is in")
		val original = assertNotNull(bonePoseAt(session.model.value, emptyMap(), rig.hand))
		val copy = assertNotNull(bonePoseAt(session.model.value, emptyMap(), handCopy))
		assertEquals(listOf(original.headWorldX, original.headWorldZ, original.tailWorldX, original.tailWorldZ), listOf(copy.headWorldX, copy.headWorldZ, copy.tailWorldX, copy.tailWorldZ))
		assertEquals(listOf(rig.hand, handCopy) to listOf(handCopy), session.meshSelection.value.let { edited -> edited.boneIds to edited.wholeBoneIds })
		assertNull(session.activeOperator, "no grab follows")

		commands.invoke("edit.paste")
		assertEquals(listOf(rig.hand, handCopy, DeformerId("hand_002")), session.meshSelection.value.boneIds)

		session.undo()
		session.undo()
		assertSame(before, session.model.value)
		assertEquals(listOf(rig.hand), session.meshSelection.value.boneIds)
	}

	@Test
	fun aCopyTakesTheBonesSelectedWholeAndKeepsThemTogether() {
		val both = editing(rig.arm to listOf(head, tail), rig.hand to listOf(head, tail))
		both.setMeshSelection(both.meshSelection.value.copy(activeOwner = ElementOwner.Bone(rig.arm)))
		val commands = Window().registryOver(both)
		commands.invoke("edit.copy")
		commands.invoke("edit.paste")
		assertEquals(DeformerId("arm_001"), assertNotNull(both.model.value.deformerById[handCopy]).parent, "the copy of the hand is in the copy of the arm")
		assertEquals(ElementOwner.Bone(DeformerId("arm_001")), both.meshSelection.value.activeOwner, "the active bone's copy is active")

		val half = editing(rig.hand to listOf(head, tail), rig.arm to listOf(tail))
		val window = Window()
		window.registryOver(half).invoke("edit.copy")
		assertEquals(setOf(rig.deformer(rig.hand)), assertIs<ClipboardContent.Objects>(window.clipboard.content).objects.targets, "half a bone is not copied")
	}

	@Test
	fun withNoBoneSelectedWholeCopySaysWhyAndKeepsWhatWasCopied() {
		val session = editing(rig.hand to listOf(head, tail))
		val window = Window()
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")
		val held = assertNotNull(window.clipboard.content)

		for (points in listOf(listOf(tail), listOf(head), emptyList())) {
			session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Bone(rig.hand) to points.toSet<MeshElement>()), activeElement = null))
			session.emitNotice("notice.clipboard.superseded")

			assertTrue(commands.invoke("edit.copy"), "with $points selected")
			assertEquals("notice.edit.boneCopyNeedsWhole", session.lastNotice().first)
			assertSame(held, window.clipboard.content)
		}
	}

	/** Bones are objects, so a copy goes from one mode to the other, and into the bones being edited only when it is bones alone. */
	@Test
	fun bonesPasteInBothModesAndNothingElseDoesWhileBonesAreEdited() {
		val session = rig.sessionSelecting(rig.deformer(rig.hand))
		val commands = Window().registryOver(session)
		commands.invoke("edit.copy")
		session.setMode(EditorMode.Edit)
		assertEquals(listOf("edit.copy", "edit.paste"), commands.applying(), "copied in Object mode")
		commands.invoke("edit.paste")
		assertEquals(listOf(rig.hand, handCopy), session.meshSelection.value.boneIds)

		commands.invoke("edit.copy")
		session.setMode(EditorMode.Object)
		assertTrue("edit.paste" in commands.applying(), "copied in Edit mode")
		commands.invoke("edit.paste")
		assertEquals(listOf(rig.deformer(DeformerId("hand_002"))), session.selection.value.targets.toList(), "in Object mode the paste alone is selected")

		for (other in listOf(rig.drawable("left"), rig.deformer(rig.cage))) {
			session.setMode(EditorMode.Object)
			session.setSelection(Selection(setOf(rig.deformer(rig.hand), other), rig.deformer(rig.hand)))
			commands.invoke("edit.copy")
			assertTrue("edit.paste" in commands.applying(), "probe: in Object mode it is pasted")
			session.setMode(EditorMode.Edit)
			assertTrue(session.meshSelection.value.editsBones, "probe: bones are edited")
			assertEquals(listOf("edit.copy"), commands.applying(), "a copy with $other in it")
		}
	}

	@Test
	fun bonesAreNotPastedWhileMeshesOrLatticesAreEditedOrInPoseMode() {
		val window = Window()
		window.registryOver(editing(rig.hand to listOf(head, tail))).invoke("edit.copy")

		for (target in listOf(rig.drawable("left"), rig.deformer(rig.cage))) {
			val session = rig.sessionSelecting(target)
			session.setMode(EditorMode.Edit)
			assertEquals(EditorMode.Edit, session.mode.value, "probe: $target is edited")
			assertTrue("edit.paste" !in window.registryOver(session).applying(), "while $target is edited")
		}

		val posing = rig.sessionSelecting(rig.deformer(rig.hand))
		posing.setMode(EditorMode.Pose)
		assertEquals(emptyList(), window.registryOver(posing).applying(), "in Pose mode")
	}

	/** Cut never applies, and there the pointer is on keys or objects, or a gesture has yet to place what it moves. */
	@Test
	fun noneAppliesOverAKeyformSheetOnAnOutlinerRowOrDuringAGesture() {
		val session = editing(rig.hand to listOf(head, tail))
		val window = Window()
		val commands = window.registryOver(session)
		commands.invoke("edit.copy")
		assertEquals(listOf("edit.copy", "edit.paste"), commands.applying(), "over the viewport")

		assertEquals(emptyList(), commands.applying(Selection(setOf(rig.deformer(rig.hand)), rig.deformer(rig.hand))), "on a row")

		window.hovered = HoveredSurface("sheet", SpaceKind.KeyformSheet)
		assertEquals(emptyList(), commands.applying(), "over a keyform sheet")
		window.hovered = HoveredSurface("outliner", SpaceKind.Outliner)
		assertEquals(listOf("edit.copy", "edit.paste"), commands.applying(), "over the Outliner")

		session.beginMeshOperator(MeshOperatorKind.Grab, "viewport")
		assertNotNull(session.activeOperator, "probe: the grab runs")
		assertEquals(emptyList(), commands.applying(), "during a grab")
	}

	/** The strip works the paste out again, and the bones stay the ones being edited. */
	@Test
	fun intoAnotherPuppetTheyJoinTheBonesEditedThereAndTheStripKeepsThem() {
		val window = Window()
		window.registryOver(editing(rig.spin to listOf(head, tail))).invoke("edit.copy")
		val there = editing(rig.arm to listOf(tail))
		val before = there.model.value
		val spinCopy = DeformerId("spin_001")

		window.registryOver(there).invoke("edit.paste")

		assertNull(assertNotNull(there.model.value.deformerById[spinCopy]).parent, "the warp it was in was not copied")
		assertEquals(listOf(rig.arm, spinCopy) to listOf(spinCopy), there.meshSelection.value.let { edited -> edited.boneIds to edited.wholeBoneIds })
		val edited = there.meshSelection.value
		assertEquals(AdjustableOperationKind.PasteObjects, assertNotNull(there.adjustableOperation.value).kind)

		there.adjustLastOperation(objectPasteParameters(MatchingParameters.AddAsNew))
		val axes = assertNotNull(assertIs<Deformer.Rotation>(there.model.value.deformerById[spinCopy]).geometryGrid).axes
		assertEquals(listOf(ParameterId("P_001")), axes.map { axis -> axis.parameterId })
		assertEquals(edited, there.meshSelection.value)

		there.undo()
		assertSame(before, there.model.value)
		assertEquals(listOf(rig.arm), there.meshSelection.value.boneIds)
	}

	/** Its keys do not reach the default P has there, so it is in the puppet and not among the bones being edited. */
	@Test
	fun aBoneThatCannotBeEditedIsPastedAndNoted() {
		val window = Window()
		val model = rig.model()
		val swinging = KeyformGrid(listOf(KeyformAxis(rig.parameterId, floatArrayOf(0f, 1f))), listOf(KeyformCell(intArrayOf(0), RotationPivotForm(700f, 200f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(700f, 200f, 20f, 1f))))
		val withKeyedArm = model.copy(deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == rig.arm) deformer.copy(geometryGrid = swinging) else deformer })
		window.registryOver(editing(rig.arm to listOf(head, tail), session = EditorSession(withKeyedArm))).invoke("edit.copy")
		val session = editing(rig.arm to listOf(tail), session = EditorSession(model.copy(parameters = model.parameters.map { parameter -> parameter.copy(default = -1f) })))

		window.registryOver(session).invoke("edit.paste")

		assertTrue(DeformerId("arm_001") in session.boneIds())
		assertEquals(listOf(rig.arm), session.meshSelection.value.boneIds)
		assertEquals("notice.clipboard.pastedNotes" to listOf("1", "1"), session.lastNotice())
	}
}