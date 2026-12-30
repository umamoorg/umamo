package org.umamo.ui.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Maximum gap between two presses that still counts as a double click.  Shared across callers so timing is
 * consistent in every panel.
 */
private const val DOUBLE_CLICK_MILLIS = 300L

/**
 * The press-to-press timing behind every double click in the editor.  Pure state with no Compose types:
 * [singleOrDoubleClick] runs on it, and a gesture that cannot use that modifier (the workspace tabs, whose
 * double click shares a gesture with a reorder drag) calls it from its own pointer loop.
 *
 * Only two consecutive unmodified presses pair.  A modified press (one carrying a selection modifier) is
 * its own action, such as toggling a row in or out of the selection, so it never completes a double click
 * and never arms one.
 *
 * @param Long windowMillis The double-click window in milliseconds, inclusive.
 */
class DoubleClickTracker(private val windowMillis: Long = DOUBLE_CLICK_MILLIS) {
	/** The uptime of the press waiting for its second half, or null when none is pending. */
	private var pendingPressUptime: Long? = null

	/**
	 * Records a press and reports whether it completes a double click.  A completed double clears the
	 * pending press, so a third quick press starts a fresh single rather than a second double.
	 *
	 * @param Long    uptimeMillis The press's event time.
	 * @param Boolean modified     Whether the press carries a selection modifier.
	 * @return Boolean True when this press is the second half of a double click.
	 */
	fun registerPress(uptimeMillis: Long, modified: Boolean = false): Boolean {
		val pending = pendingPressUptime

		if (modified) {
			pendingPressUptime = null

			return false
		}

		if (pending != null && uptimeMillis - pending <= windowMillis) {
			pendingPressUptime = null

			return true
		}

		pendingPressUptime = uptimeMillis

		return false
	}

	/**
	 * Forgets the pending press, so the next press starts fresh.  For a press that turned into something
	 * other than a click, such as a drag.
	 */
	fun reset() {
		pendingPressUptime = null
	}
}

/**
 * Detects single and double clicks, firing [onSingle] immediately on press so a double click runs
 * [onSingle] followed by [onDouble].
 *
 * Modified presses (Ctrl, Meta, or Shift) always invoke [onSingle] so repeated Ctrl-clicks toggle rather
 * than triggering [onDouble].  Ignores secondary and already-consumed presses, and uses raw `pointerInput`
 * so keyboard focus stays on the shell root.
 *
 * @param Function onSingle          Called on a primary press that is not the second half of a double click.
 * @param Function onDouble          Called on a second unmodified primary press within [doubleClickMillis].
 * @param Boolean  enabled           Whether presses are handled at all.
 * @param Long     doubleClickMillis The double-click window in milliseconds.
 * @param Boolean  consumePress      Whether handled presses are consumed.
 * @return Modifier The modifier with the press-timing detector attached.
 */
@Composable
fun Modifier.singleOrDoubleClick(
	onSingle: (PointerKeyboardModifiers) -> Unit,
	onDouble: () -> Unit,
	enabled: Boolean = true,
	doubleClickMillis: Long = DOUBLE_CLICK_MILLIS,
	consumePress: Boolean = false,
): Modifier {
	// The pointer loop restarts only when the window changes, so it would otherwise keep the lambdas of the
	// composition it started in; read the latest through these (matching the kit Slider).
	val currentOnSingle by rememberUpdatedState(onSingle)
	val currentOnDouble by rememberUpdatedState(onDouble)

	if (!enabled) {
		return this
	}

	return this.pointerInput(doubleClickMillis, consumePress) {
		val tracker = DoubleClickTracker(doubleClickMillis)
		awaitPointerEventScope {
			while (true) {
				val event = awaitPointerEvent()

				if (
					event.type != PointerEventType.Press ||
					event.buttons.isSecondaryPressed ||
					event.changes.any { change -> change.isConsumed }
				) {
					continue
				}

				val modifiers = event.keyboardModifiers
				val modified = modifiers.isCtrlPressed || modifiers.isMetaPressed || modifiers.isShiftPressed

				if (tracker.registerPress(event.changes.first().uptimeMillis, modified)) {
					currentOnDouble()
				} else {
					currentOnSingle(modifiers)
				}

				if (consumePress) {
					event.changes.forEach { change -> change.consume() }
				}
			}
		}
	}
}