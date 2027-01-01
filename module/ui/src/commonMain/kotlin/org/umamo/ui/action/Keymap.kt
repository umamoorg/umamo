package org.umamo.ui.action

import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.ui.input.midi.MidiControl

/**
 * The ids of the built-in keymap presets, in display order.  [keymapPresetSpecs] resolves each to its
 * bindings; the persisted choice lives in settings input.keybinding.preset and user overrides layer on top.
 */
val KEYMAP_PRESET_IDS: List<String> = listOf("default", "cubism", "blender")

/**
 * The "default" preset: a small, neutral starter set.  Bindings are by key position with the logical
 * primary modifier, so they hold across OSes and layouts.
 */
private val DEFAULT_KEYMAP_SPECS: Map<String, String> =
	presetSpecs(
		"Space" to "palette.toggle",
		"Tab" to "mode.toggleEdit",
		// A literal Control, so macOS gets Ctrl+Tab rather than Cmd+Tab, which the OS takes for switching apps.
		"ctrl+Tab" to "mode.togglePose",
		"primary+PageUp" to "workspace.prev",
		"primary+PageDown" to "workspace.next",
		// The document's own chords: Open, Save, Save As, and Quit on the keys every application uses for them.
		// Import CMO3 has no chord because an import is distinct from opening a document.
		"primary+KeyN" to "file.new",
		"primary+KeyO" to "file.open",
		"primary+KeyS" to "file.save",
		"primary+shift+KeyS" to "file.saveAs",
		"primary+shift+KeyO" to "file.importArtwork",
		"primary+KeyQ" to "file.exit",
		"primary+KeyZ" to "edit.undo",
		"primary+shift+KeyZ" to "edit.redo",
		"F9" to "edit.adjustLastOperation",
		"primary+KeyX" to "edit.cut",
		"primary+KeyC" to "edit.copy",
		"primary+KeyV" to "edit.paste",
		"KeyP" to "uv.pinPlacement",
		"alt+KeyP" to "uv.unpinPlacement",
		"KeyH" to "object.toggleVisibility",
		"shift+KeyH" to "object.hideUnselected",
		"alt+KeyH" to "object.unhideAll",
		"KeyG" to "mesh.grab",
		"KeyS" to "mesh.scale",
		"KeyR" to "mesh.rotate",
		"Digit1" to "mesh.selectMode.vertex",
		"Digit2" to "mesh.selectMode.edge",
		"Digit3" to "mesh.selectMode.face",
		"KeyA" to "select.all",
		"primary+KeyI" to "select.invert",
		"KeyI" to "keyform.insert",
		"alt+KeyI" to "keyform.delete",
		"KeyK" to "keyform.insertPie",
		"Delete" to "keyform.deleteSelectedKeys",
		"ArrowLeft" to "keyform.nudgeKeyLeft",
		"ArrowRight" to "keyform.nudgeKeyRight",
		// Context-aware, Blender's Home semantics: frames the hovered editor (keyform sheet → the keys,
		// anything else → the viewport).
		"Home" to "frame.all",
		"KeyB" to "mesh.boxSelect",
		"KeyC" to "mesh.circleSelect",
		"shift+KeyB" to "view.zoomRegion",
		"NumpadAdd" to "mesh.circleSelect.grow",
		"NumpadSubtract" to "mesh.circleSelect.shrink",
		"Period" to "transform.pivotPie",
		"shift+KeyS" to "snap.pie",
		"KeyL" to "mesh.selectLinkedAtCursor",
		"primary+KeyL" to "mesh.selectLinked",
		"alt+KeyQ" to "edit.switchObjectUnderCursor",
		"NumpadDecimal" to "view.frameSelected",
		"shift+KeyA" to "object.add",
		"shift+KeyD" to "mesh.duplicate",
		"KeyD" to "brush.last",
		"alt+KeyD" to "brush.pie",
		"primary+KeyG" to "vertexGroup.pie",
		"primary+KeyP" to "object.parent",
		"KeyX" to "object.delete",
		"KeyE" to "mesh.extrude",
		"alt+KeyS" to "bone.envelopeRadius",
		"primary+alt+KeyS" to "bone.envelopeFalloff",
		"KeyM" to "mesh.merge",
		"shift+KeyM" to "mesh.generateFromArt",
		"KeyV" to "mesh.rip",
		"KeyJ" to "mesh.connect",
		"shift+KeyV" to "mesh.vertexSlide",
		"KeyO" to "mesh.proportional.toggle",
		"alt+KeyO" to "mesh.proportional.connectedToggle",
		"KeyT" to "view.toggleToolbar",
		"KeyN" to "view.toggleSidebar",
		"shift+alt+KeyZ" to "view.overlay.all",
		"primary+Comma" to "edit.preferences",
		"primary+Digit0" to "view.fit",
		"primary+Digit1" to "view.zoomActualSize",
		"primary+Equals" to "view.zoomIn",
		"primary+shift+Equals" to "view.zoomInCoarse",
		"primary+Minus" to "view.zoomOut",
		"primary+shift+Minus" to "view.zoomOutCoarse",
	)

