package org.umamo.ui.input.midi

/**
 * Reads control events as button presses.  A note is pressed at each Note On.  A controller is pressed each time it
 * rises from below 64 to 64 or above, so a button sending 127 then 0 presses once, and a knob turned up past its
 * middle presses once rather than at every step.  A pitch bend is never pressed.
 *
 * It remembers which controllers are up, so one reader follows one stream of events from start to end.  The first
 * event of a controller at 64 or above is a press: nothing before it says the controller was already up.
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