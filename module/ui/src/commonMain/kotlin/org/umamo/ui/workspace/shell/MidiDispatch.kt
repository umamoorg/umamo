package org.umamo.ui.workspace.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.umamo.ui.action.CommandInput
import org.umamo.ui.action.ControllerInput
import org.umamo.ui.input.midi.LocalMidiInput
import org.umamo.ui.input.midi.MidiControl
import org.umamo.ui.input.midi.MidiControlSettings
import org.umamo.ui.input.midi.MidiEvent
import org.umamo.ui.input.midi.MidiPresses
import org.umamo.ui.input.midi.clicksOf
import org.umamo.ui.input.midi.isContinuous
import org.umamo.ui.input.midi.rememberMidiControlSettings
import kotlin.time.Duration.Companion.milliseconds

/**
 * How long a control driving a command rests, with no message, before its gesture is over.  A knob sends no release,
 * so the quiet is the release: long enough to span the gaps in a slow turn, short enough that a turn is committed
 * before the hand moves on.
 */
internal val CONTROLLER_REST_DELAY = 300.milliseconds

/**
 * Runs what each MIDI event drives, as a key press runs its chord's: Through the registry, and only while no modal
 * holds input ([shellHoldsInput]).  The command finds its area from the pointer, as a key's does.
 *
 * @param Function modalState Reads everything the precedence consults, afresh for each event.
 */
@Composable
internal fun MidiCommandDispatch(modalState: () -> ShellModalState) {
	val midiInput = LocalMidiInput.current ?: return
	val currentModalState by rememberUpdatedState(modalState)
	val controlSettings by rememberMidiControlSettings()

	LaunchedEffect(midiInput) {
		val dispatch = MidiDispatch(this, { currentModalState() }, { controlSettings })

		midiInput.events.collect { event -> dispatch.dispatch(event) }
	}
}

/**
 * The shell's reading of one stream of MIDI events.  A control bound to a command that runs on a press runs it at each
 * press ([MidiPresses]).  A continuous control bound to a command a control drives ([CommandInput.Value]) runs it with
 * every position it reports, or every turn for a knob marked as a relative encoder, then once with
 * [ControllerInput.End] after it has rested for [CONTROLLER_REST_DELAY].  A relative knob has no up or down, so it
 * never presses.
 *
 * @param CoroutineScope scope           Where the rest timers run: the caller's scope, so they stop with it.
 * @param Function       modalState      Reads everything the precedence consults, with the keymap and the registry.
 * @param Function       controlSettings Reads how each control reports itself and how far an encoder's click moves.
 */
internal class MidiDispatch(
	private val scope: CoroutineScope,
	private val modalState: () -> ShellModalState,
	private val controlSettings: () -> MidiControlSettings,
) {
	private val presses = MidiPresses()

	/** The pending rest of each command a control is driving, restarted by each move. */
	private val restTimers = HashMap<String, Job>()

	/**
	 * Runs what [event] drives, if anything.
	 *
	 * @param MidiEvent event The next event of the stream.
	 * @return Boolean True when a bound command ran.
	 */
	fun dispatch(event: MidiEvent): Boolean {
		val controls = controlSettings()
		val clicks = (event.control as? MidiControl.ControlChange)?.let { control -> controls.encodingOf(control).clicksOf(event.value) }
		// Every other event passes through the press reader, so it follows each controller even while nothing runs.
		val pressed = clicks == null && presses.isPress(event)
		val state = modalState()
		val commandId = state.keymap.commandForMidi(event.control) ?: return false
		val command = state.commandRegistry[commandId] ?: return false

		if (shellHoldsInput(state)) {
			return false
		}

		return when (command.input) {
			CommandInput.Press -> {
				pressed && state.commandRegistry.invoke(commandId)
			}

			CommandInput.Value -> {
				when {
					clicks != null -> clicks != 0 && drive(commandId, ControllerInput.Nudge(clicks * controls.stepFraction))
					else -> event.control.isContinuous && drive(commandId, ControllerInput.Move(event.position))
				}
			}
		}
	}

	/**
	 * Drives [commandId] with one move or turn and restarts its rest.
	 *
	 * @param String          commandId The command the control drives.
	 * @param ControllerInput input     Where the control stands, or how far it turned.
	 * @return Boolean True when the command ran.
	 */
	private fun drive(commandId: String, input: ControllerInput): Boolean {
		if (!modalState().commandRegistry.invoke(commandId, input)) {
			return false
		}

		restTimers.remove(commandId)?.cancel()
		restTimers[commandId] =
			scope.launch {
				delay(CONTROLLER_REST_DELAY)
				restTimers.remove(commandId)
				// The rest is never held back by a modal: it closes a gesture already begun, so what the moves
				// previewed is committed rather than left hanging.
				modalState().commandRegistry.invoke(commandId, ControllerInput.End)
			}

		return true
	}
}