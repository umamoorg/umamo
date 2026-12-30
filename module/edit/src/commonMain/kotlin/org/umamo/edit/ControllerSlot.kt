package org.umamo.edit

import org.umamo.runtime.eval.wrapOrClamp
import org.umamo.runtime.model.Parameter

/**
 * Number of 1-based controller slots (docs/format/UMA.md § 7.4, `controllerSlots`).  Fixed so the keybindings
 * page lists a fixed set of entries.
 */
const val CONTROLLER_SLOT_COUNT = 20

/**
 * Maps a normalized control [position] to a value in [parameter]'s range.  Centers on `parameter.default`
 * (piecewise linear) when it lies strictly inside the range on a non-repeating parameter; otherwise spans linearly.
 *
 * @param Parameter parameter The parameter on the control's slot.
 * @param Float     position  Control position in `[0, 1]`, with 0.5 at center.
 * @return Float The value, clamped to the parameter's range.
 */
fun controllerValueOf(parameter: Parameter, position: Float): Float {
	val low = minOf(parameter.min, parameter.max)
	val high = maxOf(parameter.min, parameter.max)
	val along = position.coerceIn(0f, 1f)
	val centered = !parameter.repeat && parameter.default > low && parameter.default < high
	val value =
		when {
			!centered -> low + (high - low) * along
			along <= 0.5f -> low + (parameter.default - low) * (along / 0.5f)
			else -> parameter.default + (high - parameter.default) * ((along - 0.5f) / 0.5f)
		}

	return value.coerceIn(low, high)
}

/**
 * Adjusts [parameter] by a relative encoder step [amount] from [current].  Repeating parameters wrap across
 * bounds; non-repeating parameters clamp.
 *
 * @param Parameter parameter The parameter on the encoder's slot.
 * @param Float     current   The current parameter value.
 * @param Float     amount    Turn delta as a fraction of the range, positive upward.
 * @return Float The updated value, inside the parameter's range.
 */
fun nudgedValueOf(parameter: Parameter, current: Float, amount: Float): Float {
	val low = minOf(parameter.min, parameter.max)
	val high = maxOf(parameter.min, parameter.max)
	val nudged = current + amount * (high - low)

	return if (parameter.repeat) parameter.wrapOrClamp(nudged) else nudged.coerceIn(low, high)
}