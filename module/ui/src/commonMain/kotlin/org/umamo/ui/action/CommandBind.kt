package org.umamo.ui.action

import org.umamo.ui.input.midi.MidiControl

/** One input a command is bound to: a key chord, or a MIDI control pressed as a button. */
sealed interface CommandBind {
	/**
	 * A key chord, from the selected preset or the rigger's own list.
	 *
	 * @property KeyChord chord The chord.
	 */
	data class Key(val chord: KeyChord) : CommandBind

	/**
	 * A MIDI control pressed as a button: a pad, a key, or a controller used as one.
	 *
	 * @property MidiControl control The control.
	 */
	data class Midi(val control: MidiControl) : CommandBind
}