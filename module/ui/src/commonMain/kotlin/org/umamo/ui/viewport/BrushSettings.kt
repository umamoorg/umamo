package org.umamo.ui.viewport

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import org.umamo.edit.BrushKind
import org.umamo.edit.ProportionalFalloff
import org.umamo.settings.Settings

private const val SIZE = "size"
private const val STRENGTH = "strength"
private const val FALLOFF = "falloff"
private const val SELECTED_ONLY = "selectedOnly"
private const val CONNECTED_ONLY = "connectedOnly"
private const val LOCK_BORDERS = "lockBorders"

/**
 * How one brush paints.  Every brush has its own, kept in the application settings.
 *
 * @property Float               size          The radius of the brush's ring in screen pixels.
 * @property Float               strength      How much of its full effect the brush has, from 0 to 1.
 * @property ProportionalFalloff falloff       How the effect fades from the middle of the brush to its ring.
 * @property Boolean             selectedOnly  Whether only selected points are moved.
 * @property Boolean             connectedOnly Whether only points joined to the one nearest the pointer are moved.
 * @property Boolean             lockBorders   Whether points on the border of a mesh or lattice stay in place.  Only a
 *                                             brush that [canLockBorders] has this setting.
 */
internal data class BrushSettings(
	val size: Float,
	val strength: Float,
	val falloff: ProportionalFalloff,
	val selectedOnly: Boolean = false,
	val connectedOnly: Boolean = false,
	val lockBorders: Boolean = false,
) {
	/**
	 * These settings with the size and the strength held to their ranges.
	 *
	 * @return BrushSettings The settings in range.
	 */
	fun inRange(): BrushSettings =
		copy(
			size = size.coerceIn(ViewportSettings.BRUSH_SIZE_RANGE),
			strength = strength.coerceIn(ViewportSettings.BRUSH_STRENGTH_RANGE),
		)
}

/** Whether the brush has a Lock Borders setting. */
internal val BrushKind.canLockBorders: Boolean
	get() =
		when (this) {
			BrushKind.Smooth -> true
			BrushKind.Grab, BrushKind.Push, BrushKind.Pinch -> false
		}

/**
 * Reads [brush]'s settings.  A value the user's file has out of range or of the wrong type reads as the bundled one.
 *
 * @param Settings  settings The application settings.
 * @param BrushKind brush    The brush.
 * @return BrushSettings Its settings.
 */
internal fun brushSettingsOf(settings: Settings, brush: BrushKind): BrushSettings {
	/**
	 * Reads one switch.
	 *
	 * @param String setting The setting's own name.
	 * @return Boolean Whether it is on.
	 */
	fun readSwitch(setting: String): Boolean = readUsable(settings, ViewportSettings.brushKey(brush, setting)) { stored -> stored.takeUnless { it.isString }?.booleanOrNull }

	return BrushSettings(
		size = readNumber(settings, ViewportSettings.brushKey(brush, SIZE), ViewportSettings.BRUSH_SIZE_RANGE),
		strength = readNumber(settings, ViewportSettings.brushKey(brush, STRENGTH), ViewportSettings.BRUSH_STRENGTH_RANGE),
		falloff = readUsable(settings, ViewportSettings.brushKey(brush, FALLOFF)) { stored -> falloffNamed(stored.content) },
		selectedOnly = readSwitch(SELECTED_ONLY),
		connectedOnly = readSwitch(CONNECTED_ONLY),
		lockBorders = brush.canLockBorders && readSwitch(LOCK_BORDERS),
	)
}

/**
 * Reads the size of Circle select's ring, by the same rule as a brush's.
 *
 * @param Settings settings The application settings.
 * @return Float The radius in screen pixels.
 */
internal fun circleSelectSizeOf(settings: Settings): Float = readNumber(settings, ViewportSettings.CIRCLE_SELECT_SIZE_KEY, ViewportSettings.BRUSH_SIZE_RANGE)

/**
 * Reads one value, the user's if it can be used and the bundled one if not.
 *
 * @param Settings settings The application settings.
 * @param String   key      The setting's key.
 * @param Function parse    Turns the stored value into the setting's, or null when it cannot be used.
 * @return T The value.
 */
private fun <T : Any> readUsable(settings: Settings, key: String, parse: (JsonPrimitive) -> T?): T {
	val usable = listOf(settings.get(key), settings.getDefault(key)).firstNotNullOfOrNull { stored -> (stored as? JsonPrimitive)?.let(parse) }

	return usable ?: error("defaultSettings.json has no usable value for $key")
}

/**
 * Reads one number.
 *
 * @param Settings                 settings The application settings.
 * @param String                   key      The setting's key.
 * @param ClosedFloatingPointRange range    The values that can be used.
 * @return Float The number.
 */
private fun readNumber(settings: Settings, key: String, range: ClosedFloatingPointRange<Float>): Float =
	readUsable(settings, key) { stored -> stored.takeUnless { it.isString }?.doubleOrNull?.toFloat()?.takeIf { number -> number in range } }

/**
 * Writes what differs between two versions of [brush]'s settings, so a value nobody changed keeps following the bundled
 * one.
 *
 * @param Settings      settings The application settings.
 * @param BrushKind     brush    The brush.
 * @param BrushSettings before   The settings as last read or written.
 * @param BrushSettings after    The settings to store.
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
 * [brush]'s settings as they are stored, by each setting's own name.
 *
 * @param BrushKind     brush  The brush.
 * @param BrushSettings values Its settings.
 * @return Map The stored values.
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
	}