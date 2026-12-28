package org.umamo.editor.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import org.umamo.settings.Settings

/**
 * Restores the saved window geometry and placement from `interface.window.*`, defaulting to 1280×800
 * floating at the platform default position.
 *
 * @return WindowState The starting window state.
 */
fun Settings.savedWindowState(): WindowState {
	val width = (getDouble("interface.window.width") ?: 1280.0).dp
	val height = (getDouble("interface.window.height") ?: 800.0).dp
	val x = getDouble("interface.window.x")
	val y = getDouble("interface.window.y")
	val position = if (x != null && y != null) WindowPosition(x.dp, y.dp) else WindowPosition.PlatformDefault
	val placement =
		when (getString("interface.window.placement")) {
			"maximized" -> WindowPlacement.Maximized
			"fullscreen" -> WindowPlacement.Fullscreen
			else -> WindowPlacement.Floating
		}

	return WindowState(placement = placement, size = DpSize(width, height), position = position)
}

/**
 * Persists [state] to `interface.window.*`.  Size and position are saved only while floating so
 * maximized/fullscreen bounds do not overwrite the restore geometry.
 *
 * @param WindowState state The window state to persist.
 */
fun Settings.saveWindowState(state: WindowState) {
	setString(
		"interface.window.placement",
		when (state.placement) {
			WindowPlacement.Maximized -> "maximized"
			WindowPlacement.Fullscreen -> "fullscreen"
			WindowPlacement.Floating -> "floating"
		},
	)

	if (state.placement == WindowPlacement.Floating) {
		setDouble("interface.window.width", state.size.width.value.toDouble())
		setDouble("interface.window.height", state.size.height.value.toDouble())
		val position = state.position

		if (position is WindowPosition.Absolute) {
			setDouble("interface.window.x", position.x.value.toDouble())
			setDouble("interface.window.y", position.y.value.toDouble())
		}
	}
}