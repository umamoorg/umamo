package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.clipboard.KeyPasteParameterKeys
import org.umamo.edit.clipboard.KeyPastePosition
import org.umamo.edit.keyform.geometryGridOf
import org.umamo.edit.keyform.trackKeyIndexAt
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.withParameter
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.Parameter
import org.umamo.storage.LogLevel
import org.umamo.storage.UmamoLog
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.model.LiveParamsHandle
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.pasteHost
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.transform.StructureTestRig
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LiveParamsAdapter
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetSurface
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import org.umamo.ui.workspace.spaces.keyformsheet.SheetKeys
import org.umamo.ui.workspace.spaces.keyformsheet.sheetKeyRefOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Verifies key Cut, Copy, and Paste commands, routing between keys and objects, and notices. */
class KeyClipboardCommandsTest {
	private val rig = StructureTestRig
	private val left = rig.drawable("left")
	private val right = rig.drawable("right")
	private val parameter = rig.model().parameters.single()
	private val rightShape = shapeOf(DrawableId("right"))
	private val spinShape = KeyformTrackRef.Geometry(KeyformOwner.Deformer(rig.spin))
	private val clipboardIds = listOf("edit.cut", "edit.copy", "edit.paste")
	private val overSheet = HoveredSurface("sheet", SpaceKind.KeyformSheet)
	private val overViewport = HoveredSurface("viewport", SpaceKind.Viewport2D)

	private fun shapeOf(id: DrawableId): KeyformTrackRef.Geometry = KeyformTrackRef.Geometry(KeyformOwner.Drawable(id))

	/** Test window with a registered keyform sheet surface. */
	private class Window(var hovered: HoveredSurface?) {
		val clipboard = EditorClipboard()
		val scrubCancel = ScrubCancelController()
		var selected: List<Triple<KeyformTrackRef, Parameter, Int>> = emptyList()
		var pointerHeld = false

		/** Keys passed to the sheet's reveal callback, one entry per call. */
		val revealed = ArrayList<Set<TrackKeyRef>>()
		private val sheets = KeyformSheetViews()

		init {
			sheets.register(
				"sheet",
				KeyformSheetSurface(
					selectedTracks = { selected },
					hasSelection = { selected.isNotEmpty() },
					frameAll = {},
					armBoxSelect = {},
					boxSelectArmed = { false },
					disarmBoxSelect = {},
					nudgeSelection = {},
					pointerHeld = { pointerHeld },
					reveal = { keys -> revealed.add(keys) },
				),
			)
		}

		fun registryOver(session: EditorSession, liveParams: LiveParamsHandle? = null): CommandRegistry {
			val registry = CommandRegistry()
			registry.registerAll(clipboardCommands(session, SessionAvailability(session), clipboard, scrubCancel, CommandRouting({ hovered }, { HoveredSurface("lastViewport", SpaceKind.Viewport2D) }), sheets, null, pasteObjectsLauncher(pasteHost(session), clipboard), liveParams = liveParams))

			return registry
		}
	}

	private fun CommandRegistry.applying(argument: Any? = null): List<String> = clipboardIds.filter { id -> assertNotNull(this[id]).isAvailable(argument) }

	private fun EditorSession.keysAt(track: KeyformTrackRef, vararg values: Float): List<Triple<KeyformTrackRef, Parameter, Int>> =
		values.map { value -> Triple(track, parameter, model.value.trackKeyIndexAt(track, parameter, value).also { keyIndex -> check(keyIndex >= 0) { "$track has no key at $value" } }) }

	private fun EditorSession.poseAt(value: Float) = commitPose(ParameterChange.SetValue(listOf(parameter.id)), mapOf(parameter.id to value))

	private fun EditorSession.lastNotice(): Pair<String, List<String>> = assertNotNull(notice.value).let { notice -> notice.messageKey to notice.arguments }

	private fun EditorSession.stepCount(): Int = historyView.value.steps.size

	/** Shape key positions for a drawable, or null when unkeyed. */
	private fun EditorSession.shapeKeysOf(id: String): List<Float>? =
		model.value.drawables
			.single { drawable -> drawable.id == DrawableId(id) }
			.geometryGrid
			?.axes
			?.single()
			?.keys
			?.toList()

