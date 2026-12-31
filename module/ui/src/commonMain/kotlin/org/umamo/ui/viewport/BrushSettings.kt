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
	 * Reads one value, the user's if it can be used and the bundled one if not.
	 *
	 * @param String   setting The setting's own name.
	 * @param Function parse   Turns the stored value into the setting's, or null when it cannot be used.
	 * @return T The value.
	 */
	fun <T : Any> read(setting: String, parse: (JsonPrimitive) -> T?): T {
		val key = ViewportSettings.brushKey(brush, setting)
		val usable = listOf(settings.get(key), settings.getDefault(key)).firstNotNullOfOrNull { stored -> (stored as? JsonPrimitive)?.let(parse) }

		return usable ?: error("defaultSettings.json has no usable value for $key")
	}

	/**
	 * Reads one number.
	 *
	 * @param String                   setting The setting's own name.
	 * @param ClosedFloatingPointRange range   The values that can be used.
	 * @return Float The number.
	 */
	fun readNumber(setting: String, range: ClosedFloatingPointRange<Float>): Float =
		read(setting) { stored -> stored.takeUnless { it.isString }?.doubleOrNull?.toFloat()?.takeIf { number -> number in range } }

	/**
	 * Reads one switch.
	 *
	 * @param String setting The setting's own name.
	 * @return Boolean Whether it is on.
	 */
	fun readSwitch(setting: String): Boolean = read(setting) { stored -> stored.takeUnless { it.isString }?.booleanOrNull }

	return BrushSettings(
		size = readNumber(SIZE, ViewportSettings.BRUSH_SIZE_RANGE),
		strength = readNumber(STRENGTH, ViewportSettings.BRUSH_STRENGTH_RANGE),
		falloff = read(FALLOFF) { stored -> falloffNamed(stored.content) },
		selectedOnly = readSwitch(SELECTED_ONLY),
		connectedOnly = readSwitch(CONNECTED_ONLY),
		lockBorders = brush.canLockBorders && readSwitch(LOCK_BORDERS),
	)
}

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