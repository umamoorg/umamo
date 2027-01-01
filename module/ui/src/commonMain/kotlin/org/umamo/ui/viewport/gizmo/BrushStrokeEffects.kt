package org.umamo.ui.viewport.gizmo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession

/**
 * Keeps an area's brush strokes going while its overlay is mounted, and drops the running one when something else ends it.
 *
 * @param EditorSession         session     The session holding the armed brush.
 * @param BrushStrokeController brushStroke The area's brush strokes.
 * @param BrushKind?            shownBrush  The brush the area shows, or null while none has the pointer.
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

	// The overlay can leave mid-stroke, as when its area is closed.
	DisposableEffect(brushStroke) {
		onDispose {
			brushStroke.cancel()
		}
	}

	// Escape during a stroke asks for this.  The collector is already suspended, so it runs before a release that follows.
	LaunchedEffect(session, brushStroke) {
		session.meshGestureCancelRequests.collect {
			brushStroke.cancel()
		}
	}

	// The brush was put down, or another tool took the pointer.
	LaunchedEffect(shownBrush) {
		if (shownBrush == null) {
			brushStroke.cancel()
		}
	}

	// The session ends running gestures by itself, for example on a mode switch.
	LaunchedEffect(session, brushStroke) {
		session.brushStrokeRunning.collect { isRunning ->
			if (!isRunning) {
				brushStroke.cancel()
			}
		}
	}
}