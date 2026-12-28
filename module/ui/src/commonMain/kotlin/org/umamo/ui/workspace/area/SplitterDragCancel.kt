package org.umamo.ui.workspace.area

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** Supplies [SplitterDragCancelController] to the area tree. */
val LocalSplitterDragCancel = staticCompositionLocalOf { SplitterDragCancelController() }

/**
 * Shared slot letting the shell's Escape handler cancel an active divider drag, mirroring
 * [org.umamo.ui.workspace.rowdrag.RowDragCancelController].  Owners clear [cancel] by identity so
 * sibling split containers do not wipe the active drag's callback.
 *
 * @property Function cancel Cancels the in-flight divider drag, or null when none is in flight.
 */
class SplitterDragCancelController {
	var cancel: (() -> Unit)? by mutableStateOf(null)
}