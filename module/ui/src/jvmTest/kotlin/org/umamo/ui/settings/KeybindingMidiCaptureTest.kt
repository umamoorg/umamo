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
import dev.atsushieno.ktmidi.MidiAccess
import dev.atsushieno.ktmidi.MidiInput
import dev.atsushieno.ktmidi.MidiOutput
import dev.atsushieno.ktmidi.MidiPortConnectionState
import dev.atsushieno.ktmidi.MidiPortDetails
import dev.atsushieno.ktmidi.OnMidiReceivedEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import org.umamo.ui.input.midi.MidiInputService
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

/**
 * The keybindings page binds a MIDI control the way it binds a key: arm a chip, then press the button or move the
 * knob.
 */
@OptIn(ExperimentalTestApi::class)
class KeybindingMidiCaptureTest {
	private val defaultJson = """{"input":{"keybinding":{"preset":"default","overrides":{},"midi":{}}}}"""
	private val pad = MidiControl.Note(channel = 9, number = 36)
	private val overlays = ShellOverlayState().apply { settingsVisible = true }
	private val port = FakeInput()
	private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private val midiInput = MidiInputService(accessFactory = { OnePortAccess(port) }, scope = serviceScope)

	/** What an unbound command's chip reads, as the running locale renders it. */
	private var unboundLabel = ""

	/** What an armed chip reads, as the running locale renders it. */
	private var pressShortcutLabel = ""

	/** What an armed controller slot's chip reads, as the running locale renders it. */
	private var moveControlLabel = ""

	/** The controller slot's chip before a capture: CC 1 on channel 1, as the running locale names it. */
	private var slotChipLabel = ""

	/** The Absolute mode's name, as the running locale renders it. */
	private var absoluteLabel = ""

	/** The two's complement mode's name, as the running locale renders it. */
	private var twosComplementLabel = ""

	/** The one port the fake platform lists, which the test plays a controller through. */
	private class FakeInput : MidiInput {
		@Volatile
		var listener: OnMidiReceivedEventListener? = null

		override val details: MidiPortDetails =
			object : MidiPortDetails {
				override val id: String = "pad"
				override val name: String = "Pad"
				override val manufacturer: String? = null
				override val version: String? = null
				override val midiTransportProtocol: Int = 1
			}

		override val connectionState: MidiPortConnectionState = MidiPortConnectionState.OPEN

		override fun setMessageReceivedListener(listener: OnMidiReceivedEventListener) {
			this.listener = listener
		}

		override fun close() {}

		/**
		 * Delivers bytes as the controller sending them.
		 *
		 * @param Int bytes The bytes, each 0 to 255.
		 */
		fun send(vararg bytes: Int) {
			val data = ByteArray(bytes.size) { byteIndex -> bytes[byteIndex].toByte() }
			listener?.onEventReceived(data, 0, data.size, 0)
		}
	}

	/**
	 * A platform with the one port.
	 *
	 * @property FakeInput port The port.
	 */
	private class OnePortAccess(private val port: FakeInput) : MidiAccess() {
		override val name: String = "fake"

		override val inputs: Iterable<MidiPortDetails>
			get() = listOf(port.details)

		override val outputs: Iterable<MidiPortDetails>
			get() = emptyList()

		override suspend fun openInput(portId: String): MidiInput = port

		override suspend fun openOutput(portId: String): MidiOutput = throw UnsupportedOperationException()
	}

	/**
	 * Mounts the editor inside Preferences with MIDI input listening to the fake port.  The bound command starts with
	 * Ctrl+S, and the controller slot with CC 1, so the unbound one's is the page's only "Unbound" chip.
	 *
	 * @param ComposeUiTest test The running UI test.
	 * @return Settings The settings the editor writes its binds into.
	 */
	private fun mount(test: ComposeUiTest): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())
		val settings = Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath()), defaultJson)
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
		midiInput.configure(enabled = true, disabledPorts = emptySet())
		val deadline = System.currentTimeMillis() + 5_000

		while (port.listener == null && System.currentTimeMillis() < deadline) {
			Thread.sleep(10)
		}

		checkNotNull(port.listener) { "the fake port opens" }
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
					LocalMidiInput provides midiInput,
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
	 * Runs a test against the mounted editor and stops the MIDI input after it.
	 *
	 * @param Function body The test, given the settings the editor writes into.
	 */
	private fun withEditor(body: ComposeUiTest.(Settings) -> Unit) {
		try {
			runComposeUiTest { body(mount(this)) }
		} finally {
			midiInput.close()
			serviceScope.cancel()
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

	/** A controller resting below its middle is no press, so the capture waits for one that is. */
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

	/** A chord's chip armed, then a pad the command already holds pressed, leaves both binds as they were. */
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

	/** A slot's chip asks for a knob or slider, waits through a key and a pad, and takes the first knob moved. */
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

	/**
	 * A slot's knob chip carries the mode the knob reports in, and a pick is stored on the knob.  A pitch bend has no
	 * mode to pick, and a command run by a press has no column at all.
	 */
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

	/** A knob marked relative has no up or down, so a button bind's capture passes over it and takes the pad after. */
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