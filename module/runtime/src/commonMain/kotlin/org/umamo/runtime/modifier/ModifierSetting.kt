package org.umamo.runtime.modifier

import kotlin.math.roundToInt

/**
 * One setting of a modifier kind: the name it is stored under, its default, and the values it allows.
 *
 * A kind reads its settings with [readFrom] and never from the stored values, which another version of the kind, or a
 * file edited by hand, may have written.
 */
sealed interface ModifierSetting<out TValue : Any> {
	/** The name the setting is stored under in [ObjectModifier.settings], unique within its kind. */
	val name: String

	/** The value of a modifier that stores none. */
	val default: TValue

	/** Whether the setting allows its own [default]. */
	val allowsDefault: Boolean

	/**
	 * The allowed value nearest to a stored one.
	 *
	 * @param ModifierValue stored The stored value.
	 * @return TValue? The value, or null when the stored one is of another type or names no option.
	 */
	fun valueOf(stored: ModifierValue): TValue?

	/**
	 * The setting's value in a modifier's settings, always one the setting allows.  The stored settings stay as they are.
	 *
	 * @param Map<String, ModifierValue> settings The modifier's stored settings.
	 * @return TValue The value, or [default] when the settings have none that can be read.
	 */
	fun readFrom(settings: Map<String, ModifierValue>): TValue = settings[name]?.let { stored -> valueOf(stored) } ?: default

	/**
	 * A whole number.
	 *
	 * @property String   name    The name it is stored under.
	 * @property Int      default The default.
	 * @property IntRange range   The allowed numbers.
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
	 * A decimal number.
	 *
	 * @property String                           name    The name it is stored under.
	 * @property Double                           default The default.
	 * @property ClosedFloatingPointRange<Double> range   The allowed numbers.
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
	 * A switch.
	 *
	 * @property String  name    The name it is stored under.
	 * @property Boolean default The default.
	 */
	data class Toggle(
		override val name: String,
		override val default: Boolean,
	) : ModifierSetting<Boolean> {
		override val allowsDefault: Boolean get() = true

		override fun valueOf(stored: ModifierValue): Boolean? = (stored as? ModifierValue.Toggle)?.value
	}

	/**
	 * One of a fixed list of options.
	 *
	 * @property String       name    The name it is stored under.
	 * @property String       default The default option.
	 * @property List<String> options The options by the name each is stored as, in the order they are shown.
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
 * The number in a stored value.
 *
 * @param ModifierValue stored The stored value.
 * @return Double? The number, or null when the value is not a number or not a finite one.
 */
private fun finiteNumber(stored: ModifierValue): Double? = (stored as? ModifierValue.Number)?.value?.takeIf { number -> number.isFinite() }