package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorSession
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.gizmo.ObjectPickController

/**
 * Routes UV Object overlay pointer events to the latched placement gesture, or to click pick and box select.
 *
 * @param String                    areaId         The overlay's area.
 * @param EditorSession             session        The session owning the latches and the selection.
 * @param UvPlacementModalTransform modalTransform The area's placement gesture (its gesture state and commit side).
 * @param ObjectPickController      objectPick     The area's click pick and box flow.
 * @param State<ViewportCamera>     liveCamera     The frame camera.
 * @param State<IntSize>            liveSize       The area size in pixels.
 */
internal suspend fun PointerInputScope.uvObjectGizmoPointerLoop(
	areaId: String,
	session: EditorSession,
	modalTransform: UvPlacementModalTransform,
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

			// A gesture belongs to its initiating area; any other operator or armed tool leaves this overlay inert.
			if (session.activeMeshOperator.value != null ||
				session.activeObjectOperator.value != null ||
				(latchedUvOperator != null && latchedUvOperator.areaId != areaId) ||
				session.activeSelectTool.value != null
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

			if (latchedUvOperator != null) {
				// Modal placement gesture owns the pointer through the shared controller.
				objectPick.cancel()
				gesture.lastPointer = gesture.modalController.handleEvent(event, change, modalTransform, activeCamera, size, gesture.areaScreenOrigin)
			} else {
				// Box select can never arm over a UV area in Object mode, so the flow runs un-armed.
				objectPick.handleEvent(event, change, false, activeCamera, size)
			}
		}
	}
}