package org.umamo.ui.input.midi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** How a run of MIDI 1.0 bytes reads as control events. */
class MidiDecodeTest {
	/**
	 * Decodes a whole run.
	 *
	 * @param Int bytes The bytes, each 0 to 255.
	 * @return List<MidiEvent> The events.
	 */
	private fun decode(vararg bytes: Int): List<MidiEvent> {
		val data = ByteArray(bytes.size) { byteIndex -> bytes[byteIndex].toByte() }

		return decodeMidi1(data, 0, data.size)
	}

	@Test
	fun aControlChangeNamesItsChannelAndController() {
		val event = decode(0xB3, 21, 100).single()

		assertEquals(MidiControl.ControlChange(channel = 3, number = 21), event.control)
		assertEquals(100, event.value)
	}

	/** 128 values have no middle one, so 64 is made the middle: a centered knob reads as centered. */
	@Test
	fun aControllerReadsItsCenterAsHalfway() {
		assertEquals(0f, decode(0xB0, 1, 0).single().position)
		assertEquals(0.5f, decode(0xB0, 1, 64).single().position)
		assertEquals(1f, decode(0xB0, 1, 127).single().position)
		assertEquals(0.25f, decode(0xB0, 1, 32).single().position)
	}

	@Test
	fun aControllerIsHeldFrom64Up() {
		assertFalse(decode(0xB0, 64, 63).single().held)
		assertTrue(decode(0xB0, 64, 64).single().held)
		assertTrue(decode(0xB0, 64, 127).single().held)
	}

	@Test
	fun theChannelModeMessagesNameNoControl() {
		assertEquals(emptyList(), decode(0xB0, 120, 0))
		assertEquals(emptyList(), decode(0xB0, 123, 0), "All Notes Off")
	}

	@Test
	fun aNoteIsHeldFromItsNoteOnToItsNoteOff() {
		val pressed = decode(0x99, 36, 90).single()

		assertEquals(MidiControl.Note(channel = 9, number = 36), pressed.control)
		assertTrue(pressed.held)
		assertEquals(90, pressed.value)
		assertFalse(decode(0x89, 36, 40).single().held, "a Note Off")
		assertFalse(decode(0x99, 36, 0).single().held, "a Note On with velocity 0 is a Note Off")
	}

	@Test
	fun aPitchBendReadsFourteenBitsCenteredOnTheRestingWheel() {
		val resting = decode(0xE2, 0x00, 0x40).single()

		assertEquals(MidiControl.PitchBend(channel = 2), resting.control)
		assertEquals(8192, resting.value)
		assertEquals(0.5f, resting.position)
		assertFalse(resting.held, "a bend is never a button")
		assertEquals(0f, decode(0xE2, 0x00, 0x00).single().position)
		assertEquals(1f, decode(0xE2, 0x7F, 0x7F).single().position)
	}

	@Test
	fun runningStatusRepeatsTheLastChannelStatus() {
		val events = decode(0xB0, 1, 10, 1, 11, 2, 12)

		assertEquals(listOf(10, 11, 12), events.map { event -> event.value })
		assertEquals(listOf(1, 1, 2), events.map { event -> (event.control as MidiControl.ControlChange).number })
	}

	/** A clock byte may fall inside a message and leaves running status alone. */
	@Test
	fun aRealTimeByteInsideAMessageIsSkipped() {
		val events = decode(0xB0, 0xF8, 7, 100, 7, 101)

		assertEquals(listOf(100, 101), events.map { event -> event.value })
	}

	@Test
	fun systemExclusiveIsSkippedAndCancelsRunningStatus() {
		val events = decode(0xB0, 1, 10, 0xF0, 0x7E, 0x7F, 0x06, 0x01, 0xF7, 1, 20, 0x90, 60, 100)

		assertEquals(2, events.size, "the data bytes after the exclusive have no status to run on")
		assertEquals(MidiControl.Note(channel = 0, number = 60), events.last().control)
	}

	@Test
	fun messagesThatNameNoControlAreSkipped() {
		val events = decode(0xC0, 5, 0xD0, 64, 0xA0, 60, 30, 0xF2, 0, 0, 0xB0, 7, 1)

		assertEquals(listOf(MidiControl.ControlChange(channel = 0, number = 7)), events.map { event -> event.control })
	}

	@Test
	fun aMessageTheRunEndsInsideIsDropped() {
		assertEquals(emptyList(), decode(0xB0, 7))
		assertEquals(1, decode(0xB0, 7, 1, 7).size)
	}

	@Test
	fun aStatusInsideAMessageStartsANewOne() {
		val events = decode(0xB0, 7, 0x90, 60, 100)

		assertEquals(listOf(MidiControl.Note(channel = 0, number = 60)), events.map { event -> event.control })
	}

	@Test
	fun onlyTheGivenSliceIsRead() {
		val data = byteArrayOf(0xB0.toByte(), 1, 10, 0xB0.toByte(), 2, 20, 0xB0.toByte(), 3, 30)

		assertEquals(listOf(20), decodeMidi1(data, 3, 3).map { event -> event.value })
	}
}