/**
 * The "Cubism-like" preset for users coming from the official Cubism Editor.  Avoids bare Space because
 * Cubism reserves Space for canvas panning.
 */
private val CUBISM_KEYMAP_SPECS: Map<String, String> =
	presetSpecs(
		"primary+KeyP" to "palette.toggle",
		// A literal Control, so macOS gets Ctrl+Tab rather than Cmd+Tab, which the OS takes for switching apps.
		"ctrl+Tab" to "mode.togglePose",
		"primary+PageUp" to "workspace.prev",
		"primary+PageDown" to "workspace.next",
		// The document's own chords: Open, Save, Save As, and Quit on the keys every application uses for them.
		// Import CMO3 has no chord because an import is distinct from opening a document.
		"primary+KeyN" to "file.new",
		"primary+KeyO" to "file.open",
		"primary+KeyS" to "file.save",
		"primary+shift+KeyS" to "file.saveAs",
		"primary+shift+KeyO" to "file.importArtwork",
		"primary+KeyQ" to "file.exit",
		// Undo / redo: Ctrl+Z plus both redo conventions Cubism migrants carry (Ctrl+Shift+Z and Ctrl+Y).
		"primary+KeyZ" to "edit.undo",
		"primary+shift+KeyZ" to "edit.redo",
		"F9" to "edit.adjustLastOperation",
		"primary+KeyX" to "edit.cut",
		"primary+KeyC" to "edit.copy",
		"primary+KeyV" to "edit.paste",
		"KeyP" to "uv.pinPlacement",
		"alt+KeyP" to "uv.unpinPlacement",
		"primary+KeyY" to "edit.redo",
		// Keying keeps the default preset's keys: Insert, Delete, and the key-type pie.
		"KeyI" to "keyform.insert",
		"alt+KeyI" to "keyform.delete",
		"KeyK" to "keyform.insertPie",
		"KeyX" to "object.delete",
		"KeyE" to "mesh.extrude",
		"alt+KeyS" to "bone.envelopeRadius",
		"primary+alt+KeyS" to "bone.envelopeFalloff",
		"primary+Comma" to "edit.preferences",
		"primary+Digit0" to "view.fit",
		// Frame Selected joins the Ctrl+0 fit family (Cubism has no numpad-framing convention).
		"primary+shift+Digit0" to "view.frameSelected",
		"shift+KeyA" to "object.add",
		"shift+KeyD" to "mesh.duplicate",
		"KeyD" to "brush.last",
		"alt+KeyD" to "brush.pie",
		"NumpadAdd" to "mesh.circleSelect.grow",
		"NumpadSubtract" to "mesh.circleSelect.shrink",
		"primary+KeyG" to "vertexGroup.pie",
		"primary+Digit1" to "view.zoomActualSize",
		"primary+Equals" to "view.zoomIn",
		"primary+shift+Equals" to "view.zoomInCoarse",
		"primary+Minus" to "view.zoomOut",
		"primary+shift+Minus" to "view.zoomOutCoarse",
	)

/**
 * The "Blender-like" preset keyed to Blender muscle memory (operator search on F3, context-aware Home).
 */
