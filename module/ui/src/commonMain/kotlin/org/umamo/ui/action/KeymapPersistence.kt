package org.umamo.ui.action

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.umamo.settings.Settings
import org.umamo.ui.input.midi.MidiControl
import org.umamo.ui.input.midi.midiControlToSpec
import org.umamo.ui.input.midi.parseMidiControl

/** The settings key holding the selected built-in preset id (see [KEYMAP_PRESET_IDS]). */
const val KEYMAP_PRESET_KEY: String = "input.keybinding.preset"

/**
 * The settings key holding the user's per-command overrides: a JSON object of command id → that command's chord
 * specs in order, each list replacing the selected preset's whole list for its command.  An empty list unbinds the
 * command, and a command with no entry follows the preset.
 */
const val KEYMAP_OVERRIDES_KEY: String = "input.keybinding.overrides"

/**
 * The settings key holding the MIDI controls bound to commands: a JSON object of command id → that command's control
 * specs in order ([midiControlToSpec]).  Kept apart from the presets on purpose: a controller is the rigger's own
 * hardware, so no preset binds one, switching presets keeps them, and binding one never pins a command's chords.
 */
const val KEYMAP_MIDI_KEY: String = "input.keybinding.midi"

/** The prefix every keymap setting sits under; a change to any key below it re-resolves the live keymap. */
private const val KEYMAP_SETTINGS_PREFIX: String = "input.keybinding"

/**
 * Reads the user's overrides as each command's chords, in order.  Never throws: an entry that is not a list is
 * skipped, and so is a spec that does not parse, so a corrupt or hand-mangled value falls back to the preset rather
 * than breaking input.  A chord listed twice for one command counts once.
 *
 * @param Settings settings The settings store to read from.
 * @return Map Each overridden command's chords, in order (empty = unbound).
 */