	/** Fixture session with [targets] selected and the parameter targeted. */
	private fun opened(vararg targets: SelectionTarget, hovered: HoveredSurface? = overSheet): Triple<EditorSession, Window, CommandRegistry> {
		val session = rig.sessionSelecting(*targets)
		session.setParameterSelection(ParameterSelection.of(parameter.id))
		val window = Window(hovered)

		return Triple(session, window, window.registryOver(session))
	}

	// Target resolution.

	@Test
	fun overASheetCopyTakesTheSelectedKeysAndChangesNothing() {
		val (session, window, commands) = opened(left)
		window.selected = session.keysAt(rightShape, 0f, 1f)
		val before = session.model.value
		val stepsBefore = session.stepCount()

		assertTrue(commands.invoke("edit.copy"))

		assertEquals(listOf(0f, 1f), assertIs<ClipboardContent.Keys>(window.clipboard.content).keys.keys.single().values)
		assertEquals("notice.clipboard.copiedKeys" to listOf("2"), session.lastNotice())
		assertSame(before, session.model.value)
		assertEquals(stepsBefore, session.stepCount())
	}

	@Test
	fun overASheetCutRemovesTheSelectedKeysAsOneStep() {
		val (session, window, commands) = opened(left)
		window.selected = session.keysAt(rightShape, 0f, 1f)
		session.setKeySelection(setOf(sheetKeyRefOf(rightShape, parameter, 0), sheetKeyRefOf(rightShape, parameter, 1)))
		val before = session.model.value
		val stepsBefore = session.stepCount()

		assertTrue(commands.invoke("edit.cut"))

		assertEquals(null, session.shapeKeysOf("right"))
		assertEquals(before.drawables.size, session.model.value.drawables.size, "the selected object stays")
		assertEquals("notice.clipboard.cutKeys" to listOf("2"), session.lastNotice())
		assertEquals(stepsBefore + 1, session.stepCount())
		assertEquals(emptySet(), session.keySelection.value)

		session.undo()
		assertSame(before, session.model.value)
	}

	@Test
	fun aCutTakesTheLastKeysOfABone() {
		val (session, window, commands) = opened()
		window.selected = session.keysAt(spinShape, 0f, 1f)

		commands.invoke("edit.cut")

		assertEquals(emptyList(), session.model.value.geometryGridOf(spinShape.owner)?.axes)
		assertEquals("notice.clipboard.cutKeys" to listOf("2"), session.lastNotice())
	}

	/** Delete skips tracks with missing forms, so cutting them degrades to a copy. */
	@Test
	fun aCutThatRemovesNothingSaysCopied() {
		val rigModel = rig.model()
		val keyed = rigModel.drawables.single { drawable -> drawable.id == DrawableId("right") }
		val grid = assertNotNull(keyed.geometryGrid)
		val session = EditorSession(rigModel.copy(drawables = rigModel.drawables - keyed + keyed.copy(geometryGrid = KeyformGrid(grid.axes, grid.cells.drop(1)))))
		val window = Window(overSheet)
		val commands = window.registryOver(session)
		window.selected = session.keysAt(rightShape, 0f, 1f)
		val before = session.model.value

		commands.invoke("edit.cut")

		assertSame(before, session.model.value)
		assertEquals("notice.clipboard.copiedKeys" to listOf("2"), session.lastNotice())
		assertIs<ClipboardContent.Keys>(window.clipboard.content)
	}

	@Test
	fun anywhereElseCutAndCopyTakeTheSelectedObjects() {
		for (hovered in listOf(overViewport, null)) {
			val (session, window, commands) = opened(left, hovered = hovered)
			window.selected = session.keysAt(rightShape, 0f)

			commands.invoke("edit.copy")
			assertEquals(setOf(left), assertIs<ClipboardContent.Objects>(window.clipboard.content).objects.targets)
			assertEquals("notice.clipboard.copied" to listOf("1"), session.lastNotice())

			commands.invoke("edit.cut")
			assertEquals(listOf(0f, 1f), session.shapeKeysOf("right"))
			assertFalse(session.model.value.drawables.any { drawable -> drawable.id == DrawableId("left") })
		}
	}

	@Test
	fun overASheetWithNoKeySelectedCutAndCopyDoNotFallBackOnTheObjects() {
		val (_, window, commands) = opened(left)
		assertEquals(emptyList(), commands.applying())

		window.hovered = overViewport
		assertEquals(listOf("edit.cut", "edit.copy"), commands.applying(), "probe: an object is selected")
	}

