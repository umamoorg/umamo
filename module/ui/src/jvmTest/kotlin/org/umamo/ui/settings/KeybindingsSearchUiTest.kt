package org.umamo.ui.settings

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.jetbrains.compose.resources.stringResource
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.Keymap
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.formatAccelerator
import org.umamo.ui.action.parseKeyChord
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.kit.dialog.ConfirmDialog
import org.umamo.ui.kit.textentry.KeyCaptureController
import org.umamo.ui.kit.textentry.LocalKeyCapture
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_mesh_grab
import org.umamo.ui.resources.cmd_preferences
import org.umamo.ui.resources.settings_keybindings_category_edit
import org.umamo.ui.resources.settings_keybindings_press_shortcut
import org.umamo.ui.resources.settings_keybindings_search_record
import org.umamo.ui.resources.settings_keybindings_unbound
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.workspace.ConfirmRequest
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.shell.ShellModalState
import org.umamo.ui.workspace.shell.handleModalKeyLadder
import org.umamo.ui.workspace.shell.toShellKeyStroke
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies keybindings search filtering and chord recording under the modal key ladder.
 *
 * Looks up controls by their resolved resource strings so wording changes do not break tests.
 */
@OptIn(ExperimentalTestApi::class)
class KeybindingsSearchUiTest {
	/**
	 * Localized strings rendered by the keybindings page.
	 *
	 * @property String grab          Bound command title.
	 * @property String settings      Unbound command title.
	 * @property String editHeading   Heading of the Edit category card.
	 * @property String unbound       Unbound chip label.
	 * @property String record        Record button label.
	 * @property String pressShortcut Capture prompt label.
	 */
	private class PageLabels(
		val grab: String,
		val settings: String,
		val editHeading: String,
		val unbound: String,
		val record: String,
		val pressShortcut: String,
	)