internal fun readKeymapOverrides(settings: Settings): Map<String, List<KeyChord>> {
	val element = settings.get(KEYMAP_OVERRIDES_KEY) as? JsonObject ?: return emptyMap()
	val overrides = LinkedHashMap<String, List<KeyChord>>()

	for ((commandId, value) in element) {
		val specs = value as? JsonArray ?: continue

		overrides[commandId] =
			specs
				.mapNotNull { spec -> (spec as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.let { primitive -> parseKeyChord(primitive.content) } }
				.distinct()
	}

	return overrides
}

/**
 * Writes the overrides back to settings as each command's list of chord specs, replacing the stored value
 * wholesale.
 *
 * @param Settings settings  The settings store to write to.
 * @param Map      overrides Each overridden command's chords, in order.
 */
internal fun writeKeymapOverrides(settings: Settings, overrides: Map<String, List<KeyChord>>) {
	settings.set(
		KEYMAP_OVERRIDES_KEY,
		JsonObject(overrides.mapValues { (_, chords) -> JsonArray(chords.map { chord -> JsonPrimitive(chordToSpec(chord)) }) }),
	)
}

/**
 * Reads the MIDI controls bound to commands, each command's in order.  Never throws: an entry that is not a list is
 * skipped, and so is a spec that does not parse.  A control listed twice for one command counts once.
 *
 * @param Settings settings The settings store to read from.
 * @return Map Each command's controls, in order.
 */
internal fun readMidiBinds(settings: Settings): Map<String, List<MidiControl>> {
	val element = settings.get(KEYMAP_MIDI_KEY) as? JsonObject ?: return emptyMap()
	val binds = LinkedHashMap<String, List<MidiControl>>()

	for ((commandId, value) in element) {
		val specs = value as? JsonArray ?: continue
		val controls =
			specs
				.mapNotNull { spec -> (spec as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.let { primitive -> parseMidiControl(primitive.content) } }
				.distinct()

		if (controls.isNotEmpty()) {
			binds[commandId] = controls
		}
	}

	return binds
}

/**
 * Writes the MIDI binds back to settings, replacing the stored value wholesale.
 *
 * @param Settings settings The settings store to write to.
 * @param Map      binds    Each command's controls, in order.
 */
internal fun writeMidiBinds(settings: Settings, binds: Map<String, List<MidiControl>>) {
	settings.set(
		KEYMAP_MIDI_KEY,
		JsonObject(binds.mapValues { (_, controls) -> JsonArray(controls.map { control -> JsonPrimitive(midiControlToSpec(control)) }) }),
	)
}

/**
 * The keymap a preset, the overrides on it, and the MIDI binds resolve to.  Each command keeps one chord list, its
 * override's when it has one and the preset's otherwise.  Where two lists name one chord, an override outranks the
 * preset and a later override an earlier one, so the chord runs one command only; a control two MIDI lists name
 * goes to the later.  The editor never writes such a pair, so only a hand-edited file reaches those rules.
 *
 * @param Map presetBinds The preset's chords by command ([keymapPresetBinds]).
 * @param Map overrides   The user's chords by command ([readKeymapOverrides]).
 * @param Map midiBinds   The MIDI controls by command ([readMidiBinds]).
 * @return Keymap The resolved keymap.
 */
internal fun resolveKeymap(
	presetBinds: Map<String, List<KeyChord>>,
	overrides: Map<String, List<KeyChord>>,
	midiBinds: Map<String, List<MidiControl>> = emptyMap(),
): Keymap {
	val resolved = LinkedHashMap<KeyChord, String>()
	// The preset's lists for the commands no override replaces, then every override, in file order.
	val lists = presetBinds.filterKeys { commandId -> commandId !in overrides } + overrides

	for ((commandId, chords) in lists) {
		for (chord in chords) {
			// Removed and put back, never overwritten in place, so a chord taken from an earlier list moves to
			// its new owner's place and every command's chords read back in its own list's order.
			resolved.remove(chord)
			resolved[chord] = commandId
		}
	}

	val resolvedMidi = LinkedHashMap<MidiControl, String>()

	for ((commandId, controls) in midiBinds) {
		for (control in controls) {
			resolvedMidi.remove(control)
			resolvedMidi[control] = commandId
		}
	}

	return Keymap(resolved, resolvedMidi)
}

/**
 * The selected preset's id, the default when none is stored.
 *
 * @param Settings settings The settings store to read from.
 * @return String The preset id.
 */
private fun selectedPresetId(settings: Settings): String = settings.getString(KEYMAP_PRESET_KEY) ?: "default"

/**
 * Resolves the active [Keymap] from settings: the selected preset's chords ([keymapPresetBinds]) with each
 * overridden command's list put in place of its preset one, and the MIDI binds ([resolveKeymap]).
 *
 * @param Settings settings The settings store to resolve from.
 * @return Keymap The resolved keymap.
 */
fun loadKeymap(settings: Settings): Keymap = resolveKeymap(keymapPresetBinds(selectedPresetId(settings)), readKeymapOverrides(settings), readMidiBinds(settings))

/**
 * The active [Keymap] as live state: resolved from the selected preset plus the user's overrides, and
 * re-resolved whenever any input.keybinding setting changes, so a preset switch or a rebind in the
 * settings window reaches the menu's accelerator hints, the palette, and live dispatch at once.
 *
 * @param Settings settings The settings store to resolve from and follow.
 * @return State The live keymap.
 */
@Composable
fun rememberLiveKeymap(settings: Settings): State<Keymap> =
	produceState(initialValue = loadKeymap(settings), settings) {
		settings.changes.collect { changedKey ->
			if (changedKey.startsWith(KEYMAP_SETTINGS_PREFIX)) {
				value = loadKeymap(settings)
			}
		}
	}

/**
 * Selects the built-in preset [presetId] (persisted; user overrides still layer on top).  An unknown id is
 * stored as-is and resolves to the default preset via [keymapPresetSpecs]'s fallback.
 *
 * @param Settings settings The settings store to write to.
 * @param String   presetId The preset id to select.
 */
fun setKeymapPreset(settings: Settings, presetId: String) {
	settings.setString(KEYMAP_PRESET_KEY, presetId)
}

/**
 * Gives [commandId] one more chord, after the ones it has, and persists it.  The chord is taken from whatever command
 * held it, so the caller confirms a conflict with the user first.  A chord the command already holds changes nothing.
 *
 * @param Settings settings  The settings store to write to.
 * @param String   commandId The command gaining the chord.
 * @param KeyChord chord     The chord to add.
 */
fun addCommandBind(settings: Settings, commandId: String, chord: KeyChord) {
	editCommandBinds(settings, commandId) { chords -> if (chord in chords) chords else chords + chord }
}

/**
 * Puts [chord] in the place of [previous], one of [commandId]'s chords, and persists it.  The chord is taken from
 * whatever command held it, as [addCommandBind] does.  A chord the command already holds changes nothing, and a
 * [previous] it no longer holds makes this an add.
 *
 * @param Settings settings  The settings store to write to.
 * @param String   commandId The command whose chord changes.
 * @param KeyChord previous  The chord being replaced.
 * @param KeyChord chord     The chord to put in its place.
 */
fun replaceCommandBind(settings: Settings, commandId: String, previous: KeyChord, chord: KeyChord) {
	editCommandBinds(settings, commandId) { chords ->
		val previousIndex = chords.indexOf(previous)

		when {
			chord in chords -> chords
			previousIndex < 0 -> chords + chord
			else -> chords.mapIndexed { chordIndex, held -> if (chordIndex == previousIndex) chord else held }
		}
	}
}

/**
 * Removes [chord] from [commandId]'s chords.
 *
 * @param Settings settings  The settings store to write to.
 * @param String   commandId The command losing the chord.
 * @param KeyChord chord     The chord to remove.
 */
fun removeCommandBind(settings: Settings, commandId: String, chord: KeyChord) {
	editCommandBinds(settings, commandId) { chords -> chords - chord }
}

/**
 * Moves [chord] one place earlier in [commandId]'s chords.
 *
 * @param Settings settings  The settings store to write to.
 * @param String   commandId The command whose chords are reordered.
 * @param KeyChord chord     The chord to move.
 */
fun moveCommandBindUp(settings: Settings, commandId: String, chord: KeyChord) {
	editCommandBinds(settings, commandId) { chords ->
		val chordIndex = chords.indexOf(chord)

		when {
			chordIndex <= 0 -> chords
			else -> chords.toMutableList().apply { add(chordIndex - 1, removeAt(chordIndex)) }
		}
	}
}

/**
 * Applies [edit] to [commandId]'s chords and persists the result.  A chord the new list gains is taken from the
 * command that held it in the same write, so the file never names one chord for two commands.
 *
 * @param Settings settings  The settings store to write to.
 * @param String   commandId The command being edited.
 * @param Function edit      Maps the command's current chords to its new ones.
 */
private fun editCommandBinds(settings: Settings, commandId: String, edit: (List<KeyChord>) -> List<KeyChord>) {
	val keymap = loadKeymap(settings)
	val current = keymap.chordsFor(commandId)
	val edited = edit(current)

	if (edited == current) {
		return
	}

	val lists = LinkedHashMap<String, List<KeyChord>>()

	for (chord in edited) {
		val holder = keymap.commandFor(chord)

		if (holder != null && holder != commandId) {
			lists[holder] = (lists[holder] ?: keymap.chordsFor(holder)) - chord
		}
	}

	lists[commandId] = edited
	writeCommandBinds(settings, lists)
}

/**
 * Stores each command's new chords as its override.  A command whose chords are back to the selected preset's loses
 * its override instead, so the file holds only what differs from the preset.
 *
 * @param Settings settings The settings store to write to.
 * @param Map      binds    The new chords of each command the edit touched.
 */
private fun writeCommandBinds(settings: Settings, binds: Map<String, List<KeyChord>>) {
	val presetBinds = keymapPresetBinds(selectedPresetId(settings))
	val overrides = LinkedHashMap(readKeymapOverrides(settings))

	for ((commandId, chords) in binds) {
		if (chords == presetBinds[commandId].orEmpty()) {
			overrides.remove(commandId)
		} else {
			overrides[commandId] = chords
		}
	}

	writeKeymapOverrides(settings, overrides)
}

/**
 * Clears all user overrides, returning the keymap to the selected preset's bindings (the preset choice is
 * left unchanged).  The "reset shortcuts" action.  The MIDI binds stay: no preset holds any to return to.
 *
 * @param Settings settings The settings store to write to.
 */
fun resetKeymapOverrides(settings: Settings) {
	writeKeymapOverrides(settings, emptyMap())
}

/**
 * Gives [commandId] one more MIDI control, after the ones it has, and persists it.  The control is taken from whatever
 * command held it, so the caller confirms a conflict with the user first.  A control the command already holds changes
 * nothing.
 *
 * @param Settings    settings  The settings store to write to.
 * @param String      commandId The command gaining the control.
 * @param MidiControl control   The control to add.
 */
fun addMidiBind(settings: Settings, commandId: String, control: MidiControl) {
	editMidiBinds(settings, commandId) { controls -> if (control in controls) controls else controls + control }
}

/**
 * Puts [control] in the place of [previous], one of [commandId]'s controls, and persists it.  The control is taken from
 * whatever command held it, as [addMidiBind] does.  A control the command already holds changes nothing, and a
 * [previous] it no longer holds makes this an add.
 *
 * @param Settings    settings  The settings store to write to.
 * @param String      commandId The command whose control changes.
 * @param MidiControl previous  The control being replaced.
 * @param MidiControl control   The control to put in its place.
 */
fun replaceMidiBind(settings: Settings, commandId: String, previous: MidiControl, control: MidiControl) {
	editMidiBinds(settings, commandId) { controls ->
		val previousIndex = controls.indexOf(previous)

		when {
			control in controls -> controls
			previousIndex < 0 -> controls + control
			else -> controls.mapIndexed { controlIndex, held -> if (controlIndex == previousIndex) control else held }
		}
	}
}

/**
 * Removes [control] from [commandId]'s MIDI controls.
 *
 * @param Settings    settings  The settings store to write to.
 * @param String      commandId The command losing the control.
 * @param MidiControl control   The control to remove.
 */
fun removeMidiBind(settings: Settings, commandId: String, control: MidiControl) {
	editMidiBinds(settings, commandId) { controls -> controls - control }
}

/**
 * Unbinds every MIDI control from every command.  The chords are left as they are.
 *
 * @param Settings settings The settings store to write to.
 */
fun clearMidiBinds(settings: Settings) {
	writeMidiBinds(settings, emptyMap())
}

/**
 * Applies [edit] to [commandId]'s MIDI controls and persists the result.  A control the new list gains is taken from
 * the command that held it in the same write, so the file never names one control for two commands, and a command
 * left with none loses its entry.
 *
 * @param Settings settings  The settings store to write to.
 * @param String   commandId The command being edited.
 * @param Function edit      Maps the command's current controls to its new ones.
 */
private fun editMidiBinds(settings: Settings, commandId: String, edit: (List<MidiControl>) -> List<MidiControl>) {
	val binds = LinkedHashMap(readMidiBinds(settings))
	val current = binds[commandId].orEmpty()
	val edited = edit(current)

	if (edited == current) {
		return
	}

	for ((holder, controls) in binds.entries.toList()) {
		if (holder != commandId && controls.any { control -> control in edited }) {
			binds[holder] = controls - edited.toSet()
		}
	}

	binds[commandId] = edited
	writeMidiBinds(settings, binds.filterValues { controls -> controls.isNotEmpty() })
}