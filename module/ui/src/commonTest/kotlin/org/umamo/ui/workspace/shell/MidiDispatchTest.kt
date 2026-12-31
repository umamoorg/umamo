package org.umamo.ui.workspace.shell

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandInput
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.ControllerInput
import org.umamo.ui.action.Keymap
import org.umamo.ui.input.midi.MidiControl
import org.umamo.ui.input.midi.MidiControlSettings
import org.umamo.ui.input.midi.MidiEncoding
import org.umamo.ui.input.midi.MidiEvent
import org.umamo.ui.input.midi.decodeMidi1
import org.umamo.ui.kit.field.ScrubCancelController
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_controller_slot
import org.umamo.ui.resources.cmd_mesh_grab
import org.umamo.ui.workspace.ShellOverlayState
import org.umamo.ui.workspace.commands.commandFixtureSession
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A MIDI event runs what it is bound to through the registry, under the same modal precedence as a key: a button its
 * command at each press, a knob its slot with every position or turn and once more when it rests.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MidiDispatchTest {
	private val pad = MidiControl.Note(channel = 9, number = 36)
	private val button = MidiControl.ControlChange(channel = 0, number = 45)
	private val knob = MidiControl.ControlChange(channel = 0, number = 21)
	private val fader = MidiControl.PitchBend(channel = 0)
	private val encoder = MidiControl.ControlChange(channel = 0, number = 22)
	private val relativeButton = MidiControl.ControlChange(channel = 0, number = 46)
	private val controls = MidiControlSettings(encodings = mapOf(encoder to MidiEncoding.TwosComplement, relativeButton to MidiEncoding.TwosComplement), stepFraction = 0.01f)
	private val ran = mutableListOf<String>()
	private val driven = mutableListOf<Pair<String, ControllerInput>>()

	/** Everything that ran, in order: a press's command by its id, a slot's end as "slot end". */
	private val order = mutableListOf<String>()
	private val registry =
		CommandRegistry().apply {
			register(
				Command("pad.command", title = Res.string.cmd_mesh_grab) {
					ran.add("pad.command")
					order.add("pad.command")
				},
			)
			register(Command("button.command", title = Res.string.cmd_mesh_grab) { ran.add("button.command") })

			for (slot in listOf("slot.knob", "slot.fader", "slot.encoder")) {
				register(
					Command(slot, title = Res.string.cmd_controller_slot, needsArgument = true, input = CommandInput.Value) { argument ->
						driven.add(slot to argument as ControllerInput)

						if (argument == ControllerInput.End) {
							order.add("$slot end")
						}
					},
				)
			}
		}
	private val overlays = ShellOverlayState()
	private val state =
		ShellModalState(
			overlays = overlays,
			commandRegistry = registry,
			keymap =
				Keymap(
					emptyMap(),
					mapOf(pad to "pad.command", button to "button.command", knob to "slot.knob", fader to "slot.fader", encoder to "slot.encoder", relativeButton to "button.command"),
				),
		)

	/**
	 * Decodes one message.
	 *
	 * @param Int bytes The bytes, each 0 to 255.
	 * @return MidiEvent The event.
	 */
	private fun event(vararg bytes: Int): MidiEvent = decodeMidi1(ByteArray(bytes.size) { byteIndex -> bytes[byteIndex].toByte() }, 0, bytes.size).single()

	/**
	 * A dispatch whose rest timers run on the running test's virtual clock.
	 *
	 * @return MidiDispatch The dispatch.
	 */
	private fun TestScope.dispatch(): MidiDispatch = MidiDispatch(backgroundScope, { state }, { controls })

	/**
	 * Sends a stream of messages through one dispatch.
	 *
	 * @param MidiDispatch dispatch The dispatch.
	 * @param MidiEvent    events   The stream.
	 */
	private fun send(dispatch: MidiDispatch, vararg events: MidiEvent) {
		events.forEach { sent -> dispatch.dispatch(sent) }
	}

	@Test
	fun aPadRunsItsCommandAtEachHit() =
		runTest {
			send(dispatch(), event(0x99, 36, 100), event(0x89, 36, 0), event(0x99, 36, 80))

			assertEquals(listOf("pad.command", "pad.command"), ran)
		}

	@Test
	fun aControllerButtonRunsItsCommandOncePerPress() =
		runTest {
			send(dispatch(), event(0xB0, 45, 127), event(0xB0, 45, 127), event(0xB0, 45, 0), event(0xB0, 45, 127))

			assertEquals(listOf("button.command", "button.command"), ran)
		}

	@Test
	fun anUnboundControlRunsNothing() =
		runTest {
			send(dispatch(), event(0x99, 37, 100), event(0xB0, 46, 127), event(0xE1, 0x7F, 0x7F), event(0xB1, 21, 64))

			assertEquals(emptyList(), ran)
			assertEquals(emptyList(), driven)
		}

	/**
	 * While Preferences is open no press runs, and the button is still followed: a press held across the close is not
	 * a new one.
	 */
	@Test
	fun nothingRunsWhileAModalHoldsInput() =
		runTest {
			val dispatch = dispatch()
			overlays.settingsVisible = true
			send(dispatch, event(0x99, 36, 100), event(0xB0, 45, 127), event(0xB0, 21, 90))
			overlays.settingsVisible = false
			send(dispatch, event(0xB0, 45, 127))

			assertEquals(emptyList(), ran)
			assertEquals(emptyList(), driven)

			send(dispatch, event(0xB0, 45, 0), event(0xB0, 45, 127))

			assertEquals(listOf("button.command"), ran)
		}

	/** During a brush stroke a press runs nothing but the commands that resize the brush. */
	@Test
	fun aHeldBrushStrokeKeepsPressesBack() =
		runTest {
			val session = commandFixtureSession(EditorMode.Edit)
			registry.register(Command("mesh.circleSelect.grow", title = Res.string.cmd_mesh_grab) { ran.add("mesh.circleSelect.grow") })
			val held = ShellModalState(editorSession = session, commandRegistry = registry, keymap = Keymap(emptyMap(), mapOf(pad to "pad.command", button to "mesh.circleSelect.grow")))
			val dispatch = MidiDispatch(backgroundScope, { held }, { controls })
			session.setBrushStrokeRunning(true)
			send(dispatch, event(0x99, 36, 100), event(0xB0, 45, 127))
			assertEquals(listOf("mesh.circleSelect.grow"), ran)

			session.setBrushStrokeRunning(false)
			send(dispatch, event(0x89, 36, 0), event(0x99, 36, 100))
			assertEquals(listOf("mesh.circleSelect.grow", "pad.command"), ran)
		}

	/** A knob drives its slot with every position, and its rest ends the turn once. */
	@Test
	fun aKnobDrivesItsSlotThenRestsOnce() =
		runTest {
			val dispatch = dispatch()
			send(dispatch, event(0xB0, 21, 0), event(0xB0, 21, 64))
			advanceTimeBy(CONTROLLER_REST_DELAY / 2)
			send(dispatch, event(0xB0, 21, 127))
			advanceTimeBy(CONTROLLER_REST_DELAY / 2)
			runCurrent()

			assertEquals(listOf(0f, 0.5f, 1f), driven.map { (_, input) -> (input as ControllerInput.Move).position }, "a move short of the rest restarts it")

			advanceTimeBy(CONTROLLER_REST_DELAY)
			runCurrent()

			assertEquals("slot.knob" to ControllerInput.End, driven.last())
			assertEquals(1, driven.count { (_, input) -> input == ControllerInput.End }, "one rest for the turn")
		}

	@Test
	fun twoControlsRestApart() =
		runTest {
			val dispatch = dispatch()
			send(dispatch, event(0xB0, 21, 30))
			advanceTimeBy(CONTROLLER_REST_DELAY / 2)
			send(dispatch, event(0xE0, 0x00, 0x40))
			advanceTimeBy(CONTROLLER_REST_DELAY / 2 + CONTROLLER_REST_DELAY / 4)
			runCurrent()

			assertEquals(listOf("slot.knob"), driven.filter { (_, input) -> input == ControllerInput.End }.map { (slot, _) -> slot }, "the knob rests while the fader still moves")

			advanceTimeBy(CONTROLLER_REST_DELAY)
			runCurrent()

			assertEquals(listOf("slot.knob", "slot.fader"), driven.filter { (_, input) -> input == ControllerInput.End }.map { (slot, _) -> slot })
		}

	/** A note bound to a slot by a hand-edited file drives nothing: a slot takes a position, which a note has none of. */
	@Test
	fun aNoteNeverDrivesASlot() =
		runTest {
			val noteBound = ShellModalState(commandRegistry = registry, keymap = Keymap(emptyMap(), mapOf(pad to "slot.knob")))

			MidiDispatch(backgroundScope, { noteBound }, { controls }).dispatch(event(0x99, 36, 100))

			assertEquals(emptyList(), driven)
		}

	/** A modal raised mid-turn still lets the turn rest, so what the knob previewed is committed rather than left hanging. */
	@Test
	fun aTurnRestsUnderAModalRaisedAfterIt() =
		runTest {
			send(dispatch(), event(0xB0, 21, 100))
			overlays.settingsVisible = true
			advanceTimeBy(CONTROLLER_REST_DELAY * 2)
			runCurrent()

			assertEquals("slot.knob" to ControllerInput.End, driven.last())
		}

	/** A command reads the pose the moment it runs, so a turn still short of its rest is committed ahead of it, once. */
	@Test
	fun aCommandRunByAPressEndsTheTurnsFirst() =
		runTest {
			val dispatch = dispatch()
			endTurnsOnCommand(registry, dispatch)
			send(dispatch, event(0xB0, 21, 100), event(0xE0, 0x00, 0x40), event(0x99, 36, 100))

			assertEquals(listOf("slot.knob end", "slot.fader end", "pad.command"), order)

			advanceTimeBy(CONTROLLER_REST_DELAY * 2)
			runCurrent()

			assertEquals(listOf("slot.knob end", "slot.fader end", "pad.command"), order, "and the rest it was ended ahead of never comes")
		}

	/** Two knobs turned together are two turns: one's moves never cut the other's short. */
	@Test
	fun anotherControlsMovesEndNoTurn() =
		runTest {
			val dispatch = dispatch()
			endTurnsOnCommand(registry, dispatch)
			send(dispatch, event(0xB0, 21, 30), event(0xE0, 0x00, 0x40), event(0xB0, 21, 40), event(0xE0, 0x00, 0x50))

			assertEquals(emptyList(), order)
		}

	/** The rest closes a turn already let in, so nothing that a command ends - an armed relation pick - ends with it. */
	@Test
	fun theRestIsNoCommandToAnObserver() =
		runTest {
			val dispatch = dispatch()
			send(dispatch, event(0xB0, 21, 100))
			val heard = mutableListOf<String>()
			registry.observeDispatch { command -> heard += command.id }
			advanceTimeBy(CONTROLLER_REST_DELAY * 2)
			runCurrent()

			assertEquals("slot.knob" to ControllerInput.End, driven.last(), "the turn ended")
			assertEquals(emptyList(), heard)
		}

	/** A gesture takes the pose as it begins, so no knob moves the pose under one; a press still runs its command. */
	@Test
	fun aKnobDrivesNothingWhileAGestureHoldsThePose() =
		runTest {
			val model = PuppetModel(parameters = emptyList(), parts = emptyList(), deformers = emptyList(), drawables = emptyList(), rootChildren = emptyList(), rootPartId = null)
			val session = EditorSession(model)
			val scrub = ScrubCancelController()
			val gestured = ShellModalState(editorSession = session, scrubCancel = scrub, commandRegistry = registry, keymap = state.keymap)
			val dispatch = MidiDispatch(backgroundScope, { gestured }, { controls })

			session.setViewportGestureActive(true)
			send(dispatch, event(0xB0, 21, 100), event(0xB0, 22, 1), event(0x99, 36, 100))

			assertEquals(emptyList(), driven, "a select drag holds the pose")
			assertEquals(listOf("pad.command"), ran)

			session.setViewportGestureActive(false)
			scrub.cancel = {}
			send(dispatch, event(0xB0, 21, 101))

			assertEquals(emptyList(), driven, "so does a number field's scrub")

			scrub.cancel = null
			send(dispatch, event(0xB0, 21, 102))

			assertEquals(1, driven.size, "and the knob drives again once they end")
		}

	/** An encoder turns its slot by its clicks times the step, sends nothing for a zero count, and rests once. */
	@Test
	fun anEncoderNudgesItsSlotByItsClicks() =
		runTest {
			send(dispatch(), event(0xB0, 22, 1), event(0xB0, 22, 3), event(0xB0, 22, 0), event(0xB0, 22, 127))
			advanceTimeBy(CONTROLLER_REST_DELAY * 2)
			runCurrent()

			val nudges = driven.filter { (slot, _) -> slot == "slot.encoder" }.mapNotNull { (_, input) -> (input as? ControllerInput.Nudge)?.amount }

			assertEquals(listOf(1, 3, -1), nudges.map { amount -> (amount / 0.01f).roundToInt() }, "a click is one step of the range, and a count of zero sends nothing")
			assertEquals(listOf("slot.encoder" to ControllerInput.End), driven.filter { (_, input) -> input == ControllerInput.End })
		}

	/** A knob marked relative has no up or down, so bound to a command run by a press it never runs it. */
	@Test
	fun aRelativeControlNeverPresses() =
		runTest {
			send(dispatch(), event(0xB0, 46, 127), event(0xB0, 46, 1), event(0xB0, 46, 127))

			assertEquals(emptyList(), ran)
		}
}