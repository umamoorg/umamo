package org.umamo.runtime.modifier

import kotlin.math.roundToInt

/**
 * Schema for a modifier kind's setting: its storage key, default value, and allowed domain.
 *
 * Modifier kinds should read settings via [readFrom] rather than directly from stored maps, since values written by
 * another version or hand-edited files may be out of range or have an unexpected type.
 */
sealed interface ModifierSetting<out TValue : Any> {
	/** Storage key in [ObjectModifier.settings], unique within its kind. */
	val name: String

	/** Default value used when no valid value is stored. */
	val default: TValue

	/** Whether [default] satisfies this setting's constraints. */
	val allowsDefault: Boolean

	/**
	 * Coerces [stored] to the nearest allowed value.
	 *
	 * @param ModifierValue stored The raw stored value.
	 * @return TValue? The coerced value, or null when [stored] has an incompatible type or names an unknown option.
	 */
	fun valueOf(stored: ModifierValue): TValue?

	/**
	 * Reads this setting's validated value from [settings] without mutating the map.
	 *
	 * @param Map<String, ModifierValue> settings The modifier's stored settings.
	 * @return TValue The coerced value, or [default] when absent or unreadable.
	 */
	fun readFrom(settings: Map<String, ModifierValue>): TValue = settings[name]?.let { stored -> valueOf(stored) } ?: default

	/**
	 * An integer setting.
	 *
	 * @property String   name    The storage key.
	 * @property Int      default The default value.
	 * @property IntRange range   The inclusive allowed range.
	 */
	data class Whole(
		override val name: String,
		override val default: Int,
		val range: IntRange = Int.MIN_VALUE..Int.MAX_VALUE,
	) : ModifierSetting<Int> {
		override val allowsDefault: Boolean get() = default in range

		override fun valueOf(stored: ModifierValue): Int? = finiteNumber(stored)?.roundToInt()?.coerceIn(range)
	}

	/**
	 * A floating-point setting.
	 *
	 * @property String                           name    The storage key.
	 * @property Double                           default The default value.
	 * @property ClosedFloatingPointRange<Double> range   The inclusive allowed range.
	 */
	data class Decimal(
		override val name: String,
		override val default: Double,
		val range: ClosedFloatingPointRange<Double> = -Double.MAX_VALUE..Double.MAX_VALUE,
	) : ModifierSetting<Double> {
		override val allowsDefault: Boolean get() = default in range

		override fun valueOf(stored: ModifierValue): Double? = finiteNumber(stored)?.coerceIn(range)
	}

	/**
	 * A boolean setting.
	 *
	 * @property String  name    The storage key.
	 * @property Boolean default The default value.
	 */
	data class Toggle(
		override val name: String,
		override val default: Boolean,
	) : ModifierSetting<Boolean> {
		override val allowsDefault: Boolean get() = true

		override fun valueOf(stored: ModifierValue): Boolean? = (stored as? ModifierValue.Toggle)?.value
	}

	/**
	 * An enumeration setting backed by a fixed list of option identifiers.
	 *
	 * @property String       name    The storage key.
	 * @property String       default The default option identifier.
	 * @property List<String> options Allowed option identifiers in display order.
	 */
	data class Choice(
		override val name: String,
		override val default: String,
		val options: List<String>,
	) : ModifierSetting<String> {
		override val allowsDefault: Boolean get() = default in options

		override fun valueOf(stored: ModifierValue): String? = (stored as? ModifierValue.Text)?.value?.takeIf { option -> option in options }
	}
}

/**
 * Extracts a finite numeric value from [stored].
 *
 * @param ModifierValue stored The raw stored value.
 * @return Double? The finite number, or null when [stored] is not a number or is non-finite.
 */
private fun finiteNumber(stored: ModifierValue): Double? = (stored as? ModifierValue.Number)?.value?.takeIf { number -> number.isFinite() }