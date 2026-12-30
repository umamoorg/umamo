package org.umamo.ui.kit.menu

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset

/**
 * Desktop context-menu trigger on the main pass.  Skips already-consumed presses so an inner
 * context menu suppresses an enclosing one.
 *
 * @param Function onContextMenu Called with the press point in local coordinates.
 * @return Modifier The modifier with the secondary-click detector attached.
 */
internal actual fun Modifier.contextMenuGesture(onContextMenu: (IntOffset) -> Unit): Modifier =
	secondaryClickGesture(PointerEventPass.Main, onContextMenu)

/**
 * Desktop text-field context-menu trigger on the initial pass so the kit menu consumes the
 * secondary press before the text-field primitive's main-pass handler sees it.
 *
 * @param Function onContextMenu Called with the press point in local coordinates.
 * @return Modifier The modifier with the detector attached.
 */
internal actual fun Modifier.textEditContextMenuGesture(onContextMenu: (IntOffset) -> Unit): Modifier =
	secondaryClickGesture(PointerEventPass.Initial, onContextMenu)

/**
 * A secondary-press detector on [pass], reporting the press point and consuming it.
 *
 * @param PointerEventPass pass          The pointer pass to watch.
 * @param Function         onContextMenu Called with the press point in local coordinates.
 * @return Modifier The modifier with the detector attached.
 */
private fun Modifier.secondaryClickGesture(pass: PointerEventPass, onContextMenu: (IntOffset) -> Unit): Modifier =
	this.pointerInput(pass) {
		awaitPointerEventScope {
			while (true) {
				val event = awaitPointerEvent(pass)
				val change = event.changes.first()

				if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed && !change.isConsumed) {
					change.consume()
					onContextMenu(change.position.toIntOffset())
				}
			}
		}
	}