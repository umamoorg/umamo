package org.umamo.ui.kit.field

import androidx.compose.ui.geometry.Offset
import org.umamo.ui.kit.CursorWrapState
import kotlin.math.ceil

/*
 * Compose-free wrap math for sliders and pads (tested by ControlWrapMathTest and ControlWrapTrackerTest).
 *
 * A wrapping axis tracks a lap shift so the pointer wraps across ends after pushing past by more than the detent.
 */

/**
 * How long pre-warp events may arrive before a warp landing is treated as rejected (e.g. absolute pen mode).
 */
const val WARP_LANDING_HOLD_MILLIS = 100L

/**
 * One axis of a control's travel, in the control's own pixels.
 *
 * @property Float   bandStart The band's low end along the axis: the nearer edge to the axis's origin, whichever end of
 *                             the range sits there.
 * @property Float   travel    The band's length, from one end of the range to the other.
 * @property Boolean wraps     Whether the value wraps past the band's ends instead of stopping at them.
 */
data class ControlWrapAxis(
	val bandStart: Float,
	val travel: Float,
	val wraps: Boolean,
) {
	companion object {
		/** An axis that never wraps, for the slider's cross axis. */
		val CLAMPED = ControlWrapAxis(bandStart = 0f, travel = 1f, wraps = false)
	}
}

/**
 * Computes the updated lap shift for a wrapping axis once its virtual pointer reaches [virtual].
 *
 * @param Float shift     The lap shift before this pointer position.
 * @param Float virtual   The axis's virtual pointer coordinate.
 * @param Float bandStart The band's low end.
 * @param Float travel    The band's length.
 * @param Float detent    How far past an end the pointer pushes before it crosses, in the same pixels.
 * @return Float The lap shift after it.
 */
fun controlWrapShiftAfter(shift: Float, virtual: Float, bandStart: Float, travel: Float, detent: Float): Float {
	val lap = travel + detent

	if (!(lap > 0f)) {
		return shift
	}

	val control = virtual - shift
	val high = bandStart + travel + detent
	val low = bandStart - detent

	return when {
		control > high -> shift + ceil((control - high) / lap) * lap
		control < low -> shift - ceil((low - control) / lap) * lap
		else -> shift
	}
}

/**
 * How far from a warp's landing a fresh event may arrive: half the lap of the smallest wrapping axis, the distance a
 * landing jumps along it.
 *
 * @param ControlWrapAxis horizontal The control's horizontal axis.
 * @param ControlWrapAxis vertical   The control's vertical axis.
 * @param Float           detent     The detent, in pixels.
 * @return Float The reach in pixels; unbounded when neither axis wraps, which never warps.
 */
fun controlWrapReach(horizontal: ControlWrapAxis, vertical: ControlWrapAxis, detent: Float): Float {
	val laps = listOf(horizontal, vertical).filter { axis -> axis.wraps }.map { axis -> axis.travel + detent }

	return (laps.minOrNull() ?: Float.POSITIVE_INFINITY) / 2f
}

/**
 * Per-gesture wrap state for a control that tracks each wrapping axis's lap shift and warps the cursor across crossings.
 *
 * @param Function warp Warps the OS cursor to an absolute screen position and returns where it landed, or null.
 */
internal class ControlWrapTracker(
	warp: (Float, Float) -> Offset?,
) {
	private val cursorWrap = CursorWrapState(warp)
	private var horizontalShift = 0f
	private var verticalShift = 0f

	// False once a landing in this gesture did not hold: the cursor stays where the pointer puts it from then on.
	private var warpsHold = true
	private var warpedAtMillis = 0L

	/**
	 * Where the control reads the pointer for one event of the gesture, the press included: the virtual pointer less
	 * each axis's lap shift.  A crossing warps the cursor there.
	 *
	 * @param Offset          position     The event's pointer position, in the control's pixels.
	 * @param Long            timeMillis   The event's time.
	 * @param ControlWrapAxis horizontal   The control's horizontal axis.
	 * @param ControlWrapAxis vertical     The control's vertical axis.
	 * @param Float           detent       How far past an end the pointer pushes before it crosses, in pixels.
	 * @param Function        screenOrigin The control's top-left on screen, asked only when warping; null before layout.
	 * @return Offset The point the control reads, in its own pixels.
	 */
	fun controlPointOf(
		position: Offset,
		timeMillis: Long,
		horizontal: ControlWrapAxis,
		vertical: ControlWrapAxis,
		detent: Float,
		screenOrigin: () -> Offset?,
	): Offset {
		val reach = controlWrapReach(horizontal, vertical, detent)
		val staleLanding = cursorWrap.resolveArrival(position, reach)
		var raw = position

		// Hold at the landing while waiting for post-warp events; abandon warping after the hold timeout.
		if (staleLanding != null) {
			if (timeMillis - warpedAtMillis > WARP_LANDING_HOLD_MILLIS) {
				cursorWrap.abandonPendingWarp()
				warpsHold = false
			} else {
				raw = staleLanding
			}
		}

		val virtual = cursorWrap.virtualPointer(raw)
		val nextHorizontalShift = if (horizontal.wraps) controlWrapShiftAfter(horizontalShift, virtual.x, horizontal.bandStart, horizontal.travel, detent) else 0f
		val nextVerticalShift = if (vertical.wraps) controlWrapShiftAfter(verticalShift, virtual.y, vertical.bandStart, vertical.travel, detent) else 0f
		val horizontalCrossed = nextHorizontalShift != horizontalShift
		val verticalCrossed = nextVerticalShift != verticalShift
		horizontalShift = nextHorizontalShift
		verticalShift = nextVerticalShift
		val control = Offset(virtual.x - horizontalShift, virtual.y - verticalShift)

		if ((horizontalCrossed || verticalCrossed) && warpsHold) {
			// The cursor goes where the control now reads it on a crossed axis and stays put on the other.
			val target = Offset(if (horizontalCrossed) control.x else raw.x, if (verticalCrossed) control.y else raw.y)
			val landed = cursorWrap.warpTo(raw, target, screenOrigin())

			if (landed != null) {
				warpedAtMillis = timeMillis
			}
		}

		return control
	}
}