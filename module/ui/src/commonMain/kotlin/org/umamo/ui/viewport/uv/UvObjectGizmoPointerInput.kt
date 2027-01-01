package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.ObjectPickController

/**
 * Routes UV Object overlay pointer events to the latched placement gesture, the circle tool, or click pick and box
 * select.
 *
 * @param String                             areaId         The overlay's area.
 * @param EditorSession                      session        The session owning the latches and the selection.
 * @param UvPlacementModalTransform          modalTransform The area's placement gesture (its gesture state and commit side).
 * @param MarqueeSelectController<Selection> marquee        The area's box / circle machinery.
 * @param ObjectPickController               objectPick     The area's click pick and box flow.
 * @param State<ViewportCamera>              liveCamera     The frame camera.
 * @param State<IntSize>                     liveSize       The area size in pixels.
 */
internal suspend fun PointerInputScope.uvObjectGizmoPointerLoop(
	areaId: String,
	session: EditorSession,
	modalTransform: UvPlacementModalTransform,
	marquee: MarqueeSelectController<Selection>,
	objectPick: ObjectPickController,
	liveCamera: State<ViewportCamera>,
	liveSize: State<IntSize>,
) {
	val gesture = modalTransform.gesture
	awaitPointerEventScope {
		while (true) {
			val event = awaitPointerEvent()
			val change = event.changes.firstOrNull() ?: continue
			gesture.trackPointer(event, change, this.size)
			val latchedUvOperator = session.activeUvOperator.value
			val latchedTool = session.activeSelectTool.value

			// A gesture belongs to its initiating area; another area's operator or armed tool leaves this overlay inert.
			if (session.activeMeshOperator.value != null ||
				session.activeObjectOperator.value != null ||
				(latchedUvOperator != null && latchedUvOperator.areaId != areaId) ||
				(latchedTool != null && latchedTool.areaId != areaId)
			) {
				objectPick.cancel()

				continue
			}

			val activeCamera = liveCamera.value
			val size = liveSize.value

			// Zoom Region armed mid-drag leaves this drag's events here, so cancel the in-flight box.
			if (session.zoomRegionArmedArea.value == areaId) {
				objectPick.cancel()

				continue
			}

			// A transform or the circle tool armed mid-drag supersedes the box.
			if (latchedUvOperator != null || latchedTool is ActiveSelectTool.Circle) {
				objectPick.cancel()
			}

			if (latchedUvOperator != null) {
				// Modal placement gesture owns the pointer through the shared controller.
				gesture.lastPointer = gesture.modalController.handleEvent(event, change, modalTransform, activeCamera, size, gesture.areaScreenOrigin)
			} else if (latchedTool is ActiveSelectTool.Circle) {
				marquee.handleCircleEvent(event, change, activeCamera, size)
			} else {
				// Only primary and right-click events are consumed; middle-drag pan and wheel zoom fall through.
				objectPick.handleEvent(event, change, latchedTool is ActiveSelectTool.BoxArmed, activeCamera, size)
			}
		}
	}
}