	@Test
	fun aMarksKeysAreTakenWhateverIsSelected() {
		val (session, window, commands) = opened(left)
		window.selected = session.keysAt(rightShape, 0f)
		window.hovered = null
		val clicked = SheetKeys(session.keysAt(rightShape, 1f))

		commands.invoke("edit.copy", clicked)
		assertEquals(listOf(1f), assertIs<ClipboardContent.Keys>(window.clipboard.content).keys.keys.single().values)

		window.hovered = overSheet
		assertFalse("edit.copy" in commands.applying(SheetKeys(emptyList())), "a mark with no key of its own")
	}

	/** Outliner row commands target the object even when keys are selected. */
	@Test
	fun anObjectsRowIsTakenEvenWithKeysSelected() {
		val (session, window, commands) = opened()
		window.selected = session.keysAt(rightShape, 0f)

		commands.invoke("edit.copy", Selection(setOf(left), left))

		assertEquals(setOf(left), assertIs<ClipboardContent.Objects>(window.clipboard.content).objects.targets)
	}

	// Paste.

	@Test
	fun pasteGoesByWhatWasCopiedWhereverThePointerIs() {
		val (session, window, commands) = opened(left)
		window.selected = session.keysAt(rightShape, 1f)
		commands.invoke("edit.copy")
		session.poseAt(-1f)
		window.hovered = overViewport

		assertTrue(commands.invoke("edit.paste"))
		assertEquals(listOf(-1f, 0f, 1f), session.shapeKeysOf("right"))
		assertEquals(setOf(TrackKeyRef(parameter.id, "drawable:right/geometry", 0)), session.keySelection.value, "as the sheet names it")
		assertEquals("notice.clipboard.pastedKeys" to listOf("1"), session.lastNotice())
		assertEquals(listOf(session.keySelection.value), window.revealed, "the sheet shows it, though it was pasted elsewhere")

		commands.invoke("edit.copy")
		window.hovered = overSheet
		val drawablesBefore = session.model.value.drawables.size
		assertTrue(commands.invoke("edit.paste"))
		assertEquals(drawablesBefore + 1, session.model.value.drawables.size, "copied objects are pasted over a sheet too")
	}

	/** Row-targeted key paste applies to each selected drawable, warp, bone, or part. */
	@Test
	fun keysPastedOnObjectsRowsGoToEachOfThem() {
		val (session, window, commands) = opened(right)
		window.selected = session.keysAt(rightShape, 1f)
		commands.invoke("edit.copy")
		session.poseAt(1f)

		assertTrue(listOf(left, rig.deformer(rig.spin)).all { target -> clipboardIds.last() in commands.applying(Selection(setOf(target), target)) })
		commands.invoke("edit.paste", Selection(setOf(left), left))

		assertNotNull(session.shapeKeysOf("left"))
		assertEquals(listOf(0f, 1f), session.shapeKeysOf("right"))

		session.poseAt(-1f)
		commands.invoke("edit.paste", Selection(setOf(left, right), left))

		assertTrue(-1f in assertNotNull(session.shapeKeysOf("left")))
		assertEquals(listOf(-1f, 0f, 1f), session.shapeKeysOf("right"))
	}

	@Test
	fun theNoticeCountsWhatWouldLandOutsideTheRange() {
		val (session, window, commands) = opened()
		window.selected = session.keysAt(rightShape, 0f, 1f)
		commands.invoke("edit.copy")
		session.poseAt(0.5f)

		commands.invoke("edit.paste")

		assertEquals(listOf(0f, 0.5f, 1f), session.shapeKeysOf("right"))
		assertEquals("notice.clipboard.pastedKeysInRange" to listOf("1", "1"), session.lastNotice())
	}