	/**
	 * Mounts the keybindings page under a root that previews keys through [handleModalKeyLadder].
	 *
	 * @param ComposeUiTest        test        Running UI test.
	 * @param ShellOverlayState    overlays    Shell overlay state.
	 * @param KeyCaptureController keyCapture  Shared capture controller.
	 * @param Function             beforeMount Hook to modify settings before composition.
	 * @return PageLabels Resolved strings for node lookup.
	 */
	private fun mount(
		test: ComposeUiTest,
		overlays: ShellOverlayState,
		keyCapture: KeyCaptureController = KeyCaptureController(),
		beforeMount: (Settings) -> Unit = {},
	): PageLabels {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())
		val settings = Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), runBlocking { defaultSettingsJson() })
		beforeMount(settings)
		val registry = CommandRegistry()
		registry.registerAll(
			listOf(
				Command("test.grab", title = Res.string.cmd_mesh_grab, keymapCategory = KeymapCategory.Transform) {},
				Command("test.settings", title = Res.string.cmd_preferences, keymapCategory = KeymapCategory.Edit) {},
				Command("document.confirm", title = null) { argument -> (argument as? ConfirmRequest)?.let { request -> overlays.pendingConfirm = request } },
			),
		)
		val keymap = Keymap(mapOf(parseKeyChord("primary+KeyS")!! to "test.grab", parseKeyChord("F4")!! to "test.grab"))
		val rootFocus = FocusRequester()
		var labels: PageLabels? = null
		test.setContent {
			labels =
				PageLabels(
					grab = stringResource(Res.string.cmd_mesh_grab),
					settings = stringResource(Res.string.cmd_preferences),
					editHeading = stringResource(Res.string.settings_keybindings_category_edit),
					unbound = stringResource(Res.string.settings_keybindings_unbound),
					record = stringResource(Res.string.settings_keybindings_search_record),
					pressShortcut = stringResource(Res.string.settings_keybindings_press_shortcut),
				)
			UmamoTheme {
				CompositionLocalProvider(LocalSettings provides settings, LocalCommands provides registry, LocalKeymap provides keymap, LocalKeyCapture provides keyCapture) {
					Box(
						modifier =
							Modifier
								.fillMaxSize()
								.testTag("root")
								.focusRequester(rootFocus)
								.focusable()
								.onPreviewKeyEvent { event ->
									handleModalKeyLadder(event.toShellKeyStroke(), ShellModalState(overlays = overlays, keyCapture = keyCapture, commandRegistry = registry, keymap = keymap))
								},
					) {
						if (overlays.settingsVisible) {
							KeybindingsEditor(rememberPreferencesFolds())
						}

						overlays.pendingConfirm?.let {
							ConfirmDialog(
								message = "reassign?",
								onConfirm = { overlays.confirmPending() },
								onCancel = { overlays.cancelPending() },
								confirmLabel = "Reassign",
								cancelLabel = "Cancel",
							)
						}
					}
				}
			}
		}
		test.waitForIdle()
		rootFocus.requestFocus()
		test.waitForIdle()

		return checkNotNull(labels) { "the page composed" }
	}

	/**
	 * Presses Ctrl+S.
	 *
	 * @param ComposeUiTest test The running UI test.
	 */
	private fun pressControlS(test: ComposeUiTest) {
		test.onNodeWithTag("root").performKeyInput {
			keyDown(Key.CtrlLeft)
			keyDown(Key.S)
			keyUp(Key.S)
			keyUp(Key.CtrlLeft)
		}
		test.waitForIdle()
	}

	/** A typed query expands matching folded cards and hides non-matching rows. */
	@Test
	fun aQueryOpensAFoldedCardAndHidesTheRest() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val labels = mount(this, overlays) { settings -> PreferencesFolds(settings).toggle(keybindingFoldId(KeymapCategory.Transform)) }

			onNodeWithText(labels.grab, useUnmergedTree = true).assertDoesNotExist()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertExists()

			onNode(hasSetTextAction()).performTextInput("grab")
			waitForIdle()

			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertDoesNotExist()
			onNodeWithText(labels.editHeading, useUnmergedTree = true).assertDoesNotExist()

			onNode(hasSetTextAction()).performTextReplacement("")
			waitForIdle()

			onNodeWithText(labels.grab, useUnmergedTree = true).assertDoesNotExist()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertExists()
		}
	}

	/** A typed shortcut finds the command bound to it. */
	@Test
	fun aQueryMatchesAShownShortcut() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val labels = mount(this, overlays)

			onNode(hasSetTextAction()).performTextInput("ctrl+s")
			waitForIdle()

			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertDoesNotExist()
		}
	}

	/** Recording a chord filters to the bound command without closing Preferences. */
	@Test
	fun aRecordedChordNarrowsToTheCommandItRuns() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val keyCapture = KeyCaptureController()
			val labels = mount(this, overlays, keyCapture)

			onNodeWithContentDescription(labels.record, useUnmergedTree = true).performClick()
			waitForIdle()
			assertTrue(keyCapture.active, "the record button announces its capture to the ladder")

			pressControlS(this)

			assertFalse(keyCapture.active, "a recorded chord ends the capture")
			assertTrue(overlays.settingsVisible)
			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertDoesNotExist()
		}
	}

	/** A typed query matching a secondary chord shows the command with all of its chords. */
	@Test
	fun aQueryMatchesASecondChord() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val labels = mount(this, overlays)

			onNode(hasSetTextAction()).performTextInput("f4")
			waitForIdle()

			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertDoesNotExist()
			onNodeWithText(formatAccelerator(parseKeyChord("primary+KeyS")!!), useUnmergedTree = true).assertExists()
		}
	}

	/** Recording a secondary chord filters to the command with all of its chords shown. */
	@Test
	fun aRecordedSecondChordNarrowsToItsCommand() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val labels = mount(this, overlays)

			onNodeWithContentDescription(labels.record, useUnmergedTree = true).performClick()
			waitForIdle()
			onNodeWithTag("root").performKeyInput {
				keyDown(Key.F4)
				keyUp(Key.F4)
			}
			waitForIdle()

			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertDoesNotExist()
			// The search field displays F4 now; verify the first chord chip remains visible.
			onNodeWithText(formatAccelerator(parseKeyChord("primary+KeyS")!!), useUnmergedTree = true).assertExists()
		}
	}

	/** Clicking the recording overlay keeps capture armed instead of focusing the search field behind it. */
	@Test
	fun aClickOnTheRecordingCoverKeepsRecording() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val keyCapture = KeyCaptureController()
			val labels = mount(this, overlays, keyCapture)

			onNodeWithText(labels.pressShortcut, useUnmergedTree = true).assertDoesNotExist()
			onNodeWithContentDescription(labels.record, useUnmergedTree = true).performClick()
			waitForIdle()
			onNodeWithText(labels.pressShortcut, useUnmergedTree = true).assertExists()

			onNodeWithText(labels.pressShortcut, useUnmergedTree = true).performClick()
			waitForIdle()
			assertTrue(keyCapture.active, "a click on the cover leaves the recording armed")

			pressControlS(this)

			assertFalse(keyCapture.active)
			onNodeWithText(labels.pressShortcut, useUnmergedTree = true).assertDoesNotExist()
			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertDoesNotExist()
		}
	}

	/** Starting capture while the search field is focused steals focus without cancelling capture. */
	@Test
	fun aRecordingArmedFromTheFocusedFieldStillCaptures() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val keyCapture = KeyCaptureController()
			val labels = mount(this, overlays, keyCapture)

			onNode(hasSetTextAction()).performClick()
			waitForIdle()
			onNodeWithContentDescription(labels.record, useUnmergedTree = true).performClick()
			waitForIdle()
			assertTrue(keyCapture.active, "taking the keyboard from the field does not cancel the recording it was taken for")

			pressControlS(this)

			assertFalse(keyCapture.active)
			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertDoesNotExist()
		}
	}

	/** Escape cancels chord recording without closing Preferences. */
	@Test
	fun escapeWhileRecordingCancelsItAndLeavesPreferencesOpen() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val keyCapture = KeyCaptureController()
			val labels = mount(this, overlays, keyCapture)

			onNodeWithContentDescription(labels.record, useUnmergedTree = true).performClick()
			waitForIdle()
			onNodeWithTag("root").performKeyInput {
				keyDown(Key.Escape)
				keyUp(Key.Escape)
			}
			waitForIdle()

			assertFalse(keyCapture.active)
			assertTrue(overlays.settingsVisible, "Escape cancels the recording, not Preferences")
			onNodeWithText(labels.grab, useUnmergedTree = true).assertExists()
			onNodeWithText(labels.settings, useUnmergedTree = true).assertExists()
		}
	}

	/** Arming a row chip ends search recording so the next press rebinds the row. */
	@Test
	fun armingAChipEndsARecording() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val labels = mount(this, overlays)

			onNodeWithContentDescription(labels.record, useUnmergedTree = true).performClick()
			waitForIdle()
			onNodeWithText(labels.unbound, useUnmergedTree = true).performClick()
			waitForIdle()

			pressControlS(this)

			assertNotNull(overlays.pendingConfirm, "the chip took the press, and the grab command already holds it")
			onNodeWithText(labels.settings, useUnmergedTree = true).assertExists()
		}
	}
}