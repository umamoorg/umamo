package org.umamo.ui.input.midi

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.midi_control_cc
import org.umamo.ui.resources.midi_control_note
import org.umamo.ui.resources.midi_control_pitch_bend
import org.umamo.ui.resources.midi_encoding_absolute
import org.umamo.ui.resources.midi_encoding_absolute_description
import org.umamo.ui.resources.midi_encoding_offset64
import org.umamo.ui.resources.midi_encoding_offset64_description
import org.umamo.ui.resources.midi_encoding_sign_bit_left
import org.umamo.ui.resources.midi_encoding_sign_bit_left_description
import org.umamo.ui.resources.midi_encoding_sign_bit_right
import org.umamo.ui.resources.midi_encoding_sign_bit_right_description
import org.umamo.ui.resources.midi_encoding_twos_complement
import org.umamo.ui.resources.midi_encoding_twos_complement_description

/**
 * A control as the interface names it: its kind and number, then its channel counted from 1 ("CC 21 · Ch 1").
 *
 * @param MidiControl control The control.
 * @return String The localized name.
 */
@Composable
internal fun midiControlText(control: MidiControl): String =
	when (control) {
		is MidiControl.ControlChange -> stringResource(Res.string.midi_control_cc, control.number, control.channel + 1)
		is MidiControl.Note -> stringResource(Res.string.midi_control_note, control.number, control.channel + 1)
		is MidiControl.PitchBend -> stringResource(Res.string.midi_control_pitch_bend, control.channel + 1)
	}

/**
 * An encoding's name, which says what one click right and one click left send ("Relative (65 / 63)").
 *
 * @param MidiEncoding encoding The mode.
 * @return String The localized name.
 */
@Composable
internal fun midiEncodingText(encoding: MidiEncoding): String =
	when (encoding) {
		MidiEncoding.Absolute -> stringResource(Res.string.midi_encoding_absolute)
		MidiEncoding.BinaryOffset -> stringResource(Res.string.midi_encoding_offset64)
		MidiEncoding.TwosComplement -> stringResource(Res.string.midi_encoding_twos_complement)
		MidiEncoding.SignBitRight -> stringResource(Res.string.midi_encoding_sign_bit_right)
		MidiEncoding.SignBitLeft -> stringResource(Res.string.midi_encoding_sign_bit_left)
	}

/**
 * What an encoding reads, under the name controller manuals usually give it.  The two sign-bit modes each name the
 * other, since manuals disagree on which is which and a knob that turns a parameter the wrong way wants the other.
 *
 * @param MidiEncoding encoding The mode.
 * @return String The localized description.
 */
@Composable
internal fun midiEncodingDescription(encoding: MidiEncoding): String =
	when (encoding) {
		MidiEncoding.Absolute -> stringResource(Res.string.midi_encoding_absolute_description)
		MidiEncoding.BinaryOffset -> stringResource(Res.string.midi_encoding_offset64_description)
		MidiEncoding.TwosComplement -> stringResource(Res.string.midi_encoding_twos_complement_description)
		MidiEncoding.SignBitRight -> stringResource(Res.string.midi_encoding_sign_bit_right_description, midiEncodingText(MidiEncoding.SignBitLeft))
		MidiEncoding.SignBitLeft -> stringResource(Res.string.midi_encoding_sign_bit_left_description, midiEncodingText(MidiEncoding.SignBitRight))
	}