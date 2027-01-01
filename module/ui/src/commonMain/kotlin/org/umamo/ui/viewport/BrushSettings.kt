package org.umamo.ui.viewport

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import org.umamo.edit.BrushKind
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.brush.choiceKey
import org.umamo.edit.brush.relaxMethodOf
import org.umamo.edit.canLockBorders
import org.umamo.edit.hasRelaxMethods
import org.umamo.settings.Settings

private const val SIZE = "size"
private const val STRENGTH = "strength"
private const val FALLOFF = "falloff"
private const val SELECTED_ONLY = "selectedOnly"
private const val CONNECTED_ONLY = "connectedOnly"
private const val LOCK_BORDERS = "lockBorders"
private const val RELAX_METHOD = "method"

/**
 * Per-brush sculpting parameters persisted in application settings.
 *
 * @property Float               size          Brush ring radius in screen pixels.
 * @property Float               strength      Effect strength, from 0 to 1.
 * @property ProportionalFalloff falloff       Falloff curve from brush center to ring edge.
 * @property Boolean             selectedOnly  Whether to affect only selected points.
 * @property Boolean             connectedOnly Whether to affect only points connected to the nearest vertex.
 * @property Boolean             lockBorders   Whether to pin mesh or lattice border points.  Only used when
 *                                             [canLockBorders] is true.
 * @property RelaxMethod         relaxMethod   How the brush relaxes points.  Only used when [hasRelaxMethods] is true.
 */
internal data class BrushSettings(
	val size: Float,
	val strength: Float,
	val falloff: ProportionalFalloff,
	val selectedOnly: Boolean = false,
	val connectedOnly: Boolean = false,
	val lockBorders: Boolean = false,
	val relaxMethod: RelaxMethod = RelaxMethod.Laplacian,
) {
	/**
	 * Returns a copy with [size] and [strength] clamped to their valid ranges.
	 *
	 * @return BrushSettings The clamped settings.
	 */
	fun inRange(): BrushSettings =
		copy(
			size = size.coerceIn(ViewportSettings.BRUSH_SIZE_RANGE),
			strength = strength.coerceIn(ViewportSettings.BRUSH_STRENGTH_RANGE),
		)
}

/**
 * Reads [brush]'s settings, falling back to the bundled default for any out-of-range or invalid user value.
 *
 * @param Settings  settings The application settings.
 * @param BrushKind brush    The brush to read.
 * @return BrushSettings The resolved brush settings.
 */
internal fun brushSettingsOf(settings: Settings, brush: BrushKind): BrushSettings {
	/**
	 * Reads a boolean setting by its short name.
	 *
	 * @param String setting The setting's short name.
	 * @return Boolean The resolved boolean value.
	 */
	fun readSwitch(setting: String): Boolean = readUsable(settings, ViewportSettings.brushKey(brush, setting)) { stored -> stored.takeUnless { it.isString }?.booleanOrNull }

	return BrushSettings(
		size = readNumber(settings, ViewportSettings.brushKey(brush, SIZE), ViewportSettings.BRUSH_SIZE_RANGE),
		strength = readNumber(settings, ViewportSettings.brushKey(brush, STRENGTH), ViewportSettings.BRUSH_STRENGTH_RANGE),
		falloff = readUsable(settings, ViewportSettings.brushKey(brush, FALLOFF)) { stored -> falloffNamed(stored.content) },
		selectedOnly = readSwitch(SELECTED_ONLY),
		connectedOnly = readSwitch(CONNECTED_ONLY),
		lockBorders = brush.canLockBorders && readSwitch(LOCK_BORDERS),
		relaxMethod = if (brush.hasRelaxMethods) readUsable(settings, ViewportSettings.brushKey(brush, RELAX_METHOD)) { stored -> relaxMethodOf(stored.content) } else RelaxMethod.Laplacian,
	)
}

/**
 * Reads the Circle select ring radius, falling back to the bundled default if invalid.
 *
 * @param Settings settings The application settings.
 * @return Float The ring radius in screen pixels.
 */
internal fun circleSelectSizeOf(settings: Settings): Float = readNumber(settings, ViewportSettings.CIRCLE_SELECT_SIZE_KEY, ViewportSettings.BRUSH_SIZE_RANGE)

/**
 * Reads a setting value, preferring the user layer and falling back to the bundled default when missing or invalid.
 *
 * @param Settings settings The application settings.
 * @param String   key      The settings key.
 * @param Function parse    Parses a JSON primitive into the setting value, or returns null if invalid.
 * @return T The resolved value.
 */
private fun <T : Any> readUsable(settings: Settings, key: String, parse: (JsonPrimitive) -> T?): T {
	val usable = listOf(settings.get(key), settings.getDefault(key)).firstNotNullOfOrNull { stored -> (stored as? JsonPrimitive)?.let(parse) }

	return usable ?: error("defaultSettings.json has no usable value for $key")
}

/**
 * Reads a float setting clamped to [range].
 *
 * @param Settings                 settings The application settings.
 * @param String                   key      The settings key.
 * @param ClosedFloatingPointRange range    The valid value range.
 * @return Float The resolved value.
 */
private fun readNumber(settings: Settings, key: String, range: ClosedFloatingPointRange<Float>): Float =
	readUsable(settings, key) { stored -> stored.takeUnless { it.isString }?.doubleOrNull?.toFloat()?.takeIf { number -> number in range } }

/**
 * Writes only the settings that changed between [before] and [after] so untouched keys continue to
 * inherit bundled defaults.
 *
 * @param Settings      settings The application settings.
 * @param BrushKind     brush    The brush being updated.
 * @param BrushSettings before   The previously read or written settings.
 * @param BrushSettings after    The new settings to persist.
 */
internal fun writeBrushSettings(settings: Settings, brush: BrushKind, before: BrushSettings, after: BrushSettings) {
	val storedBefore = storedValuesOf(brush, before)

	for ((setting, value) in storedValuesOf(brush, after)) {
		if (value != storedBefore[setting]) {
			settings.set(ViewportSettings.brushKey(brush, setting), value)
		}
	}
}

/**
 * Serializes [brush]'s settings into JSON primitives keyed by short setting name.
 *
 * @param BrushKind     brush  The brush.
 * @param BrushSettings values The settings to serialize.
 * @return Map Map of short setting names to JSON primitives.
 */
private fun storedValuesOf(brush: BrushKind, values: BrushSettings): Map<String, JsonPrimitive> =
	buildMap {
		put(SIZE, JsonPrimitive(values.size))
		put(STRENGTH, JsonPrimitive(values.strength))
		put(FALLOFF, JsonPrimitive(falloffWireName(values.falloff)))
		put(SELECTED_ONLY, JsonPrimitive(values.selectedOnly))
		put(CONNECTED_ONLY, JsonPrimitive(values.connectedOnly))

		if (brush.canLockBorders) {
			put(LOCK_BORDERS, JsonPrimitive(values.lockBorders))
		}

		if (brush.hasRelaxMethods) {
			put(RELAX_METHOD, JsonPrimitive(values.relaxMethod.choiceKey))
		}
	}