	/** The operation strip routes to the last work surface because the keyform sheet does not host one. */
	@Test
	fun aRowChangedOnTheStripPastesAgainAndSaysWhatItDid() {
		val (session, window, commands) = opened()
		window.selected = session.keysAt(rightShape, 0f, 1f)
		commands.invoke("edit.copy")
		session.poseAt(0.5f)
		commands.invoke("edit.paste")
		val record = assertNotNull(session.adjustableOperation.value)
		assertEquals("lastViewport", record.areaId)
		val stepsBefore = session.stepCount()

		val position = record.parameters.filterIsInstance<OperatorParameter.ChoiceParameter>().single { row -> row.key == KeyPasteParameterKeys.POSITION }
		session.adjustLastOperation(record.parameters.withParameter(position.key, position.copy(value = KeyPastePosition.OriginalValues.choiceKey)))

		assertEquals(listOf(0f, 1f), session.shapeKeysOf("right"))
		assertEquals("notice.clipboard.pastedKeys" to listOf("2"), session.lastNotice())
		assertEquals(stepsBefore, session.stepCount())
		assertEquals(
			listOf(setOf(sheetKeyRefOf(rightShape, parameter, 1)), setOf(sheetKeyRefOf(rightShape, parameter, 0), sheetKeyRefOf(rightShape, parameter, 1))),
			window.revealed,
			"the sheet follows the keys",
		)
	}

	@Test
	fun theNoticePointsAtTheLogForAnyOtherReasonAndTheLogSaysWhich() {
		val (session, window, commands) = opened()
		window.selected = session.keysAt(rightShape, 0f, 1f)
		commands.invoke("edit.copy")
		session.poseAt(0f)
		session.setSelection(Selection(setOf(left, rig.deformer(rig.cage), SelectionTarget.Drawable(DrawableId("spun"))), left))

		commands.invoke("edit.paste")

		assertEquals("notice.clipboard.pastedKeysThatFit" to listOf("2", "4"), session.lastNotice())
		assertEquals(
			listOf(
				"paste: left out 2 key(s) for shape of deformer 'cage' on parameter 'P': the object's points do not match those the keys were copied from",
				"paste: left out 2 key(s) for shape of drawable 'spun' on parameter 'P': the object is not under the parent the keys were copied under",
			),
			UmamoLog.entries.value
				.filter { entry -> entry.level == LogLevel.Warn && entry.message.startsWith("paste: left out") }
				.takeLast(2)
				.map { entry -> entry.message },
		)
	}

	@Test
	fun keysOfAnObjectDeletedSinceAreLeftOut() {
		val (session, window, commands) = opened()
		window.selected = session.keysAt(rightShape, 0f, 1f)
		commands.invoke("edit.copy")
		val held = assertIs<ClipboardContent.Keys>(window.clipboard.content)
		val without = EditorSession(rig.model().withDrawableDeleted(DrawableId("right")))
		window.clipboard.content = held.copy(document = without.documentKey)
		val before = without.model.value

		window.registryOver(without).invoke("edit.paste")

		assertSame(before, without.model.value)
		assertEquals("notice.clipboard.pastedKeysThatFit" to listOf("0", "2"), without.lastNotice())
	}

	// Availability.

	@Test
	fun keysAreCopiedInObjectAndPoseModeAndObjectsInObjectModeAlone() {
		for ((mode, overKeys, overObjects) in listOf(
			Triple(EditorMode.Object, clipboardIds, clipboardIds),
			Triple(EditorMode.Pose, clipboardIds, emptyList()),
			Triple(EditorMode.Edit, emptyList(), emptyList()),
		)) {
			val (session, window, commands) = opened(left)
			window.selected = session.keysAt(rightShape, 0f)
			commands.invoke("edit.copy")
			val keys = window.clipboard.content
			window.hovered = overViewport
			commands.invoke("edit.copy")
			val objects = window.clipboard.content
			session.setMode(mode)
			assertEquals(mode, session.mode.value, "probe: the rig can be in $mode")

			assertEquals(overObjects, commands.applying(), "objects in $mode")
			window.hovered = overSheet
			window.clipboard.content = assertIs<ClipboardContent.Keys>(keys)
			assertEquals(overKeys, commands.applying(), "keys in $mode")
			window.clipboard.content = assertIs<ClipboardContent.Objects>(objects)
			assertEquals("edit.paste" in overObjects, "edit.paste" in commands.applying(), "objects over the sheet in $mode")
		}
	}

	@Test
	fun noneAppliesDuringAGesture() {
		val (session, window, commands) = opened(left)
		window.selected = session.keysAt(rightShape, 0f)
		commands.invoke("edit.copy")
		assertEquals(clipboardIds, commands.applying())

		session.beginObjectOperator(MeshOperatorKind.Grab, "viewport")
		assertNotNull(session.activeOperator, "probe: the grab runs")
		assertEquals(emptyList(), commands.applying(), "during a grab")
		session.clearActiveOperator()

		window.scrubCancel.cancel = {}
		assertEquals(emptyList(), commands.applying(), "during a number field's scrub")
		window.scrubCancel.cancel = null

		window.pointerHeld = true
		assertEquals(emptyList(), commands.applying(), "while a key is being dragged")
		window.hovered = overViewport
		assertEquals(emptyList(), commands.applying(), "wherever the drag has taken the pointer")
		window.pointerHeld = false
		assertEquals(clipboardIds, commands.applying())
	}

