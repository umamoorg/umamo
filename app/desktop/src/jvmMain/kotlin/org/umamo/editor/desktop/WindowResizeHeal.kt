package org.umamo.editor.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.awt.event.ComponentEvent
import javax.swing.JFrame
import javax.swing.Timer

/*
 * On Windows, cancelling a resize with Escape restores the window rect without dispatching
 * componentResized, leaving Compose stuck at the dragged size.  This watchdog detects the
 * rootPane/frame mismatch and replays validation and the resize event.
 */

/** How often the heal watchdog compares the frame's bounds against its laid-out root pane. */
private const val HEAL_CHECK_INTERVAL_MILLIS = 250

/**
 * Polls [window]'s root pane against its expected bounds and replays layout + `COMPONENT_RESIZED`
 * when a resize notification was lost.
 *
 * @param JFrame window The host window to watch and heal.
 */
@Composable
fun WindowResizeHeal(window: JFrame) {
	DisposableEffect(window) {
		val healTimer =
			Timer(HEAL_CHECK_INTERVAL_MILLIS) {
				if (!window.isShowing) {
					return@Timer
				}

				val insets = window.insets
				val expectedWidth = window.width - insets.left - insets.right
				val expectedHeight = window.height - insets.top - insets.bottom
				val rootPane = window.rootPane

				if (expectedWidth > 0 &&
					expectedHeight > 0 &&
					(rootPane.width != expectedWidth || rootPane.height != expectedHeight)
				) {
					// Replay what a real resize event does: layout first so the scene and every Swing
					// child match the true bounds, then the window-level event so Compose's listener
					// re-reads the (already correct) width/height into WindowState.
					window.invalidate()
					window.validate()
					window.dispatchEvent(ComponentEvent(window, ComponentEvent.COMPONENT_RESIZED))
				}
			}
		healTimer.start()
		onDispose { healTimer.stop() }
	}
}