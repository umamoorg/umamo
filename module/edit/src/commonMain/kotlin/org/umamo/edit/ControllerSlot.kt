package org.umamo.edit

import org.umamo.runtime.eval.wrapOrClamp
import org.umamo.runtime.model.Parameter

/**
 * How many controller slots there are.  A parameter follows one slot at most, numbered from 1 to this, and a knob or
 * slider bound to a slot moves every parameter on it (docs/format/UMA.md § 7.4, `controllerSlots`).  Fixed, so the
 * keybindings page lists each slot as an entry of its own.
 */
const val CONTROLLER_SLOT_COUNT = 20

/**
 * The value a knob or slider sets [parameter] to from where it stands.  The control's middle lands on the parameter's
 * default whenever the default lies inside the range, linear on each side, so a centered knob rests the parameter;
 * otherwise (a repeating parameter, which has no rest in the middle, or a default at either end) the control spans the
 * range evenly.  The control's ends are always the range's ends.
 *
 * @param Parameter parameter The parameter on the control's slot.
 * @param Float     position  Where the control stands, from 0 at its lowest to 1 at its highest, 0.5 at its center.
 * @return Float The value, inside the parameter's range.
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
 * The value an endless encoder on [parameter]'s slot turns it to from [current].  A click is the same change anywhere in
 * the range, since an encoder has no middle to rest on.  A repeating parameter wraps round past either end, so an
 * encoder can spin it; any other stops at the end it reaches.
 *
 * @param Parameter parameter The parameter on the encoder's slot.
 * @param Float     current   Its value now, the turn so far included.
 * @param Float     amount    How far the encoder turned, as a share of the range, positive upward.
 * @return Float The value, inside the parameter's range.
 */
fun nudgedValueOf(parameter: Parameter, current: Float, amount: Float): Float {
	val low = minOf(parameter.min, parameter.max)
	val high = maxOf(parameter.min, parameter.max)
	val nudged = current + amount * (high - low)

	return if (parameter.repeat) parameter.wrapOrClamp(nudged) else nudged.coerceIn(low, high)
}