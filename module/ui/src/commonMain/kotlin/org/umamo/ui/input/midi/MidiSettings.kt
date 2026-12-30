package org.umamo.ui.input.midi

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.umamo.settings.Settings

/**
 * Settings keys and fallback defaults for MIDI input (kept in step with defaultSettings.json).
 */
internal object MidiSettings {
	/** The prefix every MIDI input key shares. */
	const val NAMESPACE = "input.midi."

	/** Whether the editor listens to MIDI devices at all.  Off until the rigger turns it on. */
	const val ENABLED_KEY = "input.midi.enabled"

	/** Unticked port names as a JSON string array; unlisted ports are enabled by default. */
	const val DISABLED_PORTS_KEY = "input.midi.disabledPorts"

	/**
	 * Relative encoder modes as a JSON object mapping [midiControlToSpec] to [MidiEncoding.wireName].  Unlisted
	 * controls default to absolute.
	 */
	const val ENCODINGS_KEY = "input.midi.encodings"

	/** How far one click of a relative encoder moves a parameter, as a percent of the parameter's range. */
	const val ENCODER_STEP_KEY = "input.midi.encoderStepPercent"

	/** Off by default because Windows MIDI ports are exclusive per process. */
	const val ENABLED_DEFAULT = false

	/** One percent per click (~4 full turns for a 24-click encoder at slow speed). */
	const val ENCODER_STEP_DEFAULT = 1.0

	/** The commit clamp for [ENCODER_STEP_KEY], in percent. */
	val ENCODER_STEP_RANGE = 0.1f..25f
}

/**
 * What the MIDI preferences say about the controls themselves, as dispatch reads them.
 *
 * @property Map<MidiControl, MidiEncoding> encodings    Each control change marked as a relative encoder, by control.
 * @property Float                          stepFraction The share of a parameter's range one click of an encoder moves it.
 */
data class MidiControlSettings(
	val encodings: Map<MidiControl, MidiEncoding> = emptyMap(),
	val stepFraction: Float = MidiSettings.ENCODER_STEP_DEFAULT.toFloat() / 100f,
) {
	/**
	 * How [control] reports itself.
	 *
	 * @param MidiControl control The control.
	 * @return MidiEncoding Its mode, [MidiEncoding.Absolute] unless the rigger marked it.
	 */
	fun encodingOf(control: MidiControl): MidiEncoding = encodings[control] ?: MidiEncoding.Absolute
}

/**
 * Whether MIDI input is on.
 *
 * @param Settings settings The settings to read.
 * @return Boolean The stored value, else the default.
 */
internal fun midiInputEnabledOf(settings: Settings): Boolean = settings.getBoolean(MidiSettings.ENABLED_KEY) ?: MidiSettings.ENABLED_DEFAULT

/**
 * The names of the unticked ports; an absent or malformed value, and any entry that is not a string, reads as none.
 *
 * @param Settings settings The settings to read.
 * @return Set<String> The names.
 */
internal fun disabledMidiPortsOf(settings: Settings): Set<String> {
	val stored = settings.get(MidiSettings.DISABLED_PORTS_KEY) as? JsonArray ?: return emptySet()

	return stored.mapNotNull { element -> (element as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }.toSet()
}

/**
 * Stores the names of the unticked ports, sorted so the file does not change with the order they were unticked in.
 *
 * @param Settings    settings The settings to write.
 * @param Set<String> names    The names.
 */
internal fun writeDisabledMidiPorts(settings: Settings, names: Set<String>) {
	settings.set(MidiSettings.DISABLED_PORTS_KEY, JsonArray(names.sorted().map { name -> JsonPrimitive(name) }))
}

/**
 * The encodings and the encoder step the settings hold.
 *
 * @param Settings settings The settings to read.
 * @return MidiControlSettings The control settings.
 */
internal fun midiControlSettingsOf(settings: Settings): MidiControlSettings =
	MidiControlSettings(
		encodings = midiEncodingsOf(settings),
		stepFraction = encoderStepPercentOf(settings).toFloat() / 100f,
	)

/**
 * Returns the control changes marked as relative encoders, skipping unknown or invalid entries.
 *
 * @param Settings settings The settings to read.
 * @return Map<MidiControl, MidiEncoding> The relative controls' modes.
 */
internal fun midiEncodingsOf(settings: Settings): Map<MidiControl, MidiEncoding> {
	val stored = settings.get(MidiSettings.ENCODINGS_KEY) as? JsonObject ?: return emptyMap()
	val encodings = LinkedHashMap<MidiControl, MidiEncoding>()

	for ((spec, value) in stored) {
		val control = parseMidiControl(spec) as? MidiControl.ControlChange ?: continue
		val encoding = (value as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.let { primitive -> midiEncodingOf(primitive.content) } ?: continue

		if (encoding.isRelative) {
			encodings[control] = encoding
		}
	}

	return encodings
}

/**
 * Sets [control]'s [encoding] (or removes the entry for [MidiEncoding.Absolute]), written sorted by spec.
 *
 * @param Settings                  settings The settings to write.
 * @param MidiControl.ControlChange control  The control change.
 * @param MidiEncoding              encoding The mode it reports in.
 */
internal fun setMidiEncoding(settings: Settings, control: MidiControl.ControlChange, encoding: MidiEncoding) {
	val encodings = LinkedHashMap(midiEncodingsOf(settings))

	if (encoding.isRelative) {
		encodings[control] = encoding
	} else {
		encodings.remove(control)
	}

	val entries = encodings.entries.map { (marked, markedEncoding) -> midiControlToSpec(marked) to JsonPrimitive(markedEncoding.wireName) }.sortedBy { (spec, _) -> spec }

	settings.set(MidiSettings.ENCODINGS_KEY, JsonObject(entries.toMap()))
}

/**
 * The encoder step, in percent, held to [MidiSettings.ENCODER_STEP_RANGE].
 *
 * @param Settings settings The settings to read.
 * @return Double The step.
 */
internal fun encoderStepPercentOf(settings: Settings): Double {
	val range = MidiSettings.ENCODER_STEP_RANGE

	return settings.getDouble(MidiSettings.ENCODER_STEP_KEY)?.takeIf { step -> step.isFinite() }?.coerceIn(range.start.toDouble(), range.endInclusive.toDouble())
		?: MidiSettings.ENCODER_STEP_DEFAULT
}