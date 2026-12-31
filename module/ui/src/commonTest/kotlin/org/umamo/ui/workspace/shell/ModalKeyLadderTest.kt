package org.umamo.ui.workspace.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.BrushKind
import org.umamo.edit.DepthSurface
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.PieMenuKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.selectsObjects
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.beginUvOperator
import org.umamo.interop.ExportFormat
import org.umamo.interop.ExportReport
import org.umamo.interop.moc3.Moc3ExportOptions
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.KeyChord
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.keyName
import org.umamo.ui.action.keymapPresetSpecs
import org.umamo.ui.document.DocumentOpenError
import org.umamo.ui.document.DocumentOpenFailure
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.kit.menu.MenuBarController
import org.umamo.ui.kit.menu.PieMenuNumbering
import org.umamo.ui.kit.textentry.InlineEditController
import org.umamo.ui.kit.textentry.KeyCaptureController
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.pasteHost
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.model.repack.AtlasRepackReport
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_mesh_grab
import org.umamo.ui.settings.QuickSetupState
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_BODY
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.AlertRequest
import org.umamo.ui.workspace.ConfirmRequest
import org.umamo.ui.workspace.DialogAlternative
import org.umamo.ui.workspace.RelationPickController
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.area.AreaCorner
import org.umamo.ui.workspace.area.AreaDragController
import org.umamo.ui.workspace.area.SplitterDragCancelController
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.SessionAvailability
import org.umamo.ui.workspace.commands.clipboardCommands
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.shellCommandTables
import org.umamo.ui.workspace.export.ExportOptionsRequest
import org.umamo.ui.workspace.rowdrag.RowDragCancelController
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetSurface
import org.umamo.ui.workspace.spaces.keyformsheet.KeyformSheetViews
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies the shell's modal key-handling precedence across individual arms and overlapping modals.
 */
class ModalKeyLadderTest {
	private val areaId = "viewport-1"

	private fun meshDrawable(id: String): Drawable =
		Drawable(
			id = DrawableId(id),
			name = id,
			parentDeformerId = null,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh =
				DrawableMesh.withLocalEqualToCanvas(
					floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
					floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
					intArrayOf(0, 1, 2),
				),
			geometryGrid = null,
		)

	/**
	 * Creates a session in [mode] with one drawable selected (and all mesh elements selected in Edit mode).
	 *
	 * @param EditorMode mode The target editor mode.
	 * @return EditorSession The fixture session.
	 */
	private fun session(mode: EditorMode = EditorMode.Object): EditorSession {
		val session =
			EditorSession(
				PuppetModel(
					parameters = emptyList(),
					parts = emptyList(),
					deformers = emptyList(),
					drawables = listOf(meshDrawable("a")),
					rootChildren = emptyList(),
					rootPartId = null,
				),
			)
		val drawable = SelectionTarget.Drawable(DrawableId("a"))
		session.setSelection(Selection(setOf(drawable), drawable))
		session.setMode(mode)

		if (mode == EditorMode.Edit) {
			session.selectAllMeshElements()
		}

		return session
	}

	/**
	 * One latched session per operator family (mesh, object, UV).
	 *
	 * @return List<Pair<String, EditorSession>> Family names paired with their latched sessions.
	 */
	private fun latchedOperatorFamilies(): List<Pair<String, EditorSession>> =
		listOf(
			"mesh" to session(EditorMode.Edit).apply { beginMeshOperator(MeshOperatorKind.Grab, areaId) },
			"object" to session(EditorMode.Object).apply { beginObjectOperator(MeshOperatorKind.Grab, areaId) },
			"uv" to session(EditorMode.Edit).apply { beginUvOperator(MeshOperatorKind.Grab, areaId) },
		).onEach { (family, session) ->
			assertNotNull(session.activeOperator, "the $family fixture must actually latch")
		}

	/** Mutable [SelectionHandle] for observing selection clears. */
	private class RecordingSelection(initial: Selection) : SelectionHandle {
		override var selection: Selection = initial
			private set

		override fun set(selection: Selection) {
			this.selection = selection
		}
	}

	private fun nonEmptySelection(): RecordingSelection {
		val drawable = SelectionTarget.Drawable(DrawableId("a"))

		return RecordingSelection(Selection(setOf(drawable), drawable))
	}

	/** Recording stub for [MenuBarController.closeOpenMenu]. */
	private class RecordingMenuBar {
		var closed = false
		val controller = MenuBarController().apply { closeOpenMenu = { closed = true } }
	}

	private class RecordingInlineEdit {
		var cancelled = false
		val controller = InlineEditController().apply { cancel = { cancelled = true } }
	}

	private class RecordingRowDrag {
		var cancelled = false
		val controller = RowDragCancelController().apply { cancel = { cancelled = true } }
	}

	/** Sheet surface stub that records marquee disarm calls. */
	private class RecordingSheet(armedInitially: Boolean) {
		var armed = armedInitially

		val surface: KeyformSheetSurface =
			KeyformSheetSurface(
				selectedTracks = { emptyList() },
				hasSelection = { false },
				frameAll = {},
				armBoxSelect = { armed = true },
				boxSelectArmed = { armed },
				disarmBoxSelect = { armed = false },
				nudgeSelection = {},
				pointerHeld = { false },
				reveal = {},
			)
	}

	private fun sheetViews(armed: Boolean): Pair<KeyformSheetViews, RecordingSheet> {
		val sheet = RecordingSheet(armed)
		val views = KeyformSheetViews()
		views.register("sheet-1", sheet.surface)

		return views to sheet
	}

	/** Controller with an active corner drag. */
	private fun draggingController(): AreaDragController =
		AreaDragController().apply { beginDrag("a", AreaCorner.TopLeft, Offset.Zero) }

	/** Minimal MOC3 export-options request. */
	private fun exportOptionsRequest(): ExportOptionsRequest =
		ExportOptionsRequest.Moc3(
			initial = Moc3ExportOptions(),
			physicsAvailable = false,
			userDataAvailable = false,
			canvasWidth = 100f,
			canvasHeight = 100f,
			onConfirm = {},
		)

	/** Registry containing one recording command with id [commandId]. */
	private class RecordingRegistry(commandId: String) {
		var invoked = false
		val registry =
			CommandRegistry().apply {
				register(Command(commandId, title = Res.string.cmd_mesh_grab) { invoked = true })
			}
	}

	private fun press(
		key: Key,
		state: ShellModalState,
		isDown: Boolean = true,
		primaryModifier: Boolean = false,
		shift: Boolean = false,
		alt: Boolean = false,
	): Boolean = handleModalKeyLadder(ShellKeyStroke(key, isDown, primaryModifier, shift, alt), state)

	private fun escape(state: ShellModalState): Boolean = press(Key.Escape, state)

	private fun enter(state: ShellModalState): Boolean = press(Key.Enter, state)

	// Arms 1-3: modal alerts swallow all keys except the copy chord (confirm swallows copy too).

	@Test
	fun aConfirmDialogTakesEnterOrEscapeAndSwallowsEverythingElse() {
		var confirmCount = 0
		val overlays = ShellOverlayState().apply { pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { confirmCount++ } }
		val state = ShellModalState(overlays = overlays)

		assertTrue(press(Key.Spacebar, state), "every key is swallowed so no shortcut fires behind the dialog")
		assertNotNull(overlays.pendingConfirm, "but only Enter or Escape dismisses it")

		assertTrue(escape(state))
		assertNull(overlays.pendingConfirm)
		assertEquals(0, confirmCount, "Escape cancels without running the confirm")

		for (confirmKey in listOf(Key.Enter, Key.NumPadEnter)) {
			val before = confirmCount
			overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { confirmCount++ }

			assertTrue(press(confirmKey, state))
			assertNull(overlays.pendingConfirm, "$confirmKey dismisses the dialog")
			assertEquals(before + 1, confirmCount, "$confirmKey runs the confirm exactly once")
			// Release so the next press is not treated as an auto-repeat of this Enter.
			press(confirmKey, state, isDown = false)
		}
	}

	@Test
	fun aConfirmThatRaisesAnotherConfirmLeavesTheSecondPending() {
		val overlays = ShellOverlayState()
		val followUp = ConfirmRequest(Res.string.cmd_mesh_grab) {}
		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { overlays.pendingConfirm = followUp }
		val state = ShellModalState(overlays = overlays)

		assertTrue(enter(state))

		assertEquals(followUp, overlays.pendingConfirm, "the confirm leaves its queue before the action runs, so the follow-up survives")
	}

