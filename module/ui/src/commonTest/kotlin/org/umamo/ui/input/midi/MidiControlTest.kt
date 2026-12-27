package org.umamo.ui.input.midi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How a control is written to a setting and read back, and which kinds can be pressed or drive a value. */
class MidiControlTest {
	@Test
	fun aSpecNamesItsKindItsChannelFromOneAndItsNumber() {
		assertEquals("cc.1.21", midiControlToSpec(MidiControl.ControlChange(channel = 0, number = 21)))
		assertEquals("note.10.36", midiControlToSpec(MidiControl.Note(channel = 9, number = 36)))
		assertEquals("bend.16", midiControlToSpec(MidiControl.PitchBend(channel = 15)))
	}

	@Test
	fun everyControlReadsBackAsItself() {
		val controls =
			listOf(
				MidiControl.ControlChange(channel = 0, number = 0),
				MidiControl.ControlChange(channel = 15, number = MIDI_CONTROLLER_MAX),
				MidiControl.Note(channel = 3, number = MIDI_NOTE_MAX),
				MidiControl.PitchBend(channel = 7),
			)

		for (control in controls) {
			assertEquals(control, parseMidiControl(midiControlToSpec(control)))
		}
	}

	/** A setting written by hand or by a later build reads as no control rather than a wrong one. */
	@Test
	fun aSpecNamingNoControlReadsAsNull() {
		val malformed =
			listOf(
				"",
				"cc",
				"cc.1",
				"cc.0.21",
				"cc.17.21",
				"cc.1.120",
				"cc.1.-1",
				"cc.1.21.4",
				"note.1.128",
				"bend.1.5",
				"aftertouch.1.21",
				"CC.1.21",
			)

		for (spec in malformed) {
			assertNull(parseMidiControl(spec), spec)
		}
	}

	@Test
	fun aKnobOrABendDrivesAValueAndAButtonOrAPadIsPressed() {
		val controlChange = MidiControl.ControlChange(channel = 0, number = 1)
		val note = MidiControl.Note(channel = 0, number = 60)
		val bend = MidiControl.PitchBend(channel = 0)

		assertTrue(controlChange.isContinuous)
		assertTrue(controlChange.isPressable, "a controller can be a button")
		assertFalse(note.isContinuous)
		assertTrue(note.isPressable)
		assertTrue(bend.isContinuous)
		assertFalse(bend.isPressable)
	}
}