package org.umamo.ui.input.midi

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import kotlin.test.Test
import kotlin.test.assertEquals

/** How the relative encoders and the encoder step are stored and read back. */
class MidiSettingsTest {
	private val knob = MidiControl.ControlChange(channel = 0, number = 21)
	private val other = MidiControl.ControlChange(channel = 1, number = 7)

	/**
	 * Settings over an in-memory file system, with the bundled MIDI baselines.
	 *
	 * @return Settings The settings.
	 */
	private fun settings(): Settings {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories("/config".toPath())

		return Settings.load(
			OkioAppStorage(fileSystem, "/config".toPath(), "/data".toPath(), "/cache".toPath()),
			"""{"input":{"midi":{"enabled":false,"disabledPorts":[],"encodings":{},"encoderStepPercent":1.0}}}""",
		)
	}

	@Test
	fun aKnobMarkedRelativeReadsBackAndAbsoluteTakesTheMarkOff() {
		val settings = settings()
		setMidiEncoding(settings, knob, MidiEncoding.TwosComplement)
		setMidiEncoding(settings, other, MidiEncoding.BinaryOffset)

		assertEquals(mapOf<MidiControl, MidiEncoding>(knob to MidiEncoding.TwosComplement, other to MidiEncoding.BinaryOffset), midiEncodingsOf(settings))

		setMidiEncoding(settings, knob, MidiEncoding.Absolute)

		assertEquals(mapOf<MidiControl, MidiEncoding>(other to MidiEncoding.BinaryOffset), midiEncodingsOf(settings))
		assertEquals(setOf("cc.2.7"), (settings.get(MidiSettings.ENCODINGS_KEY) as JsonObject).keys, "an absolute knob leaves no entry")
	}

	/** A hand-edited or newer file leaves the knobs it cannot read absolute rather than failing. */
	@Test
	fun whatCannotBeReadLeavesTheKnobAbsolute() {
		val settings = settings()
		settings.set(
			MidiSettings.ENCODINGS_KEY,
			JsonObject(
				mapOf(
					"cc.1.21" to JsonPrimitive("offset64"),
					"note.10.36" to JsonPrimitive("offset64"),
					"bend.1" to JsonPrimitive("twosComplement"),
					"cc.1.22" to JsonPrimitive("signedBit2"),
					"cc.1.23" to JsonPrimitive(3),
					"cc.0.24" to JsonPrimitive("offset64"),
				),
			),
		)

		assertEquals(mapOf<MidiControl, MidiEncoding>(knob to MidiEncoding.BinaryOffset), midiEncodingsOf(settings))
	}

	@Test
	fun theStepIsHeldToItsRangeAndReadAsAShare() {
		val settings = settings()

		assertEquals(0.01f, midiControlSettingsOf(settings).stepFraction, "1 percent by default")

		settings.setDouble(MidiSettings.ENCODER_STEP_KEY, 400.0)

		assertEquals(25.0, encoderStepPercentOf(settings))

		settings.setDouble(MidiSettings.ENCODER_STEP_KEY, 0.0)

		assertEquals(0.1, encoderStepPercentOf(settings), 1e-6)
	}
}