	/**
	 * A confirm raised while Enter is still held waits until Enter is released before a fresh press confirms it.
	 */
	@Test
	fun aConfirmRaisedUnderAHeldEnterWaitsForItsRelease() {
		var confirmCount = 0
		val overlays = ShellOverlayState()
		val state = ShellModalState(overlays = overlays)
		// Simulate key-down reaching the ladder before the command raises the confirm.
		press(Key.Enter, state)
		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { confirmCount++ }

		assertTrue(press(Key.Enter, state), "the auto-repeat of the same Enter is swallowed")
		assertNotNull(overlays.pendingConfirm, "and confirms nothing")
		assertTrue(press(Key.Enter, state, isDown = false), "the release is swallowed too")
		assertNotNull(overlays.pendingConfirm, "and confirms nothing either")
		assertEquals(0, confirmCount)

		assertTrue(enter(state))
		assertNull(overlays.pendingConfirm, "a fresh press confirms")
		assertEquals(1, confirmCount, "exactly once")
	}

	@Test
	fun aHeldNumPadEnterIsHeldEnterToo() {
		var confirmCount = 0
		val overlays = ShellOverlayState()
		val state = ShellModalState(overlays = overlays)
		press(Key.NumPadEnter, state)
		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { confirmCount++ }

		assertTrue(press(Key.NumPadEnter, state))
		assertNotNull(overlays.pendingConfirm, "the repeated NumPadEnter confirms nothing")
		press(Key.NumPadEnter, state, isDown = false)

		assertTrue(press(Key.NumPadEnter, state))
		assertNull(overlays.pendingConfirm, "and a fresh press confirms")
		assertEquals(1, confirmCount)
	}

	@Test
	fun escapeCancelsAConfirmThatEnterCannotYetConfirm() {
		var confirmCount = 0
		val overlays = ShellOverlayState()
		val state = ShellModalState(overlays = overlays)
		press(Key.Enter, state)
		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { confirmCount++ }

		assertTrue(escape(state))

		assertNull(overlays.pendingConfirm, "the arming gates Enter alone; Escape cancels as always")
		assertEquals(0, confirmCount)
	}

	/** Enter auto-repeat must not dismiss the next queued alert. */
	@Test
	fun enterAutoRepeatNeverDismissesAQueuedAlert() {
		val overlays = ShellOverlayState()
		val second = AlertRequest(Res.string.cmd_mesh_grab, listOf("second"))
		overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab, listOf("first"))
		overlays.pendingAlert = second
		val state = ShellModalState(overlays = overlays)

		assertTrue(enter(state))
		assertSame(second, overlays.pendingAlert, "the press acknowledges the first")
		assertTrue(enter(state), "its auto-repeat is swallowed")
		assertSame(second, overlays.pendingAlert, "and leaves the second up")

