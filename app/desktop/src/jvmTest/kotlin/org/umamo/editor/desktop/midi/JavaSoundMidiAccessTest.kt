package org.umamo.editor.desktop.midi

import org.umamo.testkit.skipTest
import javax.sound.midi.MidiDevice
import javax.sound.midi.MidiSystem
import javax.sound.midi.Sequencer
import javax.sound.midi.Synthesizer
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which of the JDK's MIDI devices count as input ports, and the ids they are opened by. */
class JavaSoundMidiAccessTest {
	/** The JDK's sequencer transmits events for file playback, not hardware input. */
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

		assertEquals(emptyList(), InputDeviceFinder().inputsAmong(software).map { device -> device.deviceInfo.name })
	}

	/** The JDK makes a new software synthesizer each time it is asked for one, so a poll asks once and remembers. */
	@Test
	fun aDeviceThatIsNoInputIsAskedForOnce() {
		val listed = MidiSystem.getMidiDeviceInfo().filter { info -> !isInputPort(MidiSystem.getMidiDevice(info)) }

		if (listed.isEmpty()) {
			skipTest("this JDK lists no device that is not an input port")
		}

		val asked = mutableListOf<MidiDevice.Info>()
		val finder =
			InputDeviceFinder { info ->
				asked += info
				MidiSystem.getMidiDevice(info)
			}
		repeat(3) { finder.inputsAmong(listed) }

		assertEquals(listed, asked)

		finder.inputsAmong(emptyList())
		finder.inputsAmong(listed)

		assertEquals(listed + listed, asked, "and one that left is looked at again when it returns")
	}

	/** Retry a device that failed to open, since it may have been unplugged during listing. */
	@Test
	fun aDeviceThatCouldNotBeHadIsAskedForAgain() {
		var asked = 0
		val finder =
			InputDeviceFinder {
				asked++

				throw IllegalArgumentException("unsupported device")
			}
		repeat(2) { finder.inputsAmong(listOf(info("Pad", ""))) }

		assertEquals(2, asked)
	}

	/**
	 * A port as the JDK describes it.
	 *
	 * @param String name        What the JDK names it.
	 * @param String description What the JDK describes it as.
	 * @return MidiDevice.Info The info.
	 */
	private fun info(name: String, description: String): MidiDevice.Info = object : MidiDevice.Info(name, "vendor", description, "1") {}

	/** ALSA card numbers depend on plug-in order, so omit them from port names. */
	@Test
	fun aLinuxPortIsNamedWithoutItsCardNumber() {
		assertEquals("nanoKONTROL2 [0,0]", portNameOf(info("nanoKONTROL2 [hw:1,0,0]", "nanoKONTROL2, USB MIDI, nanoKONTROL2"), onMacOs = false))
		assertEquals("nanoKONTROL2 [0,0]", portNameOf(info("nanoKONTROL2 [hw:12,0,0]", ""), onMacOs = false))
		assertEquals("MIDI4x4 [0,3]", portNameOf(info("MIDI4x4 [hw:2,0,3]", ""), onMacOs = false), "one device's ports stay apart")
		assertEquals("MIDI4x4 [1]", portNameOf(info("MIDI4x4 [hw:2,1]", ""), onMacOs = false))
		assertEquals("VirMIDI [default]", portNameOf(info("VirMIDI [default]", ""), onMacOs = false))
		assertEquals("X-TOUCH MINI", portNameOf(info("X-TOUCH MINI", "No details available"), onMacOs = false), "a Windows name is left as it is")
	}

	/** CoreMIDI's description includes the controller name, disambiguating generic port names. */
	@Test
	fun aMacPortIsNamedAsCoreMidiDisplaysIt() {
		assertEquals("Launchkey Port 1", portNameOf(info("Port 1", "Launchkey Port 1"), onMacOs = true))
		assertEquals("Port 1", portNameOf(info("Port 1", "No details available"), onMacOs = true))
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