private val BLENDER_KEYMAP_SPECS: Map<String, String> =
	presetSpecs(
		"F3" to "palette.toggle",
		"Tab" to "mode.toggleEdit",
		// A literal Control, so macOS gets Ctrl+Tab rather than Cmd+Tab, which the OS takes for switching apps.
		"ctrl+Tab" to "mode.togglePose",
		"primary+PageUp" to "workspace.prev",
		"primary+PageDown" to "workspace.next",
		// The document's own chords: Open, Save, Save As, and Quit on the keys every application uses for them.
		// Import CMO3 has no chord because an import is distinct from opening a document.
		"primary+KeyN" to "file.new",
		"primary+KeyO" to "file.open",
		"primary+KeyS" to "file.save",
		"primary+shift+KeyS" to "file.saveAs",
		"primary+shift+KeyO" to "file.importArtwork",
		"primary+KeyQ" to "file.exit",
		"primary+KeyZ" to "edit.undo",
		"primary+shift+KeyZ" to "edit.redo",
		"F9" to "edit.adjustLastOperation",
		"primary+KeyX" to "edit.cut",
		"primary+KeyC" to "edit.copy",
		"primary+KeyV" to "edit.paste",
		"KeyP" to "uv.pinPlacement",
		"alt+KeyP" to "uv.unpinPlacement",
		"KeyH" to "object.toggleVisibility",
		"shift+KeyH" to "object.hideUnselected",
		"alt+KeyH" to "object.unhideAll",
		"KeyG" to "mesh.grab",
		"KeyS" to "mesh.scale",
		"KeyR" to "mesh.rotate",
		"Digit1" to "mesh.selectMode.vertex",
		"Digit2" to "mesh.selectMode.edge",
		"Digit3" to "mesh.selectMode.face",
		"KeyA" to "select.all",
		"primary+KeyI" to "select.invert",
		"KeyI" to "keyform.insert",
		"alt+KeyI" to "keyform.delete",
		"KeyK" to "keyform.insertPie",
		"Delete" to "keyform.deleteSelectedKeys",
		"ArrowLeft" to "keyform.nudgeKeyLeft",
		"ArrowRight" to "keyform.nudgeKeyRight",
		"KeyB" to "mesh.boxSelect",
		"KeyC" to "mesh.circleSelect",
		"shift+KeyB" to "view.zoomRegion",
		"NumpadAdd" to "mesh.circleSelect.grow",
		"NumpadSubtract" to "mesh.circleSelect.shrink",
		"Period" to "transform.pivotPie",
		"shift+KeyS" to "snap.pie",
		"KeyL" to "mesh.selectLinkedAtCursor",
		"primary+KeyL" to "mesh.selectLinked",
		"alt+KeyQ" to "edit.switchObjectUnderCursor",
		"NumpadDecimal" to "view.frameSelected",
		"shift+KeyA" to "object.add",
		"shift+KeyD" to "mesh.duplicate",
		"KeyD" to "brush.last",
		"alt+KeyD" to "brush.pie",
		"primary+KeyG" to "vertexGroup.pie",
		"KeyX" to "object.delete",
		"primary+KeyP" to "object.parent",
		"KeyE" to "mesh.extrude",
		"alt+KeyS" to "bone.envelopeRadius",
		"primary+alt+KeyS" to "bone.envelopeFalloff",
		"KeyM" to "mesh.merge",
		"shift+KeyM" to "mesh.generateFromArt",
		"KeyV" to "mesh.rip",
		"KeyJ" to "mesh.connect",
		"shift+KeyV" to "mesh.vertexSlide",
		"KeyO" to "mesh.proportional.toggle",
		"alt+KeyO" to "mesh.proportional.connectedToggle",
		"KeyT" to "view.toggleToolbar",
		"KeyN" to "view.toggleSidebar",
		"shift+alt+KeyZ" to "view.overlay.all",
		"primary+Comma" to "edit.preferences",
		// One context-aware binding covers both editors; duplicate Home entries are rejected by presetSpecs.
		"Home" to "frame.all",
		"primary+Digit1" to "view.zoomActualSize",
		"Equals" to "view.zoomIn",
		"shift+Equals" to "view.zoomInCoarse",
		"Minus" to "view.zoomOut",
		"shift+Minus" to "view.zoomOutCoarse",
	)

/**
 * The active [Keymap] for the composition.  `static` because it changes only when the settings-resolved
 * preset or overrides change (see [loadKeymap]).  The default errors so a missing provider is caught
 * immediately.
 */
val LocalKeymap =
	staticCompositionLocalOf<Keymap> {
		error("LocalKeymap not provided — wrap the editor in an EditorShell")
	}

