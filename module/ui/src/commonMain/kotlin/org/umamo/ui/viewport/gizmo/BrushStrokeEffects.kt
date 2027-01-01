package org.umamo.ui.viewport.gizmo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession

/**
 * Runs lifecycle and cancellation effects for an area's [brushStroke] while its overlay is mounted.
 *
 * @param EditorSession         session     The session holding the armed brush.
 * @param BrushStrokeController brushStroke The area's brush stroke controller.
 * @param BrushKind?            shownBrush  The brush displayed for this area, or null if inactive.
 */
@Composable
internal fun BrushStrokeEffects(session: EditorSession, brushStroke: BrushStrokeController<*, *>, shownBrush: BrushKind?) {
	ModalDriveEffect(brushStroke.drive)
	LaunchedEffect(brushStroke) {
		brushStroke.followSizeChanges()
	}
	LaunchedEffect(brushStroke) {
		brushStroke.repeatWhileHeld()
	}

	// Cancel if the overlay unmounts mid-stroke (e.g., when closing the area).
	DisposableEffect(brushStroke) {
		onDispose {
			brushStroke.cancel()
		}
	}

	// Escape requests cancellation; the suspended collector runs before any trailing release event.
	LaunchedEffect(session, brushStroke) {
		session.meshGestureCancelRequests.collect {
			brushStroke.cancel()
		}
	}

	// Cancel when the brush is disarmed or another tool takes over.
	LaunchedEffect(shownBrush) {
		if (shownBrush == null) {
			brushStroke.cancel()
		}
	}

	// Cancel when the session ends active gestures (e.g., on mode switch).
	LaunchedEffect(session, brushStroke) {
		session.brushStrokeRunning.collect { isRunning ->
			if (!isRunning) {
				brushStroke.cancel()
			}
		}
	}
}