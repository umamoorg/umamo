package org.umamo.ui.settings

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.v2.runComposeUiTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.jetbrains.compose.resources.stringResource
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.KeyChord
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.addCommandBind
import org.umamo.ui.action.formatAccelerator
import org.umamo.ui.action.loadKeymap
import org.umamo.ui.action.parseKeyChord
import org.umamo.ui.action.rememberLiveKeymap
import org.umamo.ui.kit.dialog.ConfirmDialog
import org.umamo.ui.kit.textentry.KeyCaptureController
import org.umamo.ui.kit.textentry.LocalKeyCapture
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_mesh_grab
import org.umamo.ui.resources.cmd_preferences
import org.umamo.ui.resources.settings_keybindings_add
import org.umamo.ui.resources.settings_keybindings_move_up
import org.umamo.ui.resources.settings_keybindings_press_shortcut
import org.umamo.ui.resources.settings_keybindings_remove
import org.umamo.ui.resources.settings_keybindings_unbound
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.workspace.ConfirmRequest
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.shell.ShellModalState
import org.umamo.ui.workspace.shell.handleModalKeyLadder
import org.umamo.ui.workspace.shell.toShellKeyStroke
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Verifies keybinding capture, reassignment, addition, removal, and reordering under the modal key ladder. */
@OptIn(ExperimentalTestApi::class)
class KeybindingReassignKeysTest {
	private val defaultJson = """{"input":{"keybinding":{"preset":"default","overrides":{}}}}"""

	/** Localized label for an unbound command chip. */
	private var unboundLabel = ""

	/** Localized label for an armed capture chip. */
	private var pressShortcutLabel = ""

	/** Localized label for the add button. */
	private var addLabel = ""

	/** Localized label for the remove button. */
	private var removeLabel = ""

	/** Localized label for the Move Up button. */
	private var moveUpLabel = ""

	/**
	 * Parses a valid chord spec.
	 *
	 * @param String spec Chord spec string.
	 * @return KeyChord Parsed chord.
	 */
	private fun chord(spec: String): KeyChord = checkNotNull(parseKeyChord(spec)) { "spec $spec parses" }

	/**
	 * Mounts the keybindings editor under a root that previews keys through [handleModalKeyLadder].
	 * The bound command starts with Ctrl+S and the other starts unbound.
	 *
	 * @param ComposeUiTest     test     Running UI test.
	 * @param ShellOverlayState overlays Shell overlay state.
	 * @param MutableList       strokes  Recorded key strokes for failure messages.
	 * @return Settings Settings instance updated by the editor.
	 */
	private fun mount(test: ComposeUiTest, overlays: ShellOverlayState, strokes: MutableList<String>): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())
		val settings = Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), defaultJson)
		val registry = CommandRegistry()
		registry.registerAll(
			listOf(
				Command("test.bound", title = Res.string.cmd_mesh_grab) {},
				Command("test.unbound", title = Res.string.cmd_preferences) {},
				Command("document.confirm", title = null) { argument -> (argument as? ConfirmRequest)?.let { request -> overlays.pendingConfirm = request } },
			),
		)
		addCommandBind(settings, "test.bound", chord("primary+KeyS"))
		val rootFocus = FocusRequester()
		// Shared controller between the modal ladder and editor, matching the shell.
		val keyCapture = KeyCaptureController()
		test.setContent {
			unboundLabel = stringResource(Res.string.settings_keybindings_unbound)
			pressShortcutLabel = stringResource(Res.string.settings_keybindings_press_shortcut)
			addLabel = stringResource(Res.string.settings_keybindings_add)
			removeLabel = stringResource(Res.string.settings_keybindings_remove)
			moveUpLabel = stringResource(Res.string.settings_keybindings_move_up)
			val keymap by rememberLiveKeymap(settings)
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
									val stroke = event.toShellKeyStroke()
									strokes += "${stroke.key} down=${stroke.isDown} confirm=${overlays.pendingConfirm != null}"
									handleModalKeyLadder(stroke, ShellModalState(overlays = overlays, keyCapture = keyCapture, commandRegistry = registry, keymap = keymap))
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

		return settings
	}

	/**
	 * Arms the unbound command's chip and presses Ctrl+S to trigger the reassign prompt.
	 *
	 * @param ComposeUiTest     test     Running UI test.
	 * @param ShellOverlayState overlays Shell overlay state.
	 * @param List              strokes  Recorded key strokes for failure messages.
	 */
	private fun raiseTheReassignPrompt(test: ComposeUiTest, overlays: ShellOverlayState, strokes: List<String>) {
		test.onNodeWithText(unboundLabel).performClick()
		test.waitForIdle()
		test.onNodeWithTag("root").performKeyInput {
			keyDown(Key.CtrlLeft)
			keyDown(Key.S)
			keyUp(Key.S)
			keyUp(Key.CtrlLeft)
		}
		test.waitForIdle()
		assertNotNull(overlays.pendingConfirm, "the taken chord raises the reassign prompt; strokes: $strokes")
	}

	/** Enter confirms reassignment and keeps Preferences open; the page's key sink retains focus after capture ends. */
	@Test
	fun enterOnTheReassignPromptReassignsAndLeavesPreferencesOpen() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val strokes = mutableListOf<String>()
			val settings = mount(this, overlays, strokes)
			raiseTheReassignPrompt(this, overlays, strokes)

			onNodeWithTag("root").performKeyInput {
				keyDown(Key.Enter)
				keyUp(Key.Enter)
			}
			waitForIdle()

			assertNull(overlays.pendingConfirm, "Enter answers the prompt; strokes: $strokes")
			assertTrue(overlays.settingsVisible, "and Preferences stays open; strokes: $strokes")
			assertEquals("test.unbound", loadKeymap(settings).commandFor(parseKeyChord("primary+KeyS")!!), "with the chord reassigned")
		}
	}

	/** Escape cancels the reassign prompt before closing the underlying Preferences overlay. */
	@Test
	fun escapeOnTheReassignPromptCancelsItAndLeavesPreferencesOpen() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val strokes = mutableListOf<String>()
			val settings = mount(this, overlays, strokes)
			raiseTheReassignPrompt(this, overlays, strokes)

			onNodeWithTag("root").performKeyInput {
				keyDown(Key.Escape)
				keyUp(Key.Escape)
			}
			waitForIdle()

			assertNull(overlays.pendingConfirm, "Escape cancels the prompt; strokes: $strokes")
			assertTrue(overlays.settingsVisible, "and Preferences stays open; strokes: $strokes")
			assertNotEquals("test.unbound", loadKeymap(settings).commandFor(parseKeyChord("primary+KeyS")!!), "with nothing rebound: no override was written")
		}
	}

	/** Escape cancels an active capture before the modal ladder closes Preferences. */
	@Test
	fun escapeWhileCapturingCancelsTheCaptureAndLeavesPreferencesOpen() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val strokes = mutableListOf<String>()
			mount(this, overlays, strokes)

			onNodeWithText(unboundLabel).performClick()
			waitForIdle()
			onNodeWithText(pressShortcutLabel).assertExists()
			onNodeWithTag("root").performKeyInput {
				keyDown(Key.Escape)
				keyUp(Key.Escape)
			}
			waitForIdle()

			assertTrue(overlays.settingsVisible, "Escape cancels the capture, not Preferences; strokes: $strokes")
			onNodeWithText(unboundLabel).assertExists()
			onNodeWithText(pressShortcutLabel).assertDoesNotExist()

			// After capture ends, Escape closes the overlay again.
			onNodeWithTag("root").performKeyInput {
				keyDown(Key.Escape)
				keyUp(Key.Escape)
			}
			waitForIdle()
			assertFalse(overlays.settingsVisible, "a second Escape closes Preferences; strokes: $strokes")
		}
	}

	/** Clicking the search field disarms an active capture so Escape returns to closing Preferences. */
	@Test
	fun aClickIntoTheSearchFieldDisarmsAChip() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val strokes = mutableListOf<String>()
			mount(this, overlays, strokes)

			onNodeWithText(unboundLabel).performClick()
			waitForIdle()
			onNodeWithText(pressShortcutLabel).assertExists()

			onNode(hasSetTextAction()).performClick()
			waitForIdle()

			onNodeWithText(pressShortcutLabel).assertDoesNotExist()
			onNodeWithText(unboundLabel).assertExists()

			// After capture ends, Escape closes the overlay again.
			onNodeWithTag("root").performKeyInput {
				keyDown(Key.Escape)
				keyUp(Key.Escape)
			}
			waitForIdle()
			assertFalse(overlays.settingsVisible, "Escape closes Preferences; strokes: $strokes")
		}
	}

	/**
	 * Presses and releases a single unmodified key.
	 *
	 * @param ComposeUiTest test Running UI test.
	 * @param Key           key  Key to press.
	 */
	private fun press(test: ComposeUiTest, key: Key) {
		test.onNodeWithTag("root").performKeyInput {
			keyDown(key)
			keyUp(key)
		}
		test.waitForIdle()
	}

	/**
	 * Clicks the bound command's add button (the first enabled add button).
	 *
	 * @param ComposeUiTest test Running UI test.
	 */
	private fun clickAdd(test: ComposeUiTest) {
		test.onAllNodes(hasContentDescription(addLabel) and isEnabled(), useUnmergedTree = true)[0].performClick()
		test.waitForIdle()
	}

	/** The add button appends a new armed chip to the command. */
	@Test
	fun theAddButtonGivesACommandAnotherChord() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val settings = mount(this, overlays, mutableListOf())

			clickAdd(this)
			onNodeWithText(pressShortcutLabel, useUnmergedTree = true).assertExists()
			press(this, Key.F5)

			assertEquals(listOf(chord("primary+KeyS"), chord("F5")), loadKeymap(settings).chordsFor("test.bound"))
			onNodeWithText(formatAccelerator(chord("primary+KeyS")), useUnmergedTree = true).assertExists()
			onNodeWithText(formatAccelerator(chord("F5")), useUnmergedTree = true).assertExists()
			onNodeWithText(pressShortcutLabel, useUnmergedTree = true).assertDoesNotExist()
		}
	}

	/** Replacing a command's first chord preserves its position in the list. */
	@Test
	fun replacingTheFirstChordKeepsItsPlace() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val settings = mount(this, overlays, mutableListOf())
			clickAdd(this)
			press(this, Key.F5)

			onNodeWithText(formatAccelerator(chord("primary+KeyS")), useUnmergedTree = true).performClick()
			waitForIdle()
			press(this, Key.F6)

			assertEquals(listOf(chord("F6"), chord("F5")), loadKeymap(settings).chordsFor("test.bound"))
		}
	}

	/** Removing one chord leaves the command's other chords intact. */
	@Test
	fun removingOneChordLeavesTheOther() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val settings = mount(this, overlays, mutableListOf())
			clickAdd(this)
			press(this, Key.F5)

			// Bound command rows appear first; the unbound command's remove button is disabled.
			onAllNodes(hasContentDescription(removeLabel) and isEnabled(), useUnmergedTree = true)[0].performClick()
			waitForIdle()

			assertEquals(listOf(chord("F5")), loadKeymap(settings).chordsFor("test.bound"))
			onNodeWithText(formatAccelerator(chord("primary+KeyS")), useUnmergedTree = true).assertDoesNotExist()
			onNodeWithText(formatAccelerator(chord("F5")), useUnmergedTree = true).assertExists()
		}
	}

	/** Escape removes an armed add row without closing Preferences or modifying existing chords. */
	@Test
	fun escapeOnAnArmedAddRemovesItsRowAndLeavesPreferencesOpen() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val strokes = mutableListOf<String>()
			val settings = mount(this, overlays, strokes)

			clickAdd(this)
			onNodeWithText(pressShortcutLabel, useUnmergedTree = true).assertExists()
			press(this, Key.Escape)

			assertTrue(overlays.settingsVisible, "Escape cancels the add, not Preferences; strokes: $strokes")
			onNodeWithText(pressShortcutLabel, useUnmergedTree = true).assertDoesNotExist()
			assertEquals(listOf(chord("primary+KeyS")), loadKeymap(settings).chordsFor("test.bound"))
		}
	}

	/**
	 * Adding a chord already held by another command raises the reassign prompt, and Enter confirms it
	 * even though the armed row leaves composition.
	 */
	@Test
	fun anAddOntoATakenChordRaisesThePromptAndEnterMovesIt() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val strokes = mutableListOf<String>()
			val settings = mount(this, overlays, strokes)
			onNodeWithText(unboundLabel).performClick()
			waitForIdle()
			press(this, Key.F7)
			assertEquals(listOf(chord("F7")), loadKeymap(settings).chordsFor("test.unbound"), "fixture: the other command holds F7")

			clickAdd(this)
			press(this, Key.F7)
			assertNotNull(overlays.pendingConfirm, "the taken chord raises the reassign prompt; strokes: $strokes")
			press(this, Key.Enter)

			assertNull(overlays.pendingConfirm, "Enter answers the prompt; strokes: $strokes")
			assertTrue(overlays.settingsVisible, "and Preferences stays open; strokes: $strokes")
			val keymap = loadKeymap(settings)
			assertEquals(listOf(chord("primary+KeyS"), chord("F7")), keymap.chordsFor("test.bound"))
			assertEquals(emptyList(), keymap.chordsFor("test.unbound"))
			onAllNodesWithText(unboundLabel, useUnmergedTree = true).fetchSemanticsNodes().let { nodes -> assertEquals(1, nodes.size, "the other command reads Unbound again") }
		}
	}

	/** Move Up on a secondary chord swaps it with the preceding chord; only rows after the first display it. */
	@Test
	fun moveUpSwapsTheTwoChords() {
		runComposeUiTest {
			val overlays = ShellOverlayState().apply { settingsVisible = true }
			val settings = mount(this, overlays, mutableListOf())
			onAllNodes(hasContentDescription(moveUpLabel), useUnmergedTree = true).assertCountEquals(0)
			clickAdd(this)
			press(this, Key.F5)

			onAllNodes(hasContentDescription(moveUpLabel), useUnmergedTree = true).assertCountEquals(1)
			onNode(hasContentDescription(moveUpLabel), useUnmergedTree = true).performClick()
			waitForIdle()

			assertEquals(listOf(chord("F5"), chord("primary+KeyS")), loadKeymap(settings).chordsFor("test.bound"))
			val firstTop = onNodeWithText(formatAccelerator(chord("F5")), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
			val secondTop = onNodeWithText(formatAccelerator(chord("primary+KeyS")), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
			assertTrue(firstTop < secondTop, "F5 now stands above Ctrl+S")
		}
	}
}