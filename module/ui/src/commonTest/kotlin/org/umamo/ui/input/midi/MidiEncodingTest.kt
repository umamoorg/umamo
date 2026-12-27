package org.umamo.ui.input.midi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What each relative mode reads a controller value as, and how a mode is stored. */
class MidiEncodingTest {
	/**
	 * The clicks [encoding] reads from each value.
	 *
	 * @param MidiEncoding encoding The mode.
	 * @param Int          values   The controller values.
	 * @return List<Int?> The clicks for each.
	 */
	private fun clicks(encoding: MidiEncoding, vararg values: Int): List<Int?> = values.map { value -> encoding.clicksOf(value) }

	@Test
	fun anAbsoluteKnobReportsNoClicks() {
		assertNull(MidiEncoding.Absolute.clicksOf(65))
	}

	/** Each mode is named for what one click each way sends, so the label is the table's first two columns. */
	@Test
	fun oneClickEachWayReadsAsItsLabelSays() {
		assertEquals(listOf(1, -1), clicks(MidiEncoding.BinaryOffset, 65, 63))
		assertEquals(listOf(1, -1), clicks(MidiEncoding.TwosComplement, 1, 127))
		assertEquals(listOf(1, -1), clicks(MidiEncoding.SignBitRight, 65, 1))
		assertEquals(listOf(1, -1), clicks(MidiEncoding.SignBitLeft, 1, 65))
	}

	@Test
	fun aFastTurnReadsAsMoreClicks() {
		assertEquals(listOf(63, -64), clicks(MidiEncoding.BinaryOffset, 127, 0))
		assertEquals(listOf(63, -64), clicks(MidiEncoding.TwosComplement, 63, 64))
		assertEquals(listOf(63, -63), clicks(MidiEncoding.SignBitRight, 127, 63))
		assertEquals(listOf(63, -63), clicks(MidiEncoding.SignBitLeft, 63, 127))
	}

	@Test
	fun aZeroCountIsNoClicks() {
		assertEquals(listOf(0), clicks(MidiEncoding.BinaryOffset, 64))
		assertEquals(listOf(0), clicks(MidiEncoding.TwosComplement, 0))
		assertEquals(listOf(0, 0), clicks(MidiEncoding.SignBitRight, 0, 64))
	}

	@Test
	fun everyModeReadsBackFromItsStoredName() {
		for (encoding in MidiEncoding.entries) {
			assertEquals(encoding, midiEncodingOf(encoding.wireName))
		}

		assertNull(midiEncodingOf("signedBit2"), "a name this build never wrote")
	}
}