package org.umamo.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes

/**
 * Reports whether this drag-and-drop event advertises files.
 *
 * Separate from [droppedFilePaths] because some platforms (including AWT) expose only the advertised
 * data flavors during drag hover and withhold the payload until drop.
 *
 * @return Boolean True when the drag advertises files this target could take.
 */
expect fun DragAndDropEvent.carriesFiles(): Boolean

/**
 * The stored paths a completed drop carries, or empty when it carries none.
 *
 * A path here is in the form the recent-files list stores - a file-system path on desktop, a `content://`
 * uri string on Android - so a caller hands one straight to the document loader.
 *
 * @return List The dropped files as stored paths, in the order the platform reported them.
 */
expect fun DragAndDropEvent.droppedFilePaths(): List<String>

/**
 * Wraps [content] in a surface that accepts external file drops and highlights with an accent border
 * while a matching drag hovers over it.
 *
 * @param Function onDrop  Called with the dropped files' stored paths; never called with an empty list.
 * @param Function content The content the drop target covers.
 */
@Composable
fun FileDropTarget(onDrop: (List<String>) -> Unit, content: @Composable () -> Unit) {
	// The target node outlives recompositions, so it reads the caller's lambda through a holder rather
	// than capturing the first composition's.
	val currentOnDrop by rememberUpdatedState(onDrop)
	var dragOver by remember { mutableStateOf(false) }
	val target =
		remember {
			object : DragAndDropTarget {
				override fun onEntered(event: DragAndDropEvent) {
					dragOver = true
				}

				override fun onExited(event: DragAndDropEvent) {
					dragOver = false
				}

				// Also clear on session end: a drag cancelled outside the window sends no exit event.
				override fun onEnded(event: DragAndDropEvent) {
					dragOver = false
				}

				override fun onDrop(event: DragAndDropEvent): Boolean {
					val paths = event.droppedFilePaths()

					if (paths.isEmpty()) {
						return false
					}

					currentOnDrop(paths)

					return true
				}
			}
		}
	Box(
		Modifier.fillMaxSize().dragAndDropTarget(
			shouldStartDragAndDrop = { startEvent -> startEvent.carriesFiles() },
			target = target,
		),
	) {
		content()

		if (dragOver) {
			Box(
				Modifier
					.fillMaxSize()
					.background(LocalUmamoColors.current.accent.copy(alpha = 0.5f), LocalUmamoShapes.current.large)
					.border(2.dp, LocalUmamoColors.current.accent, LocalUmamoShapes.current.large),
			)
		}
	}
}