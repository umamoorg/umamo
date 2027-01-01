package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.gizmo.BrushStrokeController
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.MeshPickController

/**
 * The UV Edit overlay's pointer loop, routing each event to the modal transform, the circle tool, the armed brush, or
 * the element pick and box select by what this area owns.  It runs for the life of its pointerInput, keyed on
 * the area, and keeps the arguments it started with: each is fixed for the area's life or a State holder
 * read per event.
 *
 * @param String                                 areaId         The overlay's area.
 * @param EditorSession                          session        The session owning the latches and the selection.
 * @param UvEditModalTransform                   modalTransform The area's modal transform (its gesture state and commit side).
 * @param MarqueeSelectController<MeshSelection> marquee        The area's box / circle machinery.
 * @param MeshPickController                     meshPick       The area's element pick and box select.
 * @param BrushStrokeController                  brushStroke    The area's brush strokes.
 * @param State<ViewportCamera>                  liveCamera     The area camera.
 * @param State<IntSize>                         liveSize       The area size in pixels.
 */
internal suspend fun PointerInputScope.uvEditGizmoPointerLoop(
	areaId: String,
	session: EditorSession,
	modalTransform: UvEditModalTransform,
	marquee: MarqueeSelectController<MeshSelection>,
	meshPick: MeshPickController,
	brushStroke: BrushStrokeController<*, *>,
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

			// Ignore events while a viewport operator or another area's UV operator/tool owns the gesture.
			if (session.activeMeshOperator.value != null ||
				session.activeObjectOperator.value != null ||
				(latchedUvOperator != null && latchedUvOperator.areaId != areaId) ||
				(latchedTool != null && latchedTool.areaId != areaId)
			) {
				meshPick.cancel()
				brushStroke.cancel()

				continue
			}

			val activeCamera = liveCamera.value
			val size = liveSize.value

			// Cancel any in-flight box drag or brush stroke when Zoom Region is armed for this area.
			if (session.zoomRegionArmedArea.value == areaId) {
				meshPick.cancel()
				brushStroke.cancel()

				continue
			}

			// A transform or the circle tool armed mid-drag supersedes the box.
			if (latchedUvOperator != null || latchedTool is ActiveSelectTool.Circle) {
				meshPick.cancel()
			}

			val armedBrush = session.armedBrush.value?.takeIf { armed -> armed.areaId == areaId && latchedUvOperator == null && latchedTool == null }

			// Cancel any active stroke if the brush is disarmed or another tool takes over.
			if (armedBrush == null) {
				brushStroke.cancel()
			}

			if (latchedUvOperator != null) {
				gesture.lastPointer = gesture.modalController.handleEvent(event, change, modalTransform, activeCamera, size, gesture.areaScreenOrigin)
			} else if (latchedTool is ActiveSelectTool.Circle) {
				marquee.handleCircleEvent(event, change, activeCamera, size)
			} else if (armedBrush != null) {
				// Unhandled right-clicks, middle-drags, and Shift+Wheel fall through for context actions and navigation.
				if (!brushStroke.handleEvent(armedBrush.brush, event, change, activeCamera, size)) {
					meshPick.handleEvent(event, change, armed = false, activeCamera, size)
				}
			} else {
				// Only primary and right-click events are consumed; middle-drag pan and wheel zoom fall through.
				meshPick.handleEvent(event, change, latchedTool is ActiveSelectTool.BoxArmed, activeCamera, size)
			}
		}
	}
}