package org.umamo.ui.input.midi

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.umamo.settings.Settings

/**
 * The settings keys for MIDI input.  The defaults are kept in step with defaultSettings.json; these constants are
 * the fallback for a missing or unreadable value.
 */
internal object MidiSettings {
	/** The prefix every MIDI input key shares. */
	const val NAMESPACE = "input.midi."

	/** Whether the editor listens to MIDI devices at all.  Off until the rigger turns it on. */
	const val ENABLED_KEY = "input.midi.enabled"

	/**
	 * The names of the input ports the rigger unticked, as a JSON array of strings.  Only the unticked ones are
	 * listed, so a device plugged in for the first time is listened to.
	 */
	const val DISABLED_PORTS_KEY = "input.midi.disabledPorts"

	/**
	 * How each control change marked as a relative encoder reports its turns, as a JSON object of control spec
	 * ([midiControlToSpec]) to [MidiEncoding.wireName].  A control the object does not name reports where it stands.
	 * Kept per control rather than per bind: it is how the hardware sends, wherever the knob is bound.
	 */
	const val ENCODINGS_KEY = "input.midi.encodings"

	/** How far one click of a relative encoder moves a parameter, as a percent of the parameter's range. */
	const val ENCODER_STEP_KEY = "input.midi.encoderStepPercent"

	/**
	 * Off: on Windows a port one application opens is closed to every other, so the editor never takes a device
	 * nobody asked it to.
	 */
	const val ENABLED_DEFAULT = false

	/** One percent: a 24-click encoder crosses a parameter's whole range in about four turns at its slowest. */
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
 * The control changes marked as relative encoders.  An entry naming no control change, or a mode this build does not
 * know, reads as nothing, so a hand-edited or newer file leaves those knobs absolute rather than failing.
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
 * Marks [control] with [encoding]; [MidiEncoding.Absolute] takes the mark off.  The object is written sorted by spec,
 * so the file does not change with the order the knobs were marked in.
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