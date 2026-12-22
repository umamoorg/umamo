package org.umamo.editor.desktop.midi

import org.umamo.testkit.skipTest
import javax.sound.midi.MidiSystem
import javax.sound.midi.Sequencer
import javax.sound.midi.Synthesizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which of the JDK's MIDI devices count as input ports, and the ids they are opened by. */
class JavaSoundMidiAccessTest {
	/**
	 * The JDK lists its own sequencer as a device that transmits.  It plays files rather than any device, and opening
	 * it as a port would only start a sequencer nobody asked for.
	 */
	@Test
	fun theJdksOwnSequencerAndSynthesizerAreNeverAnInputPort() {
		val software =
			MidiSystem.getMidiDeviceInfo().filter { info ->
				val device = MidiSystem.getMidiDevice(info)

				device is Sequencer || device is Synthesizer
			}

		if (software.isEmpty()) {
			skipTest("this JDK lists no software sequencer or synthesizer")
		}

		for (info in software) {
			assertNull(inputDeviceOf(info), info.name)
		}
	}

	@Test
	fun aPortIdIsItsNameAndItsPlaceAmongThePortsOfThatName() {
		assertEquals(listOf("Pad#1", "Keys#1", "Pad#2"), portIdsFor(listOf("Pad", "Keys", "Pad")))
	}

	/** A second controller plugged in ahead of the first in the listing leaves the first one's id alone. */
	@Test
	fun aPortKeepsItsIdWhenAnotherNameJoinsTheListing() {
		assertEquals("Pad#1", portIdsFor(listOf("Pad")).single())
		assertEquals("Pad#1", portIdsFor(listOf("Faders", "Pad")).last())
	}
}