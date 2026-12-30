package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.ActiveOperator
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.Selection
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.render.ViewportCamera
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.SelectionOverlayStyle
import org.umamo.ui.theme.drawRubberBand
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.ModalGestureState
import org.umamo.ui.viewport.gizmo.drawOwnedModalTransformHud
import org.umamo.ui.viewport.gizmo.drawSelectToolAffordances

/**
 * Draws the Object overlay's gesture chrome: rubber band, armed select tool affordance, and modal HUD.
 * Dynamic state is read here during the draw phase to avoid recomposing on pointer moves.
 *
 * @param MarqueeSelectController<Selection>                  marquee         The area's box / circle machinery.
 * @param ModalGestureState<ObjectGesture, MeshRestPositions> gesture         The area's modal gesture state.
 * @param ActiveSelectTool?                                   ownedSelectTool The select tool armed in this area, or null.
 * @param ActiveOperator?                                     hudOperator     The latched object operator, whichever area owns it.
 * @param State                                               axisConstraint  The session's axis constraint.
 * @param ViewportCamera                                      camera          The area camera.
 * @param IntSize                                             size            The area size in pixels.
 * @param SelectionOverlayStyle                               style           The marching-ants style for the band and the affordances.
 * @param Color                                               lineColor       The HUD's line color.
 */
internal fun DrawScope.drawObjectGizmoChrome(
	marquee: MarqueeSelectController<Selection>,
	gesture: ModalGestureState<ObjectGesture, MeshRestPositions>,
	ownedSelectTool: ActiveSelectTool?,
	hudOperator: ActiveOperator?,
	axisConstraint: State<TransformAxisConstraint?>,
	camera: ViewportCamera,
	size: IntSize,
	style: SelectionOverlayStyle,
	lineColor: Color,
) {
	val fullSize = Size(size.width.toFloat(), size.height.toFloat())
	// The box rubber-band.
	drawRubberBand(marquee.boxStart, marquee.boxCurrent, style)

	// Armed select-tool affordances; only the arming area draws them.
	drawSelectToolAffordances(
		tool = ownedSelectTool,
		pointer = gesture.lastPointer,
		boxDragInFlight = marquee.boxStart != null,
		viewport = fullSize,
		style = style,
		crosshairCursor = LocalUmamoCursors.crosshair,
	)

	// Only the initiating area draws modal chrome; capture presence gates ownership.
	drawOwnedModalTransformHud(
		owned = hudOperator != null,
		pivotWorld = gesture.capture?.transform?.anchor,
		gesture = gesture,
		axisConstraint = axisConstraint,
		camera = camera,
		size = size,
		lineColor = lineColor,
	)
}