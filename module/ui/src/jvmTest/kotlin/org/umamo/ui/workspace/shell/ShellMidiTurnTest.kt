package org.umamo.ui.workspace.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.EditorSession
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.Keymap
import org.umamo.ui.defaultSettingsJson
import org.umamo.ui.input.midi.LocalMidiInput
import org.umamo.ui.input.midi.MidiControl
import org.umamo.ui.input.midi.OnePortMidi
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalLiveParams
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LiveParamsAdapter
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.MirrorSessionIntoLiveParams
import org.umamo.ui.viewport.bundledBrushSettings
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Verifies undo and pointer-press commit behavior for an in-progress MIDI knob turn. */
@OptIn(ExperimentalTestApi::class)
class ShellMidiTurnTest {
	private val session: EditorSession = latticeRigSession().also { session -> session.setControllerSlot(LATTICE_RIG_PARAMETER, 1) }
	private val restValue = session.model.value.parameters.first { parameter -> parameter.id == LATTICE_RIG_PARAMETER }.default
	private val topValue = session.model.value.parameters.first { parameter -> parameter.id == LATTICE_RIG_PARAMETER }.max
	private val liveParams = LiveParams(session.pose.value)
	private val registry = CommandRegistry()

	/** Value committed in the session. */
	private val committedValue: Float get() = session.pose.value[LATTICE_RIG_PARAMETER] ?: restValue

	/** Value currently shown in the viewport. */
	private val shownValue: Float get() = liveParams.values[LATTICE_RIG_PARAMETER] ?: restValue

	/**
	 * Mounts the shell with CC 21 mapped to slot 1, sends a turn to max, and runs [body] before commit settles.
	 *
	 * @param Function body Test body.
	 */
	private fun withATurnUnderWay(body: ComposeUiTest.() -> Unit) =
		OnePortMidi().use { midi ->
			runComposeUiTest {
				val fileSystem = FakeFileSystem()
				fileSystem.createDirectories("/config".toPath())
				val settings = Settings.load(OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()), runBlocking { defaultSettingsJson() })
				val handle = LiveParamsAdapter(liveParams, session)
				midi.listen()
				setContent {
					CompositionLocalProvider(
						LocalSettings provides settings,
						LocalBrushSettings provides bundledBrushSettings(),
						LocalEditorSession provides session,
						LocalPuppet provides session.model.value,
						LocalLiveParams provides handle,
						LocalMidiInput provides midi.service,
					) {
						MirrorSessionIntoLiveParams(liveParams, session)
						EditorShell(
							commandRegistry = registry,
							keymap = Keymap(emptyMap(), mapOf(MidiControl.ControlChange(channel = 0, number = 21) to "controller.slot.1")),
						)
					}
				}
				waitForIdle()
				mainClock.autoAdvance = false
				midi.send(0xB0, 21, 127)
				mainClock.advanceTimeByFrame()

				assertNotEquals(restValue, topValue, "fixture: the turn has somewhere to go")
				assertEquals(topValue, shownValue, "fixture: the turn is previewed")
				assertEquals(restValue, committedValue, "fixture: and not committed yet")

				body()
			}
		}

	@Test
	fun undoTakesBackTheTurnAndTheViewportShowsIt() =
		withATurnUnderWay {
			runOnUiThread { registry.invoke("edit.undo") }
			mainClock.advanceTimeByFrame()

			assertEquals(restValue, committedValue)
			assertEquals(restValue, shownValue)
			assertEquals(true, session.canRedo.value, "the turn is a step like any other")
		}

	/** A pointer press commits the pending MIDI turn before downstream pointer handlers run. */
	@Test
	fun aPointerPressCommitsTheTurn() =
		withATurnUnderWay {
			onRoot().performMouseInput {
				moveTo(center)
				press()
			}

			assertEquals(topValue, committedValue)

			onRoot().performMouseInput { release() }
		}
}