/**
 * One key combination stored by physical key position and logical modifiers.  [primaryModifier] maps to
 * Cmd on macOS and Ctrl elsewhere.  [controlKey] represents the literal Control key only where Control is
 * distinct from primary (macOS, see [controlIsDistinctFromPrimary]).
 *
 * @property String  keyName         The position-based key token (e.g. "KeyP"), layout-independent.
 * @property Boolean primaryModifier Whether the platform primary accelerator (Cmd/Ctrl) is held.
 * @property Boolean shift           Whether Shift is held.
 * @property Boolean alt             Whether Alt/Option is held.
 * @property Boolean controlKey      Whether the literal Control key is held, when distinct from primary.
 */
data class KeyChord(
	val keyName: String,
	val primaryModifier: Boolean = false,
	val shift: Boolean = false,
	val alt: Boolean = false,
	val controlKey: Boolean = false,
)

/**
 * Reports whether a key press holds the primary modifier: Meta when Control is distinct, or either Control
 * or Meta otherwise.  Shared by dispatch and chord capture so both agree on held modifiers.
 *
 * @param Boolean controlPressed    Whether the Control key is held.
 * @param Boolean metaPressed       Whether the Meta (Command / Windows) key is held.
 * @param Boolean controlIsDistinct Whether Control is a modifier of its own on this host.
 * @return Boolean True when the press holds the primary modifier.
 */
fun pressHoldsPrimary(
	controlPressed: Boolean,
	metaPressed: Boolean,
	controlIsDistinct: Boolean = controlIsDistinctFromPrimary(),
): Boolean = metaPressed || (controlPressed && !controlIsDistinct)

/**
 * Whether a press holds the literal Control modifier: only on a host where Control is not the primary one.
 *
 * @param Boolean controlPressed    Whether the Control key is held.
 * @param Boolean controlIsDistinct Whether Control is a modifier of its own on this host.
 * @return Boolean True when the press holds a literal Control.
 */
fun pressHoldsLiteralControl(
	controlPressed: Boolean,
	controlIsDistinct: Boolean = controlIsDistinctFromPrimary(),
): Boolean = controlPressed && controlIsDistinct

/**
 * The chord a key press makes, its modifiers decoded by [pressHoldsPrimary] and [pressHoldsLiteralControl].
 *
 * @param String  keyName           The position-based key token.
 * @param Boolean controlPressed    Whether the Control key is held.
 * @param Boolean metaPressed       Whether the Meta (Command / Windows) key is held.
 * @param Boolean shiftPressed      Whether Shift is held.
 * @param Boolean altPressed        Whether Alt / Option is held.
 * @param Boolean controlIsDistinct Whether Control is a modifier of its own on this host.
 * @return KeyChord The chord.
 */
fun keyChordOf(
	keyName: String,
	controlPressed: Boolean,
	metaPressed: Boolean,
	shiftPressed: Boolean,
	altPressed: Boolean,
	controlIsDistinct: Boolean = controlIsDistinctFromPrimary(),
): KeyChord =
	KeyChord(
		keyName = keyName,
		primaryModifier = pressHoldsPrimary(controlPressed, metaPressed, controlIsDistinct),
		shift = shiftPressed,
		alt = altPressed,
		controlKey = pressHoldsLiteralControl(controlPressed, controlIsDistinct),
	)

/**
 * The chords a press may dispatch as, in lookup order: the exact chord first, then with literal Control
 * folded into primary so primary bindings stay reachable from Control on macOS.
 *
 * @return List<KeyChord> The chords to try, exact match first.
 */
fun KeyChord.dispatchCandidates(): List<KeyChord> =
	if (controlKey) {
		listOf(this, copy(primaryModifier = true, controlKey = false))
	} else {
		listOf(this)
	}

/**
 * Parses a chord spec like "primary+shift+KeyP" into a [KeyChord], rejecting empty keys or unknown
 * modifiers.  Where Control is not distinct from primary, "ctrl" parses as primary.
 *
 * @param String  spec              The chord spec, modifiers and key joined by '+'.
 * @param Boolean controlIsDistinct Whether Control is a modifier of its own on this host.
 * @return KeyChord? The parsed chord, or null if the spec is malformed.
 */