	/** Until a slider is let go its value is only shown, and keys pasted then would land where the drag began. */
	@Test
	fun nothingAppliesWhileAParametersValueIsDragged() {
		val (session, window, _) = opened(left)
		val liveParams = LiveParamsAdapter(LiveParams(session.pose.value), session)
		val commands = window.registryOver(session, liveParams)
		window.selected = session.keysAt(rightShape, 0f)
		commands.invoke("edit.copy")
		assertEquals(clipboardIds, commands.applying())

		liveParams.preview(parameter.id, 0.5f)
		assertEquals(emptyList(), commands.applying(), "part way through the drag")
		liveParams.preview(parameter.id, parameter.default)
		assertEquals(clipboardIds, commands.applying(), "the pose shown is the one the session holds")
		liveParams.preview(parameter.id, 0.5f)
		liveParams.commit(setOf(parameter.id))
		assertEquals(clipboardIds, commands.applying(), "the slider was let go")

		commands.invoke("edit.paste")
		assertTrue(session.model.value.trackKeyIndexAt(rightShape, parameter, 0.5f) >= 0, "the key landed where the slider was let go")
	}

	@Test
	fun inAnotherDocumentKeysNeedASelectedObjectOrARow() {
		val (session, window, commands) = opened()
		window.selected = session.keysAt(rightShape, 0f)
		commands.invoke("edit.copy")
		val elsewhere = EditorSession(rig.model())
		val commandsThere = window.registryOver(elsewhere)

		assertFalse("edit.paste" in commandsThere.applying(), "the same puppet opened again is another document")
		assertFalse("edit.paste" in commandsThere.applying(Selection()))
		assertTrue("edit.paste" in commandsThere.applying(Selection(setOf(left), left)), "on a row, with nothing selected")
		assertTrue("edit.paste" in commands.applying(), "where they were copied they go back to their object")

		elsewhere.setSelection(Selection(setOf(left), left))
		assertTrue("edit.paste" in commandsThere.applying())
	}

	@Test
	fun inAnotherDocumentKeysGoToTheSelectedObject() {
		val (session, window, commands) = opened(left)
		window.selected = session.keysAt(rightShape, 1f)
		commands.invoke("edit.copy")
		val elsewhere = rig.sessionSelecting(left)
		elsewhere.poseAt(1f)
		val before = elsewhere.model.value

		assertTrue(window.registryOver(elsewhere).invoke("edit.paste"))

		assertEquals(listOf(-1f, 0f, 1f), elsewhere.shapeKeysOf("left"), "though it was the selected one at the copy too")
		assertSame(before.drawables.single { drawable -> drawable.id == DrawableId("right") }, elsewhere.model.value.drawables.single { drawable -> drawable.id == DrawableId("right") }, "the one with the copied one's id")
		assertEquals("notice.clipboard.pastedKeys" to listOf("1"), elsewhere.lastNotice())
		assertEquals("lastViewport", elsewhere.adjustableOperation.value?.areaId)
		assertEquals(listOf(elsewhere.keySelection.value), window.revealed)
	}

	/** A multi-object paste logs missing destination ids grouped by object. */
	@Test
	fun theLogListsTheObjectsWithNoneOfTheirIdSelected() {
		val (session, window, commands) = opened()
		val caged = shapeOf(DrawableId("caged"))
		window.selected = session.keysAt(rightShape, 0f, 1f) + session.keysAt(caged, 1f) + session.keysAt(spinShape, 0f, 1f)
		commands.invoke("edit.copy")
		val elsewhere = rig.sessionSelecting(right)

		window.registryOver(elsewhere).invoke("edit.paste")

		assertEquals("notice.clipboard.pastedKeysThatFit" to listOf("2", "3"), elsewhere.lastNotice())
		assertEquals("paste: 2 object(s) whose keys were left out, because no selected object has the same id: drawable 'caged', deformer 'spin'", UmamoLog.entries.value.last { entry -> entry.level == LogLevel.Warn }.message)
	}
}