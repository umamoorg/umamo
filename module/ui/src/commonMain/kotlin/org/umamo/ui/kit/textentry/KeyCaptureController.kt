package org.umamo.ui.kit.textentry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Supplies the [KeyCaptureController] shared with capturing controls beneath it.  Defaults to a
 * standalone instance for controls without a coordinating host.
 */
val LocalKeyCapture = staticCompositionLocalOf { KeyCaptureController() }

/**
 * Coordinates a control capturing the next key press (such as the keybindings chord chip) with a
 * host that runs its own keyboard dispatch.
 *
 * Because the host previews keys before focused controls see them, it stands aside while a capture
 * is active so the control owns every key, including Escape.  Uses a count so overlapping end/begin
 * calls from two controls in the same pass do not drop the active state.
 */
class KeyCaptureController {
	private var liveCaptures by mutableIntStateOf(0)

	/** Whether a control is capturing key presses now. */
	val active: Boolean
		get() = liveCaptures > 0

	/** Marks a capture as begun; pair every call with one [end]. */
	fun begin() {
		liveCaptures++
	}

	/** Marks a capture as over, whether it bound a key or was cancelled. */
	fun end() {
		liveCaptures = (liveCaptures - 1).coerceAtLeast(0)
	}
}