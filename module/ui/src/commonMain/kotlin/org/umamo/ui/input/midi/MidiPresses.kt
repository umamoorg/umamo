package org.umamo.ui.input.midi

/**
 * Interprets a stream of MIDI events as discrete button presses.
 *
 * Notes trigger on each Note On.  Control changes trigger on rising edges across 64 (so buttons and knobs emit
 * once per press/crossing).  Pitch bend never triggers.
 */
internal class MidiPresses {
	private val heldControllers = HashSet<MidiControl.ControlChange>()

	/**
	 * Whether [event] presses its control.
	 *
	 * @param MidiEvent event The next event of the stream.
	 * @return Boolean True when it is a press.
	 */
	fun isPress(event: MidiEvent): Boolean =
		when (val control = event.control) {
			is MidiControl.Note -> {
				event.held
			}

			is MidiControl.PitchBend -> {
				false
			}

			is MidiControl.ControlChange -> {
				if (event.held) {
					heldControllers.add(control)
				} else {
					heldControllers.remove(control)
					false
				}
			}
		}
}