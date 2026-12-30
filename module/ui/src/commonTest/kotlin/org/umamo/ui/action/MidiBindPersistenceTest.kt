package org.umamo.ui.action

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.settings.Settings
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.input.midi.MidiControl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests that MIDI controls bound to commands are kept apart from the presets and chord overrides, edited one control at a
 * time, a control taken from its holder, and each read back through a fresh Settings load.
 */
class MidiBindPersistenceTest {
	private val configDir: Path = "/config".toPath()
	private val defaultJson = """{"input":{"keybinding":{"preset":"default","overrides":{},"midi":{}}}}"""
	private val pad = MidiControl.Note(channel = 9, number = 36)
	private val button = MidiControl.ControlChange(channel = 0, number = 45)

	/** A fresh in-memory storage rooted at /config + /data. */
	private fun storage(): OkioAppStorage {
		val fileSystem = FakeFileSystem()
		fileSystem.createDirectories(configDir)

		return OkioAppStorage(fileSystem, configDir, "/data".toPath(), "/cache".toPath())
	}

	/**
	 * Parses a chord spec the test knows is valid.
	 *
	 * @param String spec The chord spec.
	 * @return KeyChord The chord.
	 */
	private fun chord(spec: String): KeyChord = checkNotNull(parseKeyChord(spec)) { "spec $spec parses" }

	@Test
	fun aBoundControlRunsItsCommandAfterAReload() {
		val storage = storage()
		addMidiBind(Settings.load(storage, defaultJson), "edit.undo", pad)

		val keymap = loadKeymap(Settings.load(storage, defaultJson))

		assertEquals("edit.undo", keymap.commandForMidi(pad))
		assertEquals(listOf(pad), keymap.midiControlsFor("edit.undo"))
		assertEquals(listOf(CommandBind.Key(chord("primary+KeyZ")), CommandBind.Midi(pad)), keymap.bindsFor("edit.undo"), "chords first, then controls")
	}

	/** A control is the rigger's hardware, so binding one leaves the command's chords following the preset. */
	@Test
	fun bindingAControlPinsNoChords() {
		val settings = Settings.load(storage(), defaultJson)
		addMidiBind(settings, "edit.undo", pad)

		assertEquals(JsonObject(emptyMap()), settings.get(KEYMAP_OVERRIDES_KEY))
	}

	@Test
	fun aPresetSwitchAndAResetKeepTheControls() {
		val settings = Settings.load(storage(), defaultJson)
		addMidiBind(settings, "edit.undo", pad)
		setKeymapPreset(settings, "blender")
		resetKeymapOverrides(settings)

		assertEquals("edit.undo", loadKeymap(settings).commandForMidi(pad))
	}

	@Test
	fun clearingTheControlsLeavesTheChords() {
		val settings = Settings.load(storage(), defaultJson)
		addMidiBind(settings, "edit.undo", pad)
		addCommandBind(settings, "edit.undo", chord("F4"))
		clearMidiBinds(settings)

		val keymap = loadKeymap(settings)

		assertNull(keymap.commandForMidi(pad))
		assertEquals("edit.undo", keymap.commandFor(chord("F4")))
	}

	@Test
	fun takingAControlStripsItFromItsHolder() {
		val settings = Settings.load(storage(), defaultJson)
		addMidiBind(settings, "edit.undo", pad)
		addMidiBind(settings, "edit.undo", button)
		addMidiBind(settings, "edit.redo", pad)

		val keymap = loadKeymap(settings)

		assertEquals("edit.redo", keymap.commandForMidi(pad))
		assertEquals(listOf(button), keymap.midiControlsFor("edit.undo"), "only the taken control leaves the holder")
	}

	@Test
	fun replaceKeepsThePlaceAndRemoveDropsOne() {
		val settings = Settings.load(storage(), defaultJson)
		val other = MidiControl.Note(channel = 9, number = 37)
		addMidiBind(settings, "edit.undo", pad)
		addMidiBind(settings, "edit.undo", button)
		replaceMidiBind(settings, "edit.undo", pad, other)

		assertEquals(listOf(other, button), loadKeymap(settings).midiControlsFor("edit.undo"))

		removeMidiBind(settings, "edit.undo", other)

		assertEquals(listOf(button), loadKeymap(settings).midiControlsFor("edit.undo"))
	}

	@Test
	fun aCommandLeftWithNoControlsLeavesTheFile() {
		val settings = Settings.load(storage(), defaultJson)
		addMidiBind(settings, "edit.undo", pad)
		addMidiBind(settings, "edit.redo", pad)

		assertEquals(setOf("edit.redo"), (settings.get(KEYMAP_MIDI_KEY) as JsonObject).keys)
	}

	@Test
	fun readingSkipsWhatItCannotUseAndAHandEditedDuplicateGoesToTheLaterEntry() {
		val settings = Settings.load(storage(), defaultJson)
		settings.set(
			KEYMAP_MIDI_KEY,
			JsonObject(
				mapOf(
					"edit.undo" to JsonArray(listOf(JsonPrimitive("note.10.36"), JsonPrimitive("cc.0.1"), JsonPrimitive(7))),
					"view.fit" to JsonPrimitive("cc.1.45"),
					"edit.redo" to JsonArray(listOf(JsonPrimitive("note.10.36"))),
				),
			),
		)

		val keymap = loadKeymap(settings)

		assertEquals("edit.redo", keymap.commandForMidi(pad))
		assertEquals(emptyList(), keymap.midiControlsFor("edit.undo"), "its one good control went to the later entry")
		assertNull(keymap.commandForMidi(button), "an entry that is not a list binds nothing")
	}
}