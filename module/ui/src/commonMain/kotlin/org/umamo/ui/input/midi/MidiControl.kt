package org.umamo.ui.input.midi

/** The highest channel, 0-based. */
internal const val MIDI_CHANNEL_MAX = 15

/** The highest controller number a control change names a control by: 120 to 127 are the channel mode messages. */
internal const val MIDI_CONTROLLER_MAX = 119

/** The highest note number. */
internal const val MIDI_NOTE_MAX = 127

/**
 * One control on a MIDI device: a knob, a slider, a button, a pad, or a bend wheel, named by the message it sends,
 * its channel, and its number.  The port it arrives on is not part of it, so a bind holds whichever port the
 * device is plugged into and however the operating system numbers that port.
 *
 * @property Int channel The MIDI channel, 0 to 15; people read it as 1 to 16.
 */
sealed interface MidiControl {
	val channel: Int

	/**
	 * A control change: a knob, a slider, or a button that sends its state as a controller value.
	 *
	 * @property Int channel The MIDI channel, 0 to 15.
	 * @property Int number  The controller number, 0 to 119.
	 */
	data class ControlChange(override val channel: Int, val number: Int) : MidiControl

	/**
	 * A note: a key or a pad, held from its Note On to its Note Off.
	 *
	 * @property Int channel The MIDI channel, 0 to 15.
	 * @property Int number  The note number, 0 to 127.
	 */
	data class Note(override val channel: Int, val number: Int) : MidiControl

	/**
	 * The pitch bend of a channel: a bend wheel, or a fader that sends its 14-bit position as a bend.
	 *
	 * @property Int channel The MIDI channel, 0 to 15.
	 */
	data class PitchBend(override val channel: Int) : MidiControl
}

/** Whether the control reports a position that can drive a value: a control change or a pitch bend. */
val MidiControl.isContinuous: Boolean
	get() =
		when (this) {
			is MidiControl.ControlChange, is MidiControl.PitchBend -> true
			is MidiControl.Note -> false
		}

/** Whether the control can be pressed like a button: a note, or a control change used as one. */
val MidiControl.isPressable: Boolean
	get() =
		when (this) {
			is MidiControl.ControlChange, is MidiControl.Note -> true
			is MidiControl.PitchBend -> false
		}

/**
 * The text a setting stores a control as: its kind, then its 1-based channel, then its number, dot-separated
 * (`cc.1.21`, `note.10.36`, `bend.1`).
 *
 * @param MidiControl control The control.
 * @return String The spec.
 */
fun midiControlToSpec(control: MidiControl): String =
	when (control) {
		is MidiControl.ControlChange -> "cc.${control.channel + 1}.${control.number}"
		is MidiControl.Note -> "note.${control.channel + 1}.${control.number}"
		is MidiControl.PitchBend -> "bend.${control.channel + 1}"
	}

/**
 * Reads a control back from its [midiControlToSpec] text.
 *
 * @param String spec The stored text.
 * @return MidiControl? The control, or null for text that names none: an unknown kind, a channel outside 1 to 16,
 *   or a number outside the kind's range.
 */
fun parseMidiControl(spec: String): MidiControl? {
	val parts = spec.split('.')
	val channel = parts.getOrNull(1)?.toIntOrNull()?.minus(1)?.takeIf { parsed -> parsed in 0..MIDI_CHANNEL_MAX } ?: return null
	val number = parts.getOrNull(2)?.toIntOrNull()

	return when (parts.first()) {
		"cc" -> number?.takeIf { parsed -> parts.size == 3 && parsed in 0..MIDI_CONTROLLER_MAX }?.let { controller -> MidiControl.ControlChange(channel, controller) }
		"note" -> number?.takeIf { parsed -> parts.size == 3 && parsed in 0..MIDI_NOTE_MAX }?.let { note -> MidiControl.Note(channel, note) }
		"bend" -> MidiControl.PitchBend(channel).takeIf { parts.size == 2 }
		else -> null
	}
}