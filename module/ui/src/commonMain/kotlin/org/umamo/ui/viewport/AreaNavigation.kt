package org.umamo.ui.viewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import org.umamo.edit.EditorSession
import org.umamo.edit.areaPointerUse

/**
 * The wheel's turn in notches, negative for wheel-up.  The desktop reports a turn with Shift held as sideways movement,
 * so that is read as the wheel too, but only with Shift held.
 *
 * @param PointerInputChange change The scroll event's change.
 * @return Float The notches turned, or 0 when the wheel did not turn.
 */
internal fun PointerEvent.wheelSteps(change: PointerInputChange): Float =
	if (change.scrollDelta.y == 0f && keyboardModifiers.isShiftPressed) {
		change.scrollDelta.x
	} else {
		change.scrollDelta.y
	}

/**
 * The navigation loop beneath the overlays of a viewport or a UV editor: a middle drag pans, and the wheel zooms toward
 * the pointer (Shift for the coarse step).  Picking is not handled here, since the overlays above own the primary
 * button.
 *
 * @param PuppetViewportService service    The render service whose camera for the area this drives.
 * @param String                areaId     The area navigated.
 * @param EditorSession         session    The session whose gestures and armed tools take the pointer from this loop.
 * @param Function              setPanning Told as a pan starts and ends, for the grab cursor; by default nothing is.
 * @note This loop stamps nothing about where the pointer is.  Every workspace leaf carries that (see
 *       stampsHoveredSurface), and commands resolve their area from it at dispatch.  A second answer from here would
 *       disagree with that one the moment the pointer moved to another space.
 */
internal suspend fun PointerInputScope.areaNavigationLoop(
	service: PuppetViewportService,
	areaId: String,
	session: EditorSession,
	setPanning: (Boolean) -> Unit = {},
) {
	awaitPointerEventScope {
		var panAnchor: Offset? = null

		while (true) {
			val event = awaitPointerEvent()
			val change = event.changes.firstOrNull() ?: continue
			// This loop does not check isConsumed, so what an overlay takes has to be asked of the session: otherwise a
			// circle's middle-drag erase would also pan, and its wheel resize would also zoom.
			val pointerUse = session.areaPointerUse(areaId)

			if (event.type == PointerEventType.Scroll) {
				val shiftHeld = event.keyboardModifiers.isShiftPressed
				val zooms = if (shiftHeld) pointerUse.shiftWheelZooms else pointerUse.wheelZooms
				val wheelSteps = event.wheelSteps(change)

				if (zooms && wheelSteps != 0f) {
					service.zoomAtCursor(
						areaId,
						zoomIn = wheelSteps < 0f,
						coarse = shiftHeld,
						cursorXpx = change.position.x,
						cursorYpx = change.position.y,
					)
					change.consume()
				}
			} else if (pointerUse.middleDragPans && event.buttons.isTertiaryPressed) {
				val anchor = panAnchor

				if (anchor == null) {
					setPanning(true)
				} else if (change.position != anchor) {
					service.pan(areaId, change.position.x - anchor.x, change.position.y - anchor.y)
				}

				panAnchor = change.position
				change.consume()
			} else if (panAnchor != null) {
				setPanning(false)
				panAnchor = null
			}
		}
	}
}