fun parseKeyChord(spec: String, controlIsDistinct: Boolean = controlIsDistinctFromPrimary()): KeyChord? {
	val tokens = spec.split('+').map { token -> token.trim() }.filter { token -> token.isNotEmpty() }

	if (tokens.isEmpty()) {
		return null
	}

	val keyName = tokens.last()

	if (keyName.isEmpty()) {
		return null
	}

	var primaryModifier = false
	var shift = false
	var alt = false
	var controlKey = false

	for (modifierIndex in 0 until tokens.size - 1) {
		when (tokens[modifierIndex].lowercase()) {
			"primary", "cmd" -> {
				primaryModifier = true
			}

			"ctrl", "control" -> {
				if (controlIsDistinct) {
					controlKey = true
				} else {
					primaryModifier = true
				}
			}

			"shift" -> {
				shift = true
			}

			"alt", "option", "opt" -> {
				alt = true
			}

			else -> {
				return null
			}
		}
	}

	return KeyChord(keyName, primaryModifier, shift, alt, controlKey)
}

/**
 * Serializes a [KeyChord] back to the canonical spec string accepted by [parseKeyChord] with modifiers in
 * a fixed order so stored override keys stay stable.
 *
 * @param KeyChord chord The chord to serialize.
 * @return String The spec string.
 */
fun chordToSpec(chord: KeyChord): String =
	buildList {
		if (chord.primaryModifier) {
			add("primary")
		}

		if (chord.controlKey) {
			add("ctrl")
		}

		if (chord.shift) {
			add("shift")
		}

		if (chord.alt) {
			add("alt")
		}

		add(chord.keyName)
	}.joinToString(separator = "+")

/**
 * Resolved key-chord and MIDI-control bindings to command ids.  Each chord or control runs at most one
 * command, while a command may have several in order; only the first chord is shown in chrome.  Holds ids
 * only to stay decoupled from command registration order.
 *
 * @property Map commandIdByChord Each bound chord's command.
 * @property Map commandIdByMidi  Each bound MIDI control's command.
 */
class Keymap(
	private val commandIdByChord: Map<KeyChord, String>,
	private val commandIdByMidi: Map<MidiControl, String> = emptyMap(),
) {
	/** Each command's chords in the map's order, which is the order the command's own list resolved in. */
	private val chordsByCommandId: Map<String, List<KeyChord>> = groupedByCommand(commandIdByChord)

	/** Each command's MIDI controls in the map's order. */
	private val midiControlsByCommandId: Map<String, List<MidiControl>> = groupedByCommand(commandIdByMidi)

	/**
	 * The command id bound to [chord], or null if the chord is unbound.
	 *
	 * @param KeyChord chord The pressed chord.
	 * @return String? The bound command id, or null.
	 */
	fun commandFor(chord: KeyChord): String? = commandIdByChord[chord]

	/**
	 * The command a key press dispatches, trying the press's [dispatchCandidates] in order: a binding on the
	 * exact chord wins, and a literal-Control press falls back to its primary binding.
	 *
	 * @param KeyChord pressed The chord the press made ([keyChordOf]).
	 * @return String? The bound command id, or null when no candidate is bound.
	 */
	fun commandForPress(pressed: KeyChord): String? = pressed.dispatchCandidates().firstNotNullOfOrNull { candidate -> commandFor(candidate) }

	/**
	 * Every chord bound to [commandId], first to last, in the order the rigger or the preset gave them.
	 *
	 * @param String commandId The command id.
	 * @return List<KeyChord> Its chords, empty when it is unbound.
	 */
	fun chordsFor(commandId: String): List<KeyChord> = chordsByCommandId[commandId].orEmpty()

	/**
	 * The first chord bound to [commandId], or null if none is: the accelerator a menu row, the palette, and the
	 * status bar show.
	 *
	 * @param String commandId The command id to find an accelerator for.
	 * @return KeyChord? The first bound chord, or null.
	 */
	fun chordFor(commandId: String): KeyChord? = chordsFor(commandId).firstOrNull()

	/**
	 * The command a press of [control] runs, or null if the control is unbound.
	 *
	 * @param MidiControl control The pressed control.
	 * @return String? The bound command id, or null.
	 */
	fun commandForMidi(control: MidiControl): String? = commandIdByMidi[control]

	/**
	 * Every MIDI control bound to [commandId], in the order the rigger bound them.
	 *
	 * @param String commandId The command id.
	 * @return List<MidiControl> Its controls, empty when it has none.
	 */
	fun midiControlsFor(commandId: String): List<MidiControl> = midiControlsByCommandId[commandId].orEmpty()

	/**
	 * Every input bound to [commandId]: its chords in order, then its MIDI controls in order.
	 *
	 * @param String commandId The command id.
	 * @return List<CommandBind> Its binds, empty when it is unbound.
	 */
	fun bindsFor(commandId: String): List<CommandBind> = chordsFor(commandId).map { chord -> CommandBind.Key(chord) } + midiControlsFor(commandId).map { control -> CommandBind.Midi(control) }

	/**
	 * The command [bind] runs, or null when it runs none.
	 *
	 * @param CommandBind bind The chord or control.
	 * @return String? The bound command id, or null.
	 */
	fun commandFor(bind: CommandBind): String? =
		when (bind) {
			is CommandBind.Key -> commandFor(bind.chord)
			is CommandBind.Midi -> commandForMidi(bind.control)
		}

	/**
	 * The number of key-chord bindings.
	 *
	 * @return Int The binding count.
	 */
	fun size(): Int = commandIdByChord.size

	companion object {
		/**
		 * Builds a [Keymap] from chord-spec → command-id pairs, dropping specs that fail to parse.
		 *
		 * @param Map specs The preset bindings (chord spec → command id).
		 * @return Keymap The resolved keymap.
		 */
		fun fromSpecs(specs: Map<String, String>): Keymap {
			val resolved = LinkedHashMap<KeyChord, String>()

			for ((spec, commandId) in specs) {
				val chord = parseKeyChord(spec) ?: continue
				resolved[chord] = commandId
			}

			return Keymap(resolved)
		}
	}
}

/**
 * Builds a preset's chord-spec table, rejecting duplicate chords that `mapOf` would silently overwrite.
 *
 * @param Pair bindings The chord-spec to command-id pairs, in presentation order.
 * @return Map The bindings as a map.
 */
private fun presetSpecs(vararg bindings: Pair<String, String>): Map<String, String> {
	val byChord = LinkedHashMap<String, String>(bindings.size)

	for ((chord, commandId) in bindings) {
		val previous = byChord.put(chord, commandId)
		require(previous == null) { "duplicate chord $chord: bound to both $previous and $commandId" }
	}

	return byChord
}

/**
 * Returns the built-in preset bindings for [presetId], falling back to the default preset for unknown ids.
 *
 * @param String presetId The preset id (see [KEYMAP_PRESET_IDS]).
 * @return Map The preset's chord-spec → command-id bindings.
 */
fun keymapPresetSpecs(presetId: String): Map<String, String> =
	when (presetId) {
		"cubism" -> CUBISM_KEYMAP_SPECS
		"blender" -> BLENDER_KEYMAP_SPECS
		else -> DEFAULT_KEYMAP_SPECS
	}

/**
 * The built-in preset [presetId]'s chords grouped by command, each command's in table order: the list a per-command
 * override replaces, and what an override is compared with to tell whether it still differs from the preset.
 *
 * @param String presetId The preset id (see [KEYMAP_PRESET_IDS]).
 * @return Map Each bound command's chords, in table order.
 */
internal fun keymapPresetBinds(presetId: String): Map<String, List<KeyChord>> {
	val binds = LinkedHashMap<String, MutableList<KeyChord>>()

	for ((spec, commandId) in keymapPresetSpecs(presetId)) {
		val chord = parseKeyChord(spec) ?: continue
		val chords = binds.getOrPut(commandId) { ArrayList() }

		// Two specs can name one chord where "ctrl" parses as primary; the command keeps it once.
		if (chord !in chords) {
			chords += chord
		}
	}

	return binds
}

/**
 * Lists each command's inputs from an input → command map, each command's in the map's order.
 *
 * @param Map commandIdByInput Each bound input's command.
 * @return Map Each command's inputs.
 */
private fun <Input> groupedByCommand(commandIdByInput: Map<Input, String>): Map<String, List<Input>> {
	val index = LinkedHashMap<String, MutableList<Input>>()

	for ((input, commandId) in commandIdByInput) {
		index.getOrPut(commandId) { ArrayList() }.add(input)
	}

	return index
}

/**
 * Returns the built-in "default" keymap preset.
 *
 * @return Keymap The default preset.
 */
fun defaultKeymap(): Keymap = Keymap.fromSpecs(DEFAULT_KEYMAP_SPECS)