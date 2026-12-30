package org.umamo.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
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
import org.umamo.ui.action.CommandInput
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.addCommandBind
import org.umamo.ui.action.addMidiBind
import org.umamo.ui.action.formatAccelerator
import org.umamo.ui.action.loadKeymap
import org.umamo.ui.action.parseKeyChord
import org.umamo.ui.action.rememberLiveKeymap
import org.umamo.ui.input.midi.LocalMidiInput
import org.umamo.ui.input.midi.MidiControl
import org.umamo.ui.input.midi.MidiEncoding
import org.umamo.ui.input.midi.OnePortMidi
import org.umamo.ui.input.midi.midiEncodingsOf
import org.umamo.ui.input.midi.setMidiEncoding
import org.umamo.ui.kit.textentry.KeyCaptureController
import org.umamo.ui.kit.textentry.LocalKeyCapture
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_controller_slot
import org.umamo.ui.resources.cmd_mesh_grab
import org.umamo.ui.resources.cmd_preferences
import org.umamo.ui.resources.midi_control_cc
import org.umamo.ui.resources.midi_encoding_absolute
import org.umamo.ui.resources.midi_encoding_twos_complement
import org.umamo.ui.resources.settings_keybindings_move_control
import org.umamo.ui.resources.settings_keybindings_press_shortcut
import org.umamo.ui.resources.settings_keybindings_unbound
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.workspace.ConfirmRequest
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.commands.registerAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Verifies MIDI control binding and encoding selection in the keybindings editor. */
@OptIn(ExperimentalTestApi::class)
class KeybindingMidiCaptureTest {
	private val defaultJson = """{"input":{"keybinding":{"preset":"default","overrides":{},"midi":{}}}}"""
	private val pad = MidiControl.Note(channel = 9, number = 36)
	private val overlays = ShellOverlayState().apply { settingsVisible = true }
	private val port = OnePortMidi()

	/** Localized label for an unbound command chip. */
	private var unboundLabel = ""

	/** Localized label for an armed capture chip. */
	private var pressShortcutLabel = ""

	/** Localized label for an armed controller slot chip. */
	private var moveControlLabel = ""

	/** Localized label for the controller slot chip before capture (CC 1, channel 1). */
	private var slotChipLabel = ""

	/** Localized label for Absolute MIDI encoding. */
	private var absoluteLabel = ""

	/** Localized label for Two's Complement MIDI encoding. */
	private var twosComplementLabel = ""

	/**
	 * Mounts the keybindings editor wired to the fake MIDI port.
	 * The bound command starts with Ctrl+S and the controller slot with CC 1, leaving one Unbound chip.
	 *
	 * @param ComposeUiTest test Running UI test.
	 * @return Settings Settings instance updated by the editor.
	 */
	private fun mount(test: ComposeUiTest): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())
		val settings = Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), defaultJson)
		val registry = CommandRegistry()
		registry.registerAll(
			listOf(
				Command("test.bound", title = Res.string.cmd_mesh_grab) {},
				Command("test.unbound", title = Res.string.cmd_preferences) {},
				Command("test.slot", title = Res.string.cmd_controller_slot, labelArguments = listOf(1), needsArgument = true, input = CommandInput.Value) {},
				Command("document.confirm", title = null) { argument -> (argument as? ConfirmRequest)?.let { request -> overlays.pendingConfirm = request } },
			),
		)
		addCommandBind(settings, "test.bound", checkNotNull(parseKeyChord("primary+KeyS")))
		addMidiBind(settings, "test.slot", MidiControl.ControlChange(channel = 0, number = 1))
		port.listen()
		test.setContent {
			unboundLabel = stringResource(Res.string.settings_keybindings_unbound)
			pressShortcutLabel = stringResource(Res.string.settings_keybindings_press_shortcut)
			moveControlLabel = stringResource(Res.string.settings_keybindings_move_control)
			slotChipLabel = stringResource(Res.string.midi_control_cc, 1, 1)
			absoluteLabel = stringResource(Res.string.midi_encoding_absolute)
			twosComplementLabel = stringResource(Res.string.midi_encoding_twos_complement)
			val keymap by rememberLiveKeymap(settings)
			UmamoTheme {
				CompositionLocalProvider(
					LocalSettings provides settings,
					LocalCommands provides registry,
					LocalKeymap provides keymap,
					LocalKeyCapture provides KeyCaptureController(),
					LocalMidiInput provides port.service,
				) {
					Box(modifier = Modifier.fillMaxSize().testTag("root")) {
						KeybindingsEditor(rememberPreferencesFolds())
					}
				}
			}
		}
		test.waitForIdle()

		return settings
	}

	/**
	 * Runs [body] against the mounted editor and closes the MIDI port afterwards.
	 *
	 * @param Function body Test body receiving the editor settings.
	 */
	private fun withEditor(body: ComposeUiTest.(Settings) -> Unit) {
		try {
			runComposeUiTest { body(mount(this)) }
		} finally {
			port.close()
		}
	}

	@Test
	fun aPadPressedWhileAChipIsArmedIsBoundToItsCommand() =
		withEditor { settings ->
			onNodeWithText(unboundLabel).performClick()
			waitForIdle()
			port.send(0x99, 36, 100)
			waitUntil(timeoutMillis = 5_000) { loadKeymap(settings).commandForMidi(pad) != null }
			waitForIdle()

			assertEquals("test.unbound", loadKeymap(settings).commandForMidi(pad))
			onNodeWithText(pressShortcutLabel).assertDoesNotExist()
		}

	/** Control values below the midpoint do not complete capture. */
	@Test
	fun aControllerBelowItsMiddleLeavesTheCaptureArmed() =
		withEditor { settings ->
			onNodeWithText(unboundLabel).performClick()
			waitForIdle()
			port.send(0xB0, 21, 10)
			waitForIdle()

			onNodeWithText(pressShortcutLabel).assertExists()

			port.send(0xB0, 21, 100)
			waitUntil(timeoutMillis = 5_000) { loadKeymap(settings).commandForMidi(MidiControl.ControlChange(channel = 0, number = 21)) != null }
		}

	@Test
	fun aPadAnotherCommandHoldsRaisesTheReassignPrompt() =
		withEditor { settings ->
			addMidiBind(settings, "test.bound", pad)
			waitForIdle()
			onNodeWithText(unboundLabel).performClick()
			waitForIdle()
			port.send(0x99, 36, 100)
			waitUntil(timeoutMillis = 5_000) { overlays.pendingConfirm != null }

			assertEquals("test.bound", loadKeymap(settings).commandForMidi(pad), "nothing moves until the prompt is answered")
		}

	@Test
	fun aPadPressedWithNothingArmedBindsNothing() =
		withEditor { settings ->
			port.send(0x99, 36, 100)
			waitForIdle()

			assertNull(loadKeymap(settings).commandForMidi(pad))
		}

	/** Pressing a pad already bound to the command while rebinding its chord leaves both binds unchanged. */
	@Test
	fun aPadTheCommandHoldsPressedOverItsChordChangesNothing() =
		withEditor { settings ->
			addMidiBind(settings, "test.bound", pad)
			waitForIdle()
			onNodeWithText(formatAccelerator(checkNotNull(parseKeyChord("primary+KeyS"))), useUnmergedTree = true).performClick()
			waitForIdle()
			port.send(0x99, 36, 100)
			waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(pressShortcutLabel).fetchSemanticsNodes().isEmpty() }

			val keymap = loadKeymap(settings)

			assertEquals("test.bound", keymap.commandFor(checkNotNull(parseKeyChord("primary+KeyS"))), "the chord stays")
			assertEquals("test.bound", keymap.commandForMidi(pad), "and so does the pad")
		}

	/** A controller slot ignores keys and notes and binds the first CC control moved. */
	@Test
	fun aSlotsChipBindsOnlyAKnobOrSlider() =
		withEditor { settings ->
			val knob = MidiControl.ControlChange(channel = 0, number = 21)
			onNodeWithText(slotChipLabel, useUnmergedTree = true).performClick()
			waitForIdle()
			onNodeWithText(moveControlLabel).assertExists()
			onNodeWithTag("root").performKeyInput {
				keyDown(Key.G)
				keyUp(Key.G)
			}
			port.send(0x99, 36, 100)
			waitForIdle()

			onNodeWithText(moveControlLabel).assertExists()
			assertEquals(emptyList(), loadKeymap(settings).chordsFor("test.slot"), "a key drives no value")
			assertNull(loadKeymap(settings).commandForMidi(pad), "nor does a pad")

			port.send(0xB0, 21, 10)
			waitUntil(timeoutMillis = 5_000) { loadKeymap(settings).commandForMidi(knob) != null }

			assertEquals(listOf(knob), loadKeymap(settings).midiControlsFor("test.slot"), "in the place of the control it replaced")
		}

	/** Selecting a knob encoding stores it for that control; pitch bend has no encoding selector. */
	@Test
	fun aSlotsKnobPicksItsEncoding() =
		withEditor { settings ->
			addMidiBind(settings, "test.slot", MidiControl.PitchBend(channel = 0))
			waitForIdle()

			assertEquals(1, onAllNodesWithText(absoluteLabel, useUnmergedTree = true).fetchSemanticsNodes().size, "one dropdown, beside the knob's chip")

			onNodeWithText(absoluteLabel, useUnmergedTree = true).performClick()
			waitForIdle()
			onNodeWithText(twosComplementLabel, useUnmergedTree = true).performClick()
			waitForIdle()

			assertEquals(mapOf<MidiControl, MidiEncoding>(MidiControl.ControlChange(channel = 0, number = 1) to MidiEncoding.TwosComplement), midiEncodingsOf(settings))
			onNodeWithText(twosComplementLabel, useUnmergedTree = true).assertExists()
		}

	/** Button capture skips controls marked as relative encoders. */
	@Test
	fun aButtonCapturePassesOverARelativeKnob() =
		withEditor { settings ->
			val encoder = MidiControl.ControlChange(channel = 0, number = 21)
			setMidiEncoding(settings, encoder, MidiEncoding.TwosComplement)
			waitForIdle()
			onNodeWithText(unboundLabel).performClick()
			waitForIdle()
			port.send(0xB0, 21, 127)
			waitForIdle()

			onNodeWithText(pressShortcutLabel).assertExists()

			port.send(0x99, 36, 100)
			waitUntil(timeoutMillis = 5_000) { loadKeymap(settings).commandForMidi(pad) != null }

			assertNull(loadKeymap(settings).commandForMidi(encoder), "the encoder was passed over")
		}
}