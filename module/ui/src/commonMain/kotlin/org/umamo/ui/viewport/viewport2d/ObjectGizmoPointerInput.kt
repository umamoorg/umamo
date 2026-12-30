package org.umamo.ui.viewport.viewport2d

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
 * The Object overlay's pointer loop, routing each event to whichever of the modal transform, the circle brush,
 * or the click pick and box select this area owns.
 *
 * It runs for the life of its pointerInput, keyed on the area, and keeps the arguments it started with:
 * each is fixed for the area's life or a State holder read per event.
 *
 * @param String                             areaId         The overlay's area.
 * @param EditorSession                      session        The session owning the latches and the selection.
 * @param ObjectModalTransform               modalTransform The area's modal transform (its gesture state and commit side).
 * @param MarqueeSelectController<Selection> marquee        The area's box / circle machinery.
 * @param ObjectPickController               objectPick     The area's click pick and box flows.
 * @param DeformerHover                      deformerHover  The area's deformer hover, which follows the idle pointer.
 * @param State<ViewportCamera>              liveCamera     The area camera.
 * @param State<IntSize>                     liveSize       The area size in pixels.
 */
internal suspend fun PointerInputScope.objectGizmoPointerLoop(
	areaId: String,
	session: EditorSession,
	modalTransform: ObjectModalTransform,
	marquee: MarqueeSelectController<Selection>,
	objectPick: ObjectPickController,
	deformerHover: DeformerHover,
	liveCamera: State<ViewportCamera>,
	liveSize: State<IntSize>,
) {
	val gesture = modalTransform.gesture
	awaitPointerEventScope {
		while (true) {
			val event = awaitPointerEvent()
			val change = event.changes.firstOrNull() ?: continue
			gesture.lastPointer = change.position
			val latchedOperator = session.activeObjectOperator.value
			val latchedTool = session.activeSelectTool.value

			// A gesture belongs to its initiating area, so while another viewport's operator or tool is
			// live - or a UV operator, which can never belong to a viewport area - this overlay is
			// fully inert (no drive, no picks, no marquee).  Escape and Enter stay global through
			// the shell ladder, and navigation (pan / zoom) still falls through.
			if ((latchedOperator != null && latchedOperator.areaId != areaId) ||
				(latchedTool != null && latchedTool.areaId != areaId) ||
				session.activeUvOperator.value != null
			) {
				objectPick.cancel()
				deformerHover.clear()

				continue
			}

			val operator = latchedOperator
			val tool = latchedTool
			val activeCamera = liveCamera.value
			val size = liveSize.value

			// When Zoom Region is armed for this area, the region overlay above owns the next drag.  One armed
			// mid-drag leaves this drag's events here (the hit path is fixed at the press), so the box
			// in flight is abandoned rather than landed.
			if (session.zoomRegionArmedArea.value == areaId) {
				objectPick.cancel()
				deformerHover.clear()

				continue
			}

			// A transform or the circle tool armed mid-drag supersedes the box (an armed box that changes
			// state under the drag is handled by the box flow itself).
			if (operator != null || tool is ActiveSelectTool.Circle) {
				objectPick.cancel()
				deformerHover.clear()
			}

			if (operator != null) {
				// Modal transform consumes all events for the captured gesture.
				gesture.lastPointer = gesture.modalController.handleEvent(event, change, modalTransform, activeCamera, size, gesture.areaScreenOrigin)
			} else if (tool is ActiveSelectTool.Circle) {
				// Circle select consumes all events while painting or erasing.
				marquee.handleCircleEvent(event, change, tool.radiusPx, activeCamera, size)
			} else {
				// Click pick and box select; middle-drag pan and wheel zoom fall through.
				// Track deformer hover first so the target highlights before click.
				deformerHover.track(event, change)
				objectPick.handleEvent(event, change, tool is ActiveSelectTool.BoxArmed, activeCamera, size)
			}
		}
	}
}