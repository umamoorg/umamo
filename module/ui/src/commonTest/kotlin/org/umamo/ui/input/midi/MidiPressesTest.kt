package org.umamo.ui.input.midi

import kotlin.test.Test
import kotlin.test.assertEquals

/** Which control events read as button presses. */
class MidiPressesTest {
	/**
	 * Decodes one message.
	 *
	 * @param Int bytes The bytes, each 0 to 255.
	 * @return MidiEvent The event.
	 */
	private fun event(vararg bytes: Int): MidiEvent = decodeMidi1(ByteArray(bytes.size) { byteIndex -> bytes[byteIndex].toByte() }, 0, bytes.size).single()

	/**
	 * Feeds a stream through one reader.
	 *
	 * @param List<MidiEvent> events The stream.
	 * @return List<Boolean> Whether each event was a press.
	 */
	private fun pressesOf(events: List<MidiEvent>): List<Boolean> {
		val presses = MidiPresses()

		return events.map { streamed -> presses.isPress(streamed) }
	}

	@Test
	fun aNoteIsPressedAtEachNoteOn() {
		assertEquals(listOf(true, false, true, false), pressesOf(listOf(event(0x99, 36, 100), event(0x89, 36, 0), event(0x99, 36, 90), event(0x99, 36, 0))))
	}

	@Test
	fun aControllerButtonIsPressedOncePerRise() {
		assertEquals(listOf(true, false, false, true), pressesOf(listOf(event(0xB0, 45, 127), event(0xB0, 45, 127), event(0xB0, 45, 0), event(0xB0, 45, 127))))
	}

	/** A knob turned up past its middle presses once, not at every step above it. */
	@Test
	fun aKnobPressesOnceAsItCrossesItsMiddle() {
		val values = (60..70).toList()
		val pressed = pressesOf(values.map { value -> event(0xB0, 21, value) })

		assertEquals(listOf(64), values.filterIndexed { valueIndex, _ -> pressed[valueIndex] })
	}

	@Test
	fun controllersAreFollowedApart() {
		assertEquals(listOf(true, true, false), pressesOf(listOf(event(0xB0, 45, 127), event(0xB0, 46, 127), event(0xB0, 45, 127))))
		assertEquals(listOf(true, true), pressesOf(listOf(event(0xB0, 45, 127), event(0xB1, 45, 127))), "another channel is another control")
	}

	@Test
	fun aPitchBendIsNeverPressed() {
		assertEquals(listOf(false, false), pressesOf(listOf(event(0xE0, 0x7F, 0x7F), event(0xE0, 0, 0x40))))
	}
}