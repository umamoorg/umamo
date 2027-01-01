package org.umamo.ui.viewport.viewport2d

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
 * The Edit overlay's pointer loop, routing each event to whichever of the modal transform, the circle
 * tool, the armed brush, or the element pick and box select this area owns.
 *
 * It runs for the life of its pointerInput, keyed on the area, and keeps the arguments it started with:
 * each is fixed for the area's life or a State holder read per event.
 *
 * @param String                                 areaId         The overlay's area.
 * @param EditorSession                          session        The session owning the latches and the selection.
 * @param EditModalTransform                     modalTransform The area's modal transform (its gesture state and commit side).
 * @param MarqueeSelectController<MeshSelection> marquee        The area's box / circle machinery.
 * @param MeshPickController                     meshPick       The area's element pick and box select.
 * @param BrushStrokeController                  brushStroke    The area's brush strokes.
 * @param DeformerHover                          deformerHover  The area's deformer hover, which follows the idle pointer (what Alt+Q takes in Pose mode).
 * @param State<ViewportCamera>                  liveCamera     The area camera.
 * @param State<IntSize>                         liveSize       The area size in pixels.
 */
internal suspend fun PointerInputScope.editGizmoPointerLoop(
	areaId: String,
	session: EditorSession,
	modalTransform: EditModalTransform,
	marquee: MarqueeSelectController<MeshSelection>,
	meshPick: MeshPickController,
	brushStroke: BrushStrokeController<*, *>,
	deformerHover: DeformerHover,
	liveCamera: State<ViewportCamera>,
	liveSize: State<IntSize>,
) {
	val gesture = modalTransform.gesture
	awaitPointerEventScope {
		while (true) {
			val event = awaitPointerEvent()
			val change = event.changes.firstOrNull() ?: continue
			gesture.trackPointer(event, change, this.size)
			val latchedOperator = session.activeMeshOperator.value
			val latchedTool = session.activeSelectTool.value

			// A gesture belongs to its initiating area: while another viewport's operator or tool is
			// live - or a UV operator, which can never belong to a viewport area - this overlay is
			// fully inert (no drive, no picks, no marquee).  Escape and Enter stay global through
			// the shell ladder, and navigation (pan / zoom) still falls through.
			if ((latchedOperator != null && latchedOperator.areaId != areaId) ||
				(latchedTool != null && latchedTool.areaId != areaId) ||
				session.activeUvOperator.value != null
			) {
				meshPick.cancel()
				brushStroke.cancel()
				deformerHover.clear()

				continue
			}

			val activeCamera = liveCamera.value
			val size = liveSize.value

			// While Zoom Region is armed for this area, the region overlay above owns the next drag.  One armed
			// mid-drag leaves this drag's events here (the hit path is fixed at the press), so the box
			// in flight is abandoned rather than left to follow the pointer after Zoom Region disarms.
			if (session.zoomRegionArmedArea.value == areaId) {
				meshPick.cancel()
				brushStroke.cancel()
				deformerHover.clear()

				continue
			}

			// A transform or the circle tool armed mid-drag supersedes the box.
			if (latchedOperator != null || latchedTool is ActiveSelectTool.Circle) {
				meshPick.cancel()
				deformerHover.clear()
			}

			val armedBrush = session.armedBrush.value?.takeIf { armed -> armed.areaId == areaId && latchedOperator == null && latchedTool == null }

			// Cancel any active stroke if the brush is disarmed or another tool takes over.
			if (armedBrush == null) {
				brushStroke.cancel()
			}

			if (latchedOperator != null) {
				// Modal transforms consume all events for the captured gesture.
				gesture.lastPointer = gesture.modalController.handleEvent(event, change, modalTransform, activeCamera, size, gesture.areaScreenOrigin)
			} else if (latchedTool is ActiveSelectTool.Circle) {
				// Circle select consumes all events while painting or erasing.
				marquee.handleCircleEvent(event, change, activeCamera, size)
			} else if (armedBrush != null) {
				// Unhandled right-clicks, middle-drags, and Shift+Wheel fall through for context actions and navigation.
				deformerHover.clear()

				if (!brushStroke.handleEvent(armedBrush.brush, event, change, activeCamera, size)) {
					meshPick.handleEvent(event, change, armed = false, activeCamera, size)
				}
			} else {
				// Element pick and box select; middle-drag pan and wheel zoom fall through.
				// Track deformer hover first so Pose mode highlights what Alt+Q would pick.
				deformerHover.track(event, change)
				meshPick.handleEvent(event, change, latchedTool is ActiveSelectTool.BoxArmed, activeCamera, size)
			}
		}
	}
}