		assertTrue(press(Key.Enter, state, isDown = false))
		assertSame(second, overlays.pendingAlert, "the release acknowledges nothing")
		assertTrue(enter(state))
		assertNull(overlays.pendingAlert, "a fresh press does")
	}

	/** Enter auto-repeat must not confirm the next queued confirmation. */
	@Test
	fun enterAutoRepeatNeverConfirmsAQueuedConfirm() {
		val runs = ArrayList<String>()
		val overlays = ShellOverlayState()
		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { runs.add("first") }
		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { runs.add("second") }
		val state = ShellModalState(overlays = overlays)

		assertTrue(enter(state))
		assertEquals(listOf("first"), runs, "the press confirms the first")
		assertTrue(enter(state), "its auto-repeat is swallowed")
		assertEquals(listOf("first"), runs, "and confirms nothing")
		assertNotNull(overlays.pendingConfirm, "the second stays up")

		press(Key.Enter, state, isDown = false)
		assertTrue(enter(state))
		assertEquals(listOf("first", "second"), runs, "a fresh press confirms the second")
		assertNull(overlays.pendingConfirm)
	}

	/** Enter auto-repeat after confirming a dialog leaves an underlying alert open. */
	@Test
	fun aConfirmOverAnAlertTakesEnterAndItsRepeatLeavesTheAlertUp() {
		var confirmCount = 0
		val alert = AlertRequest(Res.string.cmd_mesh_grab)
		val overlays =
			ShellOverlayState().apply {
				pendingAlert = alert
				pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { confirmCount++ }
			}
		val state = ShellModalState(overlays = overlays)

		assertTrue(enter(state))
		assertEquals(1, confirmCount, "Enter confirms the confirm")
		assertNull(overlays.pendingConfirm)
		assertTrue(enter(state))
		assertSame(alert, overlays.pendingAlert, "the repeat leaves the alert up")

		press(Key.Enter, state, isDown = false)
		assertTrue(enter(state))
		assertNull(overlays.pendingAlert, "a fresh press acknowledges it")
	}

	/** All alert kinds ignore Enter auto-repeat on queued items. */
	@Test
	fun enterAutoRepeatNeverDismissesTheNextOfAnyAlertKind() {
		val kinds =
			listOf<Triple<String, (ShellOverlayState) -> Unit, (ShellOverlayState) -> Boolean>>(
				Triple("open failure", { overlays -> overlays.openFailure = DocumentOpenFailure(DocumentOpenError.ReadFailed, "model.cmo3") }, { overlays -> overlays.openFailure != null }),
				Triple("app alert", { overlays -> overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab) }, { overlays -> overlays.pendingAlert != null }),
				Triple("export report", { overlays -> overlays.exportReport = ExportReport(ExportFormat.Cmo3, emptyList()) }, { overlays -> overlays.exportReport != null }),
				Triple("repack report", { overlays -> overlays.repackReport = AtlasRepackReport(emptyList()) }, { overlays -> overlays.repackReport != null }),
			)

		for ((label, raise, isUp) in kinds) {
			val overlays = ShellOverlayState()
			raise(overlays)
			raise(overlays)
			val state = ShellModalState(overlays = overlays)

			assertTrue(enter(state))
			assertTrue(enter(state))
			assertTrue(isUp(overlays), "$label: the repeat leaves the second up")

			press(Key.Enter, state, isDown = false)
			assertTrue(enter(state))
			assertFalse(isUp(overlays), "$label: a fresh press acknowledges it")
		}
	}

	/** An alert raised while Enter is held waits for release before Enter acknowledges it. */
	@Test
	fun anAlertRaisedUnderAHeldEnterWaitsForItsRelease() {
		val overlays = ShellOverlayState()
		val state = ShellModalState(overlays = overlays)
		press(Key.Enter, state)
		overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab)

		assertTrue(enter(state))
		assertNotNull(overlays.pendingAlert, "the auto-repeat acknowledges nothing")

		press(Key.Enter, state, isDown = false)
		assertTrue(enter(state))
		assertNull(overlays.pendingAlert)
	}

	/** Escape still dismisses a queued alert while Enter is held. */
	@Test
	fun escapeStillDismissesAQueuedAlertUnderAHeldEnter() {
		val overlays = ShellOverlayState()
		overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab, listOf("first"))
		overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab, listOf("second"))
		val state = ShellModalState(overlays = overlays)

		assertTrue(enter(state))
		assertTrue(escape(state))

		assertNull(overlays.pendingAlert)
	}

	@Test
	fun anAppAlertTakesEscapeOrEnterAndSwallowsEverythingElse() {
		val overlays = ShellOverlayState().apply { pendingAlert = AlertRequest(Res.string.cmd_mesh_grab) }
		val state = ShellModalState(overlays = overlays)

		assertTrue(press(Key.Spacebar, state))
		assertNotNull(overlays.pendingAlert, "every other key is swallowed")
		assertTrue(enter(state))
		assertNull(overlays.pendingAlert, "Enter acknowledges it")

		overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab)
		assertTrue(escape(state))
		assertNull(overlays.pendingAlert, "and so does Escape")
	}

	@Test
	fun theCopyChordPassesThroughEveryAlertToItsText() {
		val alerts =
			listOf<Pair<String, (ShellOverlayState) -> Unit>>(
				"open failure" to { overlays -> overlays.openFailure = DocumentOpenFailure(DocumentOpenError.ReadFailed, "model.cmo3") },
				"app alert" to { overlays -> overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab) },
				"export report" to { overlays -> overlays.exportReport = ExportReport(ExportFormat.Cmo3, emptyList()) },
			)

		for ((label, raise) in alerts) {
			val overlays = ShellOverlayState().apply(raise)
			val state = ShellModalState(overlays = overlays)

			// Pass through so the alert's selectable text handles Copy.
			assertFalse(press(Key.C, state, primaryModifier = true), "$label: Ctrl/Cmd+C reaches the text")
			assertFalse(press(Key.Copy, state), "$label: a Copy key reaches the text")
			assertTrue(overlays.modalAlertOpen, "$label: copying leaves the alert up")
			// Other keys remain swallowed.
			assertTrue(press(Key.C, state), "$label: a plain C is swallowed")
			assertTrue(press(Key.V, state, primaryModifier = true), "$label: Ctrl/Cmd+V is swallowed")
		}
	}

	@Test
	fun aConfirmDialogStillSwallowsTheCopyChord() {
		val overlays = ShellOverlayState().apply { pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) {} }

		assertTrue(press(Key.C, ShellModalState(overlays = overlays), primaryModifier = true))
	}

	@Test
	fun enterAndEscapeNeverPickAnAlertsAlternative() {
		var alternativeCount = 0
		val overlays = ShellOverlayState()
		val state = ShellModalState(overlays = overlays)

		// Enter and Escape always mean OK, never the secondary alternative action.
		for (acknowledge in listOf<(ShellModalState) -> Boolean>({ modalState -> enter(modalState) }, { modalState -> escape(modalState) })) {
			overlays.pendingAlert = AlertRequest(Res.string.cmd_mesh_grab, alternative = DialogAlternative(Res.string.cmd_mesh_grab) { alternativeCount++ })
			assertTrue(acknowledge(state))
			assertNull(overlays.pendingAlert)
			press(Key.Enter, state, isDown = false)
		}

		assertEquals(0, alternativeCount)
	}

	@Test
	fun theOpenFailureAlertTakesEscapeOrEnter() {
		val overlays =
			ShellOverlayState().apply { openFailure = DocumentOpenFailure(DocumentOpenError.ReadFailed, "model.cmo3") }
		val state = ShellModalState(overlays = overlays)

		assertTrue(press(Key.Spacebar, state))
		assertNotNull(overlays.openFailure)

		assertTrue(enter(state), "Enter acknowledges it like its OK button")
		assertNull(overlays.openFailure)
	}

	@Test
	fun theExportReportAlertTakesEscapeOrEnter() {
		val overlays = ShellOverlayState().apply { exportReport = ExportReport(ExportFormat.Cmo3, emptyList()) }
		val state = ShellModalState(overlays = overlays)

		assertTrue(escape(state))
		assertNull(overlays.exportReport)
	}

	// Arms 4-6: chrome that claims Escape and yields other keys to its content.

	@Test
	fun anOpenMenuTakesEscape() {
		val menu = RecordingMenuBar()
		val state = ShellModalState(menuBarController = menu.controller)

		assertTrue(escape(state))
		assertTrue(menu.closed)
	}

	@Test
	fun anOpenMenuSwallowsOtherKeysInsteadOfFiringShortcutsBehindIt() {
		// Menu dropdowns are non-focusable, so the root ladder sees all keys and must block shortcuts
		// behind an open menu.
		val menu = RecordingMenuBar()
		val registry = RecordingRegistry("mesh.grab")
		val keymap = Keymap(mapOf(KeyChord("KeyG") to "mesh.grab"))
		val state =
			ShellModalState(
				menuBarController = menu.controller,
				commandRegistry = registry.registry,
				keymap = keymap,
			)

		assertFalse(press(Key.G, state), "the key is inert; the menu has no keyboard content to yield to")

		assertFalse(registry.invoked, "no shortcut may fire while a menu is open")
		assertFalse(menu.closed, "and an unrelated key does not dismiss the menu either")
	}

	/**
	 * An active key capture claims all keys over open overlays, while still yielding to confirms.
	 */
	@Test
	fun aLiveKeyCaptureOwnsEveryKeyOverAnOpenOverlay() {
		val overlays = ShellOverlayState().apply { settingsVisible = true }
		val keyCapture = KeyCaptureController()
		val state = ShellModalState(overlays = overlays, keyCapture = keyCapture)

		keyCapture.begin()
		assertFalse(escape(state), "Escape is left to the capturing control, which cancels its capture")
		assertTrue(overlays.settingsVisible, "and Preferences stays open")
		assertFalse(press(Key.Spacebar, state), "as is every other key - any of them may be the one being bound")

		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) {}
		assertTrue(escape(state), "a confirm raised over the capture takes its own Escape")
		assertNull(overlays.pendingConfirm)
		assertTrue(overlays.settingsVisible)

		keyCapture.end()
		assertTrue(escape(state), "with the capture over, Escape is the overlay's again")
		assertFalse(overlays.settingsVisible)
	}

	/** An active scrub outranks open overlays for Escape, while yielding to key capture. */
	@Test
	fun anInFlightScrubOutranksAnOpenOverlayAndYieldsToAKeyCapture() {
		val overlays = ShellOverlayState().apply { settingsVisible = true }
		val scrub = RecordingScrub()
		val keyCapture = KeyCaptureController()
		val state = ShellModalState(overlays = overlays, keyCapture = keyCapture, scrubCancel = scrub.controller)

		assertTrue(escape(state))
		assertTrue(scrub.cancelled, "the scrub took it")
		assertTrue(overlays.settingsVisible, "and Preferences stays open")

		scrub.cancelled = false
		keyCapture.begin()
		assertFalse(escape(state), "a capture leaves Escape to the capturing control")
		assertFalse(scrub.cancelled)
		keyCapture.end()

		scrub.controller.cancel = null
		assertTrue(escape(state), "with the scrub over, Escape is the overlay's again")
		assertFalse(overlays.settingsVisible)
	}

	/** Nested key captures stay active until the last matching `end()`. */
	@Test
	fun overlappingKeyCapturesStayLiveUntilTheLastEnds() {
		val keyCapture = KeyCaptureController()

		keyCapture.begin()
		keyCapture.begin()
		keyCapture.end()
		assertTrue(keyCapture.active)
		keyCapture.end()
		assertFalse(keyCapture.active)
		keyCapture.end()
		assertFalse(keyCapture.active, "an unpaired end is harmless")
	}

	@Test
	fun theSelfFocusedOverlaysTakeEscapeAndYieldOtherKeys() {
		// Self-focused overlays claim Escape and pass other keys to their content.
		val cases =
			listOf<Triple<String, ShellOverlayState, (ShellOverlayState) -> Boolean>>(
				Triple("preferences", ShellOverlayState().apply { settingsVisible = true }, { it.settingsVisible }),
				Triple("quick setup", ShellOverlayState().apply { quickSetupVisible = true }, { it.quickSetupVisible }),
				Triple("about", ShellOverlayState().apply { aboutVisible = true }, { it.aboutVisible }),
				Triple("credits", ShellOverlayState().apply { creditsVisible = true }, { it.creditsVisible }),
				Triple("palette", ShellOverlayState().apply { paletteVisible = true }, { it.paletteVisible }),
				Triple(
					"export options",
					ShellOverlayState().apply { pendingExportOptions = exportOptionsRequest() },
					{ it.pendingExportOptions != null },
				),
			)

		for ((name, overlays, isOpen) in cases) {
			val state = ShellModalState(overlays = overlays)

			assertFalse(press(Key.A, state), "$name yields non-Escape keys to its own content")
			assertTrue(isOpen(overlays), "$name stays open")

			assertTrue(escape(state), "$name claims Escape")
			assertFalse(isOpen(overlays), "$name closed")
		}
	}

	@Test
	fun escapeClosesOnlyTheTopmostSelfFocusedOverlay() {
		// One Escape closes only the topmost self-focused overlay.
		val overlays =
			ShellOverlayState().apply {
				settingsVisible = true
				aboutVisible = true
			}
		val state = ShellModalState(overlays = overlays)

		assertTrue(escape(state))
		assertFalse(overlays.settingsVisible, "preferences sits above the Help dialogs")
		assertTrue(overlays.aboutVisible, "and the dialog beneath it survives the first Escape")

		assertTrue(escape(state))
		assertFalse(overlays.aboutVisible, "a second Escape takes the next one down")
	}

	@Test
	fun quickSetupSitsAbovePreferences() {
		val overlays =
			ShellOverlayState().apply {
				settingsVisible = true
				quickSetupVisible = true
			}
		val state = ShellModalState(overlays = overlays)

		assertTrue(escape(state))
		assertFalse(overlays.quickSetupVisible, "Quick Setup closes before preferences")
		assertTrue(overlays.settingsVisible, "which survives the first Escape")
	}

	@Test
	fun quickSetupLivesInTheAppsHolderNotTheShell() {
		// Quick Setup state is app-owned so it persists across shell rebuilds on document swap.
		val quickSetup = QuickSetupState(visible = true)
		assertTrue(ShellOverlayState(quickSetup).quickSetupVisible, "open in the first shell")

		val rebuilt = ShellOverlayState(quickSetup)
		assertTrue(rebuilt.quickSetupVisible, "and still open in the shell a document swap rebuilds")

		assertTrue(escape(ShellModalState(overlays = rebuilt)))
		assertFalse(quickSetup.visible, "Escape in the new shell closes it in the app's holder")
	}

	@Test
	fun aConfirmOverQuickSetupTakesEscapeWhileQuickSetupStaysOpen() {
		// Alert arms outrank self-focused overlays, so confirms over Quick Setup intercept Escape.
		val overlays =
			ShellOverlayState().apply {
				quickSetupVisible = true
				pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) {}
			}
		val state = ShellModalState(overlays = overlays)

		assertTrue(escape(state))
		assertNull(overlays.pendingConfirm, "Escape cancels the confirm")
		assertTrue(overlays.quickSetupVisible, "and Quick Setup stays open")
	}

	@Test
	fun theExportOptionsDialogSitsAtopTheSelfFocusedFamily() {
		val overlays =
			ShellOverlayState().apply {
				pendingExportOptions = exportOptionsRequest()
				settingsVisible = true
			}
		val state = ShellModalState(overlays = overlays)

		assertTrue(escape(state))
		assertNull(overlays.pendingExportOptions, "the export dialog closes before preferences")
		assertTrue(overlays.settingsVisible, "which survives the first Escape")

		assertTrue(escape(state))
		assertFalse(overlays.settingsVisible)
	}

	@Test
	fun aConfirmDialogOutranksTheExportOptionsDialog() {
		// Confirm alerts outrank self-focused overlays including the export dialog.
		val overlays =
			ShellOverlayState().apply {
				pendingExportOptions = exportOptionsRequest()
				pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) {}
			}
		val state = ShellModalState(overlays = overlays)

		assertTrue(escape(state))
		assertNull(overlays.pendingConfirm, "the confirm took it")
		assertNotNull(overlays.pendingExportOptions, "and the export dialog beneath it stays up")
	}

	@Test
	fun aConfirmOverPreferencesTakesEnterAndEscapeWhilePreferencesStaysOpen() {
		// Confirm alerts outrank Preferences, so conflict prompts intercept Enter and Escape.
		var reassignCount = 0
		val overlays =
			ShellOverlayState().apply {
				settingsVisible = true
				pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { reassignCount++ }
			}
		val state = ShellModalState(overlays = overlays)

		assertTrue(escape(state))
		assertNull(overlays.pendingConfirm, "Escape cancels the prompt")
		assertTrue(overlays.settingsVisible, "and Preferences stays open")
		assertEquals(0, reassignCount)

		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) { reassignCount++ }
		assertTrue(enter(state))
		assertNull(overlays.pendingConfirm, "Enter confirms the prompt")
		assertTrue(overlays.settingsVisible, "and Preferences still stays open")
		assertEquals(1, reassignCount)
	}

	@Test
	fun anInlineEditorTakesEscapeAndYieldsOtherKeysToTheField() {
		val inline = RecordingInlineEdit()
		val state = ShellModalState(inlineEditController = inline.controller)

		assertFalse(press(Key.A, state), "letters must reach the field, not fire file commands")
		assertFalse(inline.cancelled)

		assertTrue(escape(state))
		assertTrue(inline.cancelled)
	}

	/** Active text fields intercept Ctrl+X, Ctrl+C, and Ctrl+V ahead of clipboard commands. */
	@Test
	fun theClipboardChordsReachALiveTextFieldInsteadOfTheirCommands() {
		val session = session()
		val clipboard = EditorClipboard()
		val registry = CommandRegistry()
		registry.registerAll(clipboardCommands(session, SessionAvailability(session), clipboard, ScrubCancelController(), CommandRouting { null }, KeyformSheetViews(), null, pasteObjectsLauncher(pasteHost(session), clipboard)))
		val keymap = Keymap.fromSpecs(keymapPresetSpecs("default"))
		val typing = ShellModalState(inlineEditController = RecordingInlineEdit().controller, commandRegistry = registry, keymap = keymap, editorSession = session)
		val drawableCount = session.model.value.drawables.size

		assertFalse(press(Key.X, typing, primaryModifier = true))
		assertFalse(press(Key.C, typing, primaryModifier = true))
		assertNull(clipboard.content)
		assertEquals(drawableCount, session.model.value.drawables.size)

		val idle = ShellModalState(commandRegistry = registry, keymap = keymap, editorSession = session)
		assertTrue(press(Key.C, idle, primaryModifier = true), "with no field live the chord is the command's")
		assertNotNull(clipboard.content)

		assertFalse(press(Key.V, typing, primaryModifier = true))
		assertEquals(drawableCount, session.model.value.drawables.size)
		assertTrue(press(Key.V, idle, primaryModifier = true))
		assertEquals(drawableCount + 1, session.model.value.drawables.size)
		assertTrue(press(Key.X, idle, primaryModifier = true))
		assertEquals(drawableCount, session.model.value.drawables.size)
	}

	// Arms 7-8: modal operator Escape and Enter arms shared across all three families.

	@Test
	fun escapeCancelsAnyModalOperator() {
		for ((family, session) in latchedOperatorFamilies()) {
			assertTrue(escape(ShellModalState(editorSession = session)), family)

			assertNull(session.activeMeshOperator.value, family)
			assertNull(session.activeObjectOperator.value, family)
			assertNull(session.activeUvOperator.value, family)
		}
	}

	@Test
	fun escapeOnAMeshOperatorDoesNotAlsoClearTheVertexSelection() {
		// Operator cancel runs ahead of clear-selection so cancelling a grab preserves selection.
		val session = session(EditorMode.Edit)
		session.beginMeshOperator(MeshOperatorKind.Grab, areaId)
		assertNotNull(session.activeMeshOperator.value, "fixture: the grab must be running")
		val before = session.meshSelection.value

		assertTrue(escape(ShellModalState(editorSession = session)))

		assertNull(session.activeMeshOperator.value)
		assertEquals(before, session.meshSelection.value, "the grab was cancelled, not the selection")
	}

	@Test
	fun enterConfirmsAnyModalOperator() =
		runTest {
			for ((family, session) in latchedOperatorFamilies()) {
				var confirms = 0
				val collector = launch { session.meshConfirmRequests.collect { confirms++ } }
				@OptIn(ExperimentalCoroutinesApi::class)
				runCurrent()

				assertTrue(enter(ShellModalState(editorSession = session)))
				@OptIn(ExperimentalCoroutinesApi::class)
				runCurrent()

				assertEquals(1, confirms, "$family: Enter mirrors a primary click through the shared confirm signal")
				collector.cancel()
			}
		}

	// Arm 9: pie menu.

	@Test
	fun anOpenPieMenuTakesEscapeAndSwallowsUnhandledKeys() {
		val session = session(EditorMode.Object)
		session.openPieMenu(PieMenuKind.PivotMode)
		val state = ShellModalState(editorSession = session)

		assertTrue(press(Key.A, state), "shortcuts must not fire under the ring")
		assertNotNull(session.activePieMenu.value, "an unmapped key leaves the ring up")

		assertTrue(escape(state))
		assertNull(session.activePieMenu.value)
	}

	@Test
	fun aPieMenuDigitPicksItsEntryAndClosesTheRing() {
		val session = session(EditorMode.Object)
		session.openPieMenu(PieMenuKind.PivotMode)
		// Use real PivotMode family members with recording handlers so the pie ring populates them.
		val picked = mutableListOf<String>()
		val registry = CommandRegistry()
		shellCommandTables(session)
			.filter { command -> command.group == CommandFamily.PivotMode }
			.forEach { member -> registry.register(member.copy(handler = { picked += member.id })) }
		val state = ShellModalState(editorSession = session, commandRegistry = registry)

		assertTrue(press(Key.One, state))

		assertEquals(listOf("transform.pivot.median"), picked, "digit 1 picks the first chip, matching the ordinal it draws")
		assertNull(session.activePieMenu.value, "and the ring closes behind the pick")
	}

	/** The Pivot pie fills four slots, so the digits of the other four pick nothing. */
	@Test
	fun aPieMenuDigitPicksTheChoiceItsNumberingGivesIt() {
		val digitKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
		val padKeys = listOf(Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9)
		// The slot each digit from 1 to 9 picks, clockwise from West, or null where the ring stays open.
		val slotsByDigit =
			mapOf(
				PieMenuNumbering.Sequential to listOf(0, 1, 2, 3, null, null, null, null, null),
				PieMenuNumbering.Cardinal to listOf(null, null, null, 0, null, null, 1, 2, 3),
			)

		for ((numbering, slots) in slotsByDigit) {
			for (keys in listOf(digitKeys, padKeys)) {
				val picks =
					keys.map { key ->
						val session = session(EditorMode.Object)
						session.openPieMenu(PieMenuKind.PivotMode)
						val picked = mutableListOf<String>()
						val registry = CommandRegistry()
						val members = shellCommandTables(session).filter { command -> command.group == CommandFamily.PivotMode }
						members.forEach { member -> registry.register(member.copy(handler = { picked += member.id })) }

						assertTrue(press(key, ShellModalState(editorSession = session, commandRegistry = registry, pieMenuNumbering = numbering)), "the ring takes every key")
						assertEquals(picked.isEmpty(), session.activePieMenu.value != null, "$numbering: the ring stays up until something is picked")

						picked.singleOrNull()?.let { id -> members.indexOfFirst { member -> member.id == id } }
					}

				assertEquals(slots, picks, "$numbering, digits 1 to 9")
			}
		}
	}

	@Test
	fun aPieMenuIgnoresKeyUp() {
		// The arm handles key-down only.
		val session = session(EditorMode.Object)
		session.openPieMenu(PieMenuKind.PivotMode)

		press(Key.Escape, ShellModalState(editorSession = session), isDown = false)

		assertNotNull(session.activePieMenu.value)
	}

	// Arms 10-11: axis locks during active modal operators.

	@Test
	fun xAndZToggleTheAxisLockUnderEveryOperatorFamily() {
		for ((family, session) in latchedOperatorFamilies()) {
			val state = ShellModalState(editorSession = session)

			assertTrue(press(Key.X, state), family)
			assertEquals(TransformAxisConstraint.AxisX, session.axisConstraint.value, family)

			assertTrue(press(Key.Z, state), family)
			assertEquals(TransformAxisConstraint.AxisZ, session.axisConstraint.value, family)
		}
	}

	/** Modified X or Z chords pass through to the keymap without locking an axis. */
	@Test
	fun xAndZWithAModifierPassOnAndLockNothing() {
		for ((family, session) in latchedOperatorFamilies()) {
			val state = ShellModalState(editorSession = session)

			assertFalse(press(Key.Z, state, primaryModifier = true), "$family: the primary modifier's Z passes on")
			assertFalse(press(Key.Z, state, primaryModifier = true, shift = true), "$family: so does Redo's chord")
			assertFalse(press(Key.X, state, shift = true), "$family: and Shift+X")
			assertFalse(press(Key.X, state, alt = true), "$family: and Alt+X")
			assertNull(session.axisConstraint.value, "$family: none of them locks an axis")
		}
	}

	/** Bare T cycles the depth surface only during a Pose Rotate; elsewhere it reaches the keymap. */
	@Test
	fun tCyclesTheDepthSurfaceOnlyDuringAPoseRotate() {
		val posing = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		posing.togglePoseMode()
		posing.selectAllMeshElements()
		posing.beginMeshOperator(MeshOperatorKind.Rotate, areaId)
		assertNotNull(posing.activeMeshOperator.value, "the Pose Rotate latched")

		assertTrue(press(Key.T, ShellModalState(editorSession = posing)), "a Pose Rotate takes T")
		assertEquals(DepthSurface.Flat, posing.depthSurface.value, "the cycle steps on from Unchanged")

		// Modified T chords pass through to the keymap.
		assertFalse(press(Key.T, ShellModalState(editorSession = posing), primaryModifier = true), "the primary modifier's T passes on")
		assertFalse(press(Key.T, ShellModalState(editorSession = posing), shift = true), "Shift+T passes on")
		assertEquals(DepthSurface.Flat, posing.depthSurface.value, "and neither cycles the surface")

		// Outside Pose Rotate, T falls through to the toolbar toggle binding.
		val editRotate = session(EditorMode.Edit).apply { beginMeshOperator(MeshOperatorKind.Rotate, areaId) }
		assertNotNull(editRotate.activeMeshOperator.value, "the Edit Rotate latched")
		assertFalse(press(Key.T, ShellModalState(editorSession = editRotate)), "an Edit Rotate leaves T alone")
		assertEquals(DepthSurface.Unchanged, editRotate.depthSurface.value)

		for ((family, latched) in latchedOperatorFamilies()) {
			assertFalse(press(Key.T, ShellModalState(editorSession = latched)), family)
		}

		assertFalse(press(Key.T, ShellModalState(editorSession = session(EditorMode.Object))), "and so does an idle session")
	}

	/** T posts a notice only when no axis is locked (locked rotations show it in the inset). */
	@Test
	fun tAnnouncesTheSurfaceOnlyWithNoAxisLocked() {
		val posing = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		posing.togglePoseMode()
		posing.selectAllMeshElements()
		posing.beginMeshOperator(MeshOperatorKind.Rotate, areaId)
		assertNotNull(posing.activeMeshOperator.value, "the Pose Rotate latched")
		val state = ShellModalState(editorSession = posing)

		press(Key.Z, state)
		assertEquals(TransformAxisConstraint.AxisZ, posing.axisConstraint.value, "Z locked the axis")
		press(Key.T, state)
		assertEquals(DepthSurface.Flat, posing.depthSurface.value)
		assertNull(posing.notice.value, "the locked rotation's inset names the surface, so no notice does")

		press(Key.Z, state)
		assertNull(posing.axisConstraint.value, "Z again released the lock")
		press(Key.T, state)
		assertEquals(DepthSurface.Cylinder, posing.depthSurface.value)
		assertEquals("notice.depthSurface.cylinder", posing.notice.value?.messageKey, "an unlocked T names the surface")
	}

	@Test
	fun xIsNotClaimedWithNoOperatorRunning() {
		// Without a live operator, X falls through to the keymap.
		val session = session(EditorMode.Object)

		assertFalse(press(Key.X, ShellModalState(editorSession = session)))
		assertNull(session.axisConstraint.value)
	}

	/** X locks the axis during an operator even though presets bind X to Delete. */
	@Test
	fun xLocksTheAxisDuringAGrabAndDeletesOnlyWithNoneRunning() {
		for (presetId in listOf("default", "cubism", "blender")) {
			val registry = RecordingRegistry("object.delete")
			val keymap = Keymap.fromSpecs(keymapPresetSpecs(presetId))
			val session = session(EditorMode.Object)
			val state = ShellModalState(editorSession = session, commandRegistry = registry.registry, keymap = keymap)
			session.beginObjectOperator(MeshOperatorKind.Grab, areaId)
			assertNotNull(session.activeObjectOperator.value, "$presetId: the fixture must actually latch")

			assertTrue(press(Key.X, state), presetId)
			assertEquals(TransformAxisConstraint.AxisX, session.axisConstraint.value, presetId)
			assertFalse(registry.invoked, "$presetId: a Grab's X is the axis lock, never the delete under it")

			session.clearObjectOperator()
			assertNull(session.activeObjectOperator.value, "$presetId: the Grab ended")

			assertTrue(press(Key.X, state), presetId)
			assertTrue(registry.invoked, "$presetId: with nothing running the same key is the keymap's")
		}
	}

	// Arms 12-17: armed tools and in-flight panel gestures.

	@Test
	fun anArmedSelectToolTakesEscapeAndEnterAndCancelsBeforeDisarming() =
		runTest {
			for (key in listOf(Key.Escape, Key.Enter)) {
				val session = session(EditorMode.Object)
				session.beginBoxSelect(areaId)
				assertNotNull(session.activeSelectTool.value, "fixture: the tool must be armed")
				var cancels = 0
				val collector = launch { session.meshGestureCancelRequests.collect { cancels++ } }
				@OptIn(ExperimentalCoroutinesApi::class)
				runCurrent()

				assertTrue(press(key, ShellModalState(editorSession = session)))
				@OptIn(ExperimentalCoroutinesApi::class)
				runCurrent()

				// Emit cancel directly rather than waiting on a recomposition effect after disarm.
				assertEquals(1, cancels, "$key resolves the in-flight gesture")
				assertNull(session.activeSelectTool.value, "$key disarms the tool")
				collector.cancel()
			}
		}

	/** Escape and Enter put an armed brush down, leaving the selection and the mode as they are. */
	@Test
	fun anArmedBrushTakesEscapeAndEnter() {
		for (key in listOf(Key.Escape, Key.Enter, Key.NumPadEnter)) {
			val session = session(EditorMode.Edit)
			session.selectAllMeshElements()
			val selection = session.meshSelection.value
			session.beginBrush(BrushKind.Grab, areaId)
			assertNotNull(session.armedBrush.value, "fixture: the brush must be armed")

			assertTrue(press(key, ShellModalState(editorSession = session)), "$key")

			assertNull(session.armedBrush.value, "$key")
			assertEquals(EditorMode.Edit, session.mode.value, "$key")
			assertEquals(selection, session.meshSelection.value, "$key")
		}
	}

	/** What runs over an armed brush ends first: a stroke, a select tool, Zoom Region, and the drag of a panel. */
	@Test
	fun escapeEndsWhatRunsOverABrushBeforeTheBrush() {
		val running =
			listOf<Pair<String, (EditorSession) -> Unit>>(
				"a select tool" to { session -> session.beginBoxSelect(areaId) },
				"Zoom Region" to { session -> session.armZoomRegion(areaId) },
			)

		for ((name, start) in running) {
			val session = session(EditorMode.Edit)
			session.beginBrush(BrushKind.Grab, areaId)
			start(session)
			val state = ShellModalState(editorSession = session)

			assertTrue(escape(state), name)
			assertNotNull(session.armedBrush.value, "$name ends and the brush stays")
			assertNull(session.activeSelectTool.value, name)
			assertNull(session.zoomRegionArmedArea.value, name)

			assertTrue(escape(state), name)
			assertNull(session.armedBrush.value, "$name: the next Escape puts the brush down")
		}

		val session = session(EditorMode.Edit)
		session.beginBrush(BrushKind.Grab, areaId)
		session.setBrushStrokeRunning(true)
		assertTrue(escape(ShellModalState(editorSession = session)))
		assertNotNull(session.armedBrush.value, "a stroke has Escape while it is held")
		session.setBrushStrokeRunning(false)

		val rowDrag = RecordingRowDrag()
		assertTrue(escape(ShellModalState(editorSession = session, rowDragCancel = rowDrag.controller)))
		assertNotNull(session.armedBrush.value, "and so has the drag of a panel")
	}

	/**
	 * A held stroke takes every key press and runs only what resizes the brush.  Escape asks for the stroke to be
	 * dropped, and with no stroke held each key does what it is bound to.
	 */
	@Test
	fun aHeldStrokeTakesEveryKeyAndRunsOnlyTheBrushSize() =
		runTest {
			val bound =
				mapOf(
					Key.Delete to "object.delete",
					Key.Tab to "mode.toggleEdit",
					Key.D to "brush.last",
					Key.NumPadAdd to "mesh.circleSelect.grow",
					Key.NumPadSubtract to "mesh.circleSelect.shrink",
				)
			val ran = mutableListOf<String>()
			val registry = CommandRegistry().apply { bound.values.forEach { commandId -> register(Command(commandId, title = Res.string.cmd_mesh_grab) { ran.add(commandId) }) } }
			val session = session(EditorMode.Edit)
			session.beginBrush(BrushKind.Grab, areaId)
			val state = ShellModalState(editorSession = session, commandRegistry = registry, keymap = Keymap(bound.map { (key, commandId) -> KeyChord(assertNotNull(keyName(key))) to commandId }.toMap()))
			var cancels = 0
			val collector = launch { session.meshGestureCancelRequests.collect { cancels++ } }
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()

			session.setBrushStrokeRunning(true)

			for (key in bound.keys + Key.Enter + Key.Q) {
				assertTrue(press(key, state), "$key is taken")
			}

			assertEquals(listOf("mesh.circleSelect.grow", "mesh.circleSelect.shrink"), ran)
			assertNotNull(session.armedBrush.value, "Enter leaves the brush armed")
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()
			assertEquals(0, cancels)

			assertTrue(escape(state))
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()
			assertEquals(1, cancels)
			assertNotNull(session.armedBrush.value, "Escape drops the stroke alone")

			session.setBrushStrokeRunning(false)
			ran.clear()
			bound.keys.forEach { key -> press(key, state) }
			assertEquals(bound.values.toList(), ran, "with no stroke held")
			collector.cancel()
		}

	/** A dialog that comes up during a stroke still has the keys. */
	@Test
	fun aDialogOutranksAHeldStroke() {
		val session = session(EditorMode.Edit)
		session.beginBrush(BrushKind.Grab, areaId)
		session.setBrushStrokeRunning(true)
		val overlays = ShellOverlayState().apply { pendingAlert = AlertRequest(Res.string.cmd_mesh_grab) }

		assertTrue(escape(ShellModalState(overlays = overlays, editorSession = session)))

		assertNull(overlays.pendingAlert)
	}

	@Test
	fun anArmedSheetMarqueeTakesEscape() {
		val (views, sheet) = sheetViews(armed = true)

		assertTrue(escape(ShellModalState(keyformSheets = views)))

		assertFalse(sheet.armed, "an armed marquee hides the cursor, so it must always have a way out")
	}

	@Test
	fun anArmedRelationPickTakesEscape() {
		val relationPick = RelationPickController()
		relationPick.arm(accepts = emptySet()) {}
		val selection = nonEmptySelection()
		val state = ShellModalState(selection = selection, relationPick = relationPick)

		assertTrue(escape(state))

		assertNull(relationPick.request)
		assertFalse(selection.selection.isEmpty, "abandoning a pick must never also wipe the selection")
	}

	@Test
	fun anyBindableKeyEndsAnArmedRelationPickWithoutRunningItsCommand() {
		// Consume bindable keys to prevent commands from starting under an active pick.
		val strokes =
			listOf(
				ShellKeyStroke(Key.G, isDown = true),
				ShellKeyStroke(Key.Tab, isDown = true),
				ShellKeyStroke(Key.Z, isDown = true, primaryModifier = true),
				ShellKeyStroke(Key.Enter, isDown = true),
			)

		strokes.forEach { stroke ->
			val relationPick = RelationPickController()
			relationPick.arm(accepts = emptySet()) {}
			val registry = RecordingRegistry("bound.command")
			val chord = KeyChord(assertNotNull(keyName(stroke.key), "fixture: ${stroke.key} must be bindable"), primaryModifier = stroke.primaryModifier)
			val state = ShellModalState(relationPick = relationPick, commandRegistry = registry.registry, keymap = Keymap(mapOf(chord to "bound.command")))

			assertTrue(handleModalKeyLadder(stroke, state), "${stroke.key} is swallowed")

			assertNull(relationPick.request, "${stroke.key} ends the pick")
			assertFalse(registry.invoked, "${stroke.key} does not also run its binding")
		}
	}

	@Test
	fun aModifierAloneLeavesAnArmedRelationPickArmed() {
		// Keep the pick armed for standalone modifiers (e.g. Alt+click stack picking).
		listOf(Key.AltLeft, Key.ShiftLeft, Key.CtrlLeft, Key.MetaLeft).forEach { key ->
			val relationPick = RelationPickController()
			relationPick.arm(accepts = emptySet()) {}

			press(key, ShellModalState(relationPick = relationPick), alt = key == Key.AltLeft)

			assertNotNull(relationPick.request, "$key alone keeps the pick armed")
		}
	}

	@Test
	fun aKeyUpLeavesAnArmedRelationPickArmed() {
		val relationPick = RelationPickController()
		relationPick.arm(accepts = emptySet()) {}

		press(Key.G, ShellModalState(relationPick = relationPick), isDown = false)

		assertNotNull(relationPick.request, "only a press ends the pick")
	}

	@Test
	fun anArmedZoomRegionTakesEscape() {
		val session = session(EditorMode.Object)
		session.armZoomRegion(areaId)
		assertNotNull(session.zoomRegionArmedArea.value, "fixture: the region must be armed")

		assertTrue(escape(ShellModalState(editorSession = session)))

		assertNull(session.zoomRegionArmedArea.value)
	}

	@Test
	fun anInFlightRowDragTakesEscapeWithoutDeselectingTheDraggedRows() {
		// Row drag cancel runs ahead of clear-selection so dragged rows stay selected.
		val rowDrag = RecordingRowDrag()
		val registry = RecordingRegistry("row.dragCancel")
		val selection = nonEmptySelection()
		val state =
			ShellModalState(
				selection = selection,
				rowDragCancel = rowDrag.controller,
				commandRegistry = registry.registry,
			)

		assertTrue(escape(state))

		assertTrue(registry.invoked, "the cancel routes through the registry, mirroring area.dragCancel")
		assertFalse(selection.selection.isEmpty, "and the dragged rows keep their selection")
	}

	/** Recording stub for [ScrubCancelController.cancel]. */
	private class RecordingScrub {
		var cancelled = false
		val controller = ScrubCancelController().apply { cancel = { cancelled = true } }
	}

	@Test
	fun anInFlightScrubTakesEscapeWithoutClearingTheSelection() {
		// Scrub cancel runs ahead of clear-selection so the scrubbed Properties row stays mounted.
		val scrub = RecordingScrub()
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(selection = selection, scrubCancel = scrub.controller)))

		assertTrue(scrub.cancelled)
		assertFalse(selection.selection.isEmpty, "and the row's selection survives")
	}

	@Test
	fun anInFlightScrubClaimsEscapeAlone() {
		val scrub = RecordingScrub()
		val registry = RecordingRegistry("some.command")
		val keymap = Keymap(mapOf(KeyChord("KeyS") to "some.command"))
		val state = ShellModalState(scrubCancel = scrub.controller, commandRegistry = registry.registry, keymap = keymap)

		assertTrue(press(Key.S, state), "every other key is still the keymap's")

		assertTrue(registry.invoked)
		assertFalse(scrub.cancelled)
	}

	@Test
	fun anInFlightDividerDragTakesEscapeWithoutClearingTheSelection() {
		// Divider drags live inside SplitContainer rather than AreaDragController, so this arm handles them separately.
		val splitterDragCancel = SplitterDragCancelController()
		var cancelled = false
		splitterDragCancel.cancel = { cancelled = true }
		val registry = RecordingRegistry("area.dragCancel")
		val selection = nonEmptySelection()
		val state =
			ShellModalState(
				editorSession = session(EditorMode.Object),
				selection = selection,
				splitterDragCancel = splitterDragCancel,
				commandRegistry = registry.registry,
			)

		assertTrue(escape(state))

		assertTrue(registry.invoked, "the cancel routes through area.dragCancel like the corner drag")
		assertFalse(selection.selection.isEmpty, "and resizing a panel never touches the selection")
		assertFalse(cancelled, "the recording seam is only reached through the real command, not directly")
	}

	@Test
	fun noDividerDragLeavesEscapeToTheArmsBelow() {
		// With no divider drag active, Escape falls through to clear-selection.
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(selection = selection, splitterDragCancel = SplitterDragCancelController())))

		assertTrue(selection.selection.isEmpty)
	}

	// Arms 18-19: viewport gestures and final clear-selection before keymap fallthrough.

	@Test
	fun anInFlightViewportDragTakesEscapeWithoutClearingTheSelection() =
		runTest {
			val session = session(EditorMode.Object)
			session.setViewportGestureActive(true)
			val selection = nonEmptySelection()
			var cancels = 0
			val collector = launch { session.meshGestureCancelRequests.collect { cancels++ } }
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()

			assertTrue(escape(ShellModalState(editorSession = session, selection = selection)))
			@OptIn(ExperimentalCoroutinesApi::class)
			runCurrent()

			assertEquals(1, cancels)
			assertFalse(selection.selection.isEmpty, "cancelling a drag never also wipes the selection")
			collector.cancel()
		}

	@Test
	fun editModeConsumesEscapeAndNeverClearsTheObjectSelection() {
		// Edit mode preserves object selection, which identifies the edited drawable.
		val session = session(EditorMode.Edit)
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(editorSession = session, selection = selection)))

		assertFalse(selection.selection.isEmpty)
	}

	@Test
	fun objectModeEscapeClearsANonEmptySelection() {
		val session = session(EditorMode.Object)
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(editorSession = session, selection = selection)))

		assertTrue(selection.selection.isEmpty)
	}

	@Test
	fun aNullSessionCountsAsObjectModeForTheClear() {
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(selection = selection)))

		assertTrue(selection.selection.isEmpty)
	}

	// Keymap fallthrough.

	@Test
	fun anUnclaimedKeyReachesTheKeymap() {
		val registry = RecordingRegistry("mesh.grab")
		val keymap = Keymap(mapOf(KeyChord("KeyG") to "mesh.grab"))
		val state = ShellModalState(commandRegistry = registry.registry, keymap = keymap)

		assertTrue(press(Key.G, state))
		assertTrue(registry.invoked)
	}

	@Test
	fun anUnclaimedKeyUpReachesNothing() {
		val registry = RecordingRegistry("mesh.grab")
		val keymap = Keymap(mapOf(KeyChord("KeyG") to "mesh.grab"))
		val state = ShellModalState(commandRegistry = registry.registry, keymap = keymap)

		assertFalse(press(Key.G, state, isDown = false))
		assertFalse(registry.invoked, "only key-down dispatches")
	}

	@Test
	fun theKeymapSeesTheStrokesModifiers() {
		val registry = RecordingRegistry("mesh.grab")
		val keymap = Keymap(mapOf(KeyChord("KeyG", primaryModifier = true, shift = true) to "mesh.grab"))
		val state = ShellModalState(commandRegistry = registry.registry, keymap = keymap)

		assertFalse(press(Key.G, state), "the bare chord is unbound")
		assertTrue(press(Key.G, state, primaryModifier = true, shift = true))
		assertTrue(registry.invoked)
	}

	@Test
	fun aLiteralControlStrokeDispatchesItsOwnBinding() {
		val registry = RecordingRegistry("mode.togglePose")
		val keymap = Keymap(mapOf(KeyChord("Tab", controlKey = true) to "mode.togglePose"))
		val state = ShellModalState(commandRegistry = registry.registry, keymap = keymap)

		assertTrue(handleModalKeyLadder(ShellKeyStroke(Key.Tab, isDown = true, controlKey = true), state))
		assertTrue(registry.invoked)
	}

	@Test
	fun aLiteralControlStrokeFallsBackToThePrimaryBinding() {
		val registry = RecordingRegistry("mesh.grab")
		val keymap = Keymap(mapOf(KeyChord("KeyG", primaryModifier = true) to "mesh.grab"))
		val state = ShellModalState(commandRegistry = registry.registry, keymap = keymap)

		assertTrue(handleModalKeyLadder(ShellKeyStroke(Key.G, isDown = true, controlKey = true), state), "Control+G reaches the primary binding on macOS")
		assertTrue(registry.invoked)
	}

	// Precedence with multiple overlapping modals.

	@Test
	fun aConfirmDialogOutranksEverythingBelowIt() {
		val session = session(EditorMode.Edit)
		session.beginMeshOperator(MeshOperatorKind.Grab, areaId)
		val overlays = ShellOverlayState().apply { pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) {} }
		val menu = RecordingMenuBar()
		val scrub = RecordingScrub()
		val selection = nonEmptySelection()

		assertTrue(
			escape(
				ShellModalState(
					overlays = overlays,
					menuBarController = menu.controller,
					scrubCancel = scrub.controller,
					editorSession = session,
					selection = selection,
				),
			),
		)

		assertNull(overlays.pendingConfirm, "the dialog took it")
		assertFalse(menu.closed, "and nothing below it ran")
		assertFalse(scrub.cancelled)
		assertNotNull(session.activeMeshOperator.value)
		assertFalse(selection.selection.isEmpty)

		overlays.pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) {}
		assertTrue(enter(ShellModalState(overlays = overlays, menuBarController = menu.controller, editorSession = session, selection = selection)))

		assertNull(overlays.pendingConfirm, "Enter goes to the dialog too")
		assertNotNull(session.activeMeshOperator.value, "rather than confirming the operator beneath it")
	}

	@Test
	fun anOpenMenuOutranksAModalOperator() {
		val session = session(EditorMode.Edit)
		session.beginMeshOperator(MeshOperatorKind.Grab, areaId)
		val menu = RecordingMenuBar()

		assertTrue(escape(ShellModalState(menuBarController = menu.controller, editorSession = session)))

		assertTrue(menu.closed)
		assertNotNull(session.activeMeshOperator.value, "the grab survives closing the menu")
	}

	@Test
	fun aModalOperatorOutranksAnArmedSelectTool() {
		// beginMeshOperator clears any armed select tool, so Escape cancels the latched operator first.
		val session = session(EditorMode.Edit)
		session.beginBoxSelect(areaId)
		session.beginMeshOperator(MeshOperatorKind.Grab, areaId)
		assertNotNull(session.activeMeshOperator.value, "fixture: the grab must be running")
		assertNull(session.activeSelectTool.value, "the latches are mutually exclusive")

		assertTrue(escape(ShellModalState(editorSession = session)))

		assertNull(session.activeMeshOperator.value)
	}

	@Test
	fun anAreaDragTakesEscapeThroughTheDragCancelCommand() {
		// Corner drag Escape routes directly to area.dragCancel ahead of viewport and clear-selection arms.
		for (mode in listOf(EditorMode.Object, EditorMode.Edit)) {
			val selection = nonEmptySelection()
			val registry = RecordingRegistry("area.dragCancel")
			val state =
				ShellModalState(
					editorSession = session(mode),
					selection = selection,
					dragController = draggingController(),
					commandRegistry = registry.registry,
				)

			assertTrue(escape(state), "Escape is taken in $mode")
			assertTrue(registry.invoked, "Escape reached area.dragCancel in $mode")
			assertFalse(selection.selection.isEmpty, "and did not clear the selection on the way in $mode")
		}
	}

	@Test
	fun anArmedSheetMarqueeOutranksTheClearSelection() {
		val (views, sheet) = sheetViews(armed = true)
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(selection = selection, keyformSheets = views)))

		assertFalse(sheet.armed)
		assertFalse(selection.selection.isEmpty, "disarming a marquee is not a deselect")
	}

	@Test
	fun anUnarmedSheetLeavesEscapeToTheArmsBelow() {
		// Only an armed sheet marquee claims Escape.
		val (views, _) = sheetViews(armed = false)
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(selection = selection, keyformSheets = views)))

		assertTrue(selection.selection.isEmpty, "with nothing armed the clear-selection arm runs")
	}

	// Whole-bone Pose mode selection and axis lock behavior.

	/**
	 * Object-mode session with one bone selected and active.
	 *
	 * @return EditorSession The fixture session.
	 */
	private fun boneSession(): EditorSession {
		val parameter = ParameterId("P")
		val boneId = DeformerId("bone")
		val bone =
			Deformer.Rotation(
				id = boneId,
				name = "bone",
				parent = null,
				partId = null,
				baseAngle = 0f,
				geometryGrid =
					KeyformGrid(
						listOf(KeyformAxis(parameter, floatArrayOf(-1f, 1f))),
						listOf(KeyformCell(intArrayOf(0), RotationPivotForm(0f, 0f, 0f, 1f)), KeyformCell(intArrayOf(1), RotationPivotForm(0f, 0f, 0f, 1f))),
					),
				length = 10f,
			)
		val session =
			EditorSession(
				PuppetModel(
					parameters = listOf(Parameter(parameter, "P", -1f, 1f, 0f)),
					parts = emptyList(),
					deformers = listOf(bone),
					drawables = listOf(meshDrawable("a")),
					rootChildren = emptyList(),
					rootPartId = null,
				),
			)
		val target = SelectionTarget.Deformer(boneId)
		session.setSelection(Selection(setOf(target), target))

		return session
	}

	/**
	 * [boneSession] switched to Pose mode.
	 *
	 * @return EditorSession The fixture session.
	 */
	private fun bonePosingSession(): EditorSession {
		val session = boneSession()
		session.setMode(EditorMode.Pose)
		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(session.selectsObjects, "the fixture must pose whole bones")

		return session
	}

	@Test
	fun escapeClearsTheSelectionWhileBonesArePosed() {
		val selection = nonEmptySelection()

		assertTrue(escape(ShellModalState(editorSession = bonePosingSession(), selection = selection)))

		assertTrue(selection.selection.isEmpty, "whole bones are selected as objects are, so Escape clears them")
	}

	@Test
	fun anAxisKeyOnAWholeBonesScaleLocksIt() {
		for (session in listOf(bonePosingSession(), boneSession())) {
			val state = ShellModalState(editorSession = session)
			session.beginObjectOperator(MeshOperatorKind.Scale, areaId)
			assertNotNull(session.activeObjectOperator.value, "${session.mode.value}: the fixture must actually latch")

			assertTrue(press(Key.X, state))
			assertEquals(TransformAxisConstraint.AxisX, session.axisConstraint.value, "${session.mode.value}: the bone still scales by one number")
			assertNull(session.notice.value, "and nothing is refused")
		}
	}

	// MIDI input gate.

	/** `shellHoldsInput` matches the exact modals that block keys from reaching the keymap. */
	@Test
	fun theMidiGateHoldsExactlyWhereAnOrdinaryKeyNeverReachesTheKeymap() {
		val keymap = Keymap(mapOf(KeyChord("KeyG") to "bound.command"))
		val holding =
			listOf<Pair<String, (CommandRegistry) -> ShellModalState>>(
				"a confirm" to { registry -> ShellModalState(overlays = ShellOverlayState().apply { pendingConfirm = ConfirmRequest(Res.string.cmd_mesh_grab) {} }, commandRegistry = registry, keymap = keymap) },
				"an open failure" to { registry -> ShellModalState(overlays = ShellOverlayState().apply { openFailure = DocumentOpenFailure(DocumentOpenError.ReadFailed, "model.cmo3") }, commandRegistry = registry, keymap = keymap) },
				"an alert" to { registry -> ShellModalState(overlays = ShellOverlayState().apply { pendingAlert = AlertRequest(Res.string.cmd_mesh_grab) }, commandRegistry = registry, keymap = keymap) },
				"an export report" to { registry -> ShellModalState(overlays = ShellOverlayState().apply { exportReport = ExportReport(ExportFormat.Cmo3, emptyList()) }, commandRegistry = registry, keymap = keymap) },
				"a repack report" to { registry -> ShellModalState(overlays = ShellOverlayState().apply { repackReport = AtlasRepackReport(emptyList()) }, commandRegistry = registry, keymap = keymap) },
				"an open menu" to { registry -> ShellModalState(menuBarController = MenuBarController().apply { closeOpenMenu = {} }, commandRegistry = registry, keymap = keymap) },
				"a key capture" to { registry -> ShellModalState(keyCapture = KeyCaptureController().apply { begin() }, commandRegistry = registry, keymap = keymap) },
				"Preferences" to { registry -> ShellModalState(overlays = ShellOverlayState().apply { settingsVisible = true }, commandRegistry = registry, keymap = keymap) },
				"the palette" to { registry -> ShellModalState(overlays = ShellOverlayState().apply { paletteVisible = true }, commandRegistry = registry, keymap = keymap) },
				"an inline edit" to { registry -> ShellModalState(inlineEditController = InlineEditController().apply { cancel = {} }, commandRegistry = registry, keymap = keymap) },
				"an open pie" to { registry -> ShellModalState(editorSession = session().apply { openPieMenu(PieMenuKind.PivotMode) }, commandRegistry = registry, keymap = keymap) },
				"an armed relation pick" to { registry -> ShellModalState(relationPick = RelationPickController().apply { arm(accepts = emptySet()) {} }, commandRegistry = registry, keymap = keymap) },
			)
		val open =
			listOf<Pair<String, (CommandRegistry) -> ShellModalState>>(
				"nothing" to { registry -> ShellModalState(commandRegistry = registry, keymap = keymap) },
				"a latched operator" to { registry -> ShellModalState(editorSession = latchedOperatorFamilies().first().second, commandRegistry = registry, keymap = keymap) },
			)

		for ((label, stateOf) in holding) {
			val recording = RecordingRegistry("bound.command")
			val state = stateOf(recording.registry)

			assertTrue(shellHoldsInput(state), "$label holds MIDI input")
			press(Key.G, state)
			assertFalse(recording.invoked, "$label keeps G from the keymap")
		}

		for ((label, stateOf) in open) {
			val recording = RecordingRegistry("bound.command")
			val state = stateOf(recording.registry)

			assertFalse(shellHoldsInput(state), "$label leaves MIDI input to the keymap")
			press(Key.G, state)
			assertTrue(recording.invoked, "$label lets G reach the keymap")
		}
	}
}