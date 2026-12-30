package org.umamo.ui.kit

import androidx.compose.ui.geometry.Offset
import java.awt.MouseInfo
import java.awt.Robot
import kotlin.math.roundToInt

/** Shared AWT Robot for cursor warps, or null when headless or denied low-level input control. */
private val cursorWarpRobot: Robot? by lazy {
	try {
		Robot()
	} catch (error: Exception) {
		// AWTException (incl. headless), SecurityException, or HeadlessException - warp is unavailable.
		null
	}
}

/**
 * Warps the OS cursor to the requested screen pixel via AWT Robot and reads back the actual landed
 * position via MouseInfo so wrap compensation accounts for rounding, clamping, and HiDPI scaling.
 *
 * @param Float screenX The requested absolute screen x in pixels.
 * @param Float screenY The requested absolute screen y in pixels.
 * @return Offset? The actual landed screen position, or null when no Robot is available.
 */
actual fun warpCursor(screenX: Float, screenY: Float): Offset? {
	val robot = cursorWarpRobot ?: return null
	robot.mouseMove(screenX.roundToInt(), screenY.roundToInt())
	// Fall back to the rounded request when MouseInfo is unavailable (e.g. headless edge cases).
	val landed = MouseInfo.getPointerInfo()?.location ?: return Offset(screenX.roundToInt().toFloat(), screenY.roundToInt().toFloat())

	return Offset(landed.x.toFloat(), landed.y.toFloat())
}