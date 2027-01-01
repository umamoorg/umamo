package org.umamo.ui.viewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import org.umamo.edit.AreaPointerUse
import org.umamo.edit.EditorSession
import org.umamo.edit.areaPointerUse

/**
 * Returns the scroll wheel delta in notches, negative for wheel-up.  On desktop, Shift+scroll is
 * reported on the horizontal axis, so `scrollDelta.x` is used when vertical delta is zero and Shift is held.
 *
 * @param PointerInputChange change The scroll event's change.
 * @return Float The wheel delta in notches, or 0 if there was no wheel movement.
 */
internal fun PointerEvent.wheelSteps(change: PointerInputChange): Float =
	if (change.scrollDelta.y == 0f && keyboardModifiers.isShiftPressed) {
		change.scrollDelta.x
	} else {
		change.scrollDelta.y
	}

/**
 * Runs pan (middle-drag) and zoom-at-cursor (scroll wheel, Shift for coarse step) navigation beneath
 * a viewport or UV editor overlay.  Overlays handle primary-button picking.
 *
 * @param PuppetViewportService service    The render service owning the area's camera.
 * @param String                areaId     The navigated area id.
 * @param EditorSession         session    The session queried for active gestures and armed tools.
 * @param Function              pickArmed  Whether a relation pick covers the area's tools, so that none of them receives
 *                                         the pointer and the view is free.
 * @param Function              setPanning Invoked when panning starts and ends (for example, to update the cursor).
 * @note Does not record pointer-hover state; workspace leaves own that (see `stampsHoveredSurface`) so
 *       command routing has a single source of truth.
 */
internal suspend fun PointerInputScope.areaNavigationLoop(
	service: PuppetViewportService,
	areaId: String,
	session: EditorSession,
	pickArmed: () -> Boolean = { false },
	setPanning: (Boolean) -> Unit = {},
) {
	awaitPointerEventScope {
		var panAnchor: Offset? = null

		while (true) {
			val event = awaitPointerEvent()
			val change = event.changes.firstOrNull() ?: continue
			// This loop ignores isConsumed, so query the session for pointer ownership to avoid panning/zooming during tool drags or wheel resizing.
			val pointerUse = if (pickArmed()) AreaPointerUse.Free else session.areaPointerUse(areaId)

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