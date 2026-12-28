package org.umamo.ui.workspace.rowdrag

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Supplies [RowDragCancelController] to row-dragging panels.  Defaults to a standalone instance for
 * panels hosted outside the shell.
 */
val LocalRowDragCancel = staticCompositionLocalOf { RowDragCancelController() }

/**
 * Shared slot letting the shell's Escape handler cancel an active panel row drag before falling
 * through to clearing selection, mirroring [org.umamo.ui.kit.textentry.InlineEditController].
 *
 * @property Function cancel Cancels the in-flight row drag, or null when none is in flight.
 */
class RowDragCancelController {
	var cancel: (() -> Unit)? by mutableStateOf(null)
}

/**
 * Registers this controller's cancel callback on [LocalRowDragCancel] while a drag is active.
 */
@Composable
fun RowDragController<*>.parkCancelOnSeam() {
	val seam = LocalRowDragCancel.current
	DisposableEffect(isDragging) {
		val cancelDrag: () -> Unit = { cancel() }

		if (isDragging) {
			seam.cancel = cancelDrag
		}

		onDispose {
			if (seam.cancel === cancelDrag) {
				seam.cancel = null
			}
		}
	}
}