package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.Selection
import org.umamo.edit.TransformAxisConstraint
import org.umamo.render.ViewportCamera
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.SelectionOverlayStyle
import org.umamo.ui.theme.drawRubberBand
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.ModalGestureState
import org.umamo.ui.viewport.gizmo.drawOwnedModalTransformHud
import org.umamo.ui.viewport.gizmo.drawSelectToolAffordances

/**
 * Draws the UV Object overlay's rubber band, armed select tool affordance, and modal HUD during the draw phase.
 *
 * @param MarqueeSelectController<Selection>              marquee         The area's box / circle machinery.
 * @param ModalGestureState<PlacementGesture, FloatArray> gesture         The area's placement gesture state.
 * @param ActiveSelectTool?                               ownedSelectTool The select tool armed in this area, or null.
 * @param Boolean                                         owned           Whether the latched UV operator is this area's.
 * @param State                                           axisConstraint  The session's axis constraint.
 * @param ViewportCamera                                  camera          The frame camera.
 * @param IntSize                                         size            The area size in pixels.
 * @param SelectionOverlayStyle                           style           The marching-ants style for the band and the affordances.
 * @param Color                                           lineColor       The HUD's line color.
 */
internal fun DrawScope.drawUvObjectGizmoChrome(
	marquee: MarqueeSelectController<Selection>,
	gesture: ModalGestureState<PlacementGesture, FloatArray>,
	ownedSelectTool: ActiveSelectTool?,
	owned: Boolean,
	axisConstraint: State<TransformAxisConstraint?>,
	camera: ViewportCamera,
	size: IntSize,
	style: SelectionOverlayStyle,
	lineColor: Color,
) {
	drawRubberBand(marquee.boxStart, marquee.boxCurrent, style)
	drawSelectToolAffordances(
		tool = ownedSelectTool,
		gesture = gesture,
		marquee = marquee,
		viewport = Size(size.width.toFloat(), size.height.toFloat()),
		style = style,
		crosshairCursor = LocalUmamoCursors.crosshair,
	)
	drawOwnedModalTransformHud(
		owned = owned,
		pivotWorld = gesture.capture?.transform?.anchor,
		gesture = gesture,
		axisConstraint = axisConstraint,
		camera = camera,
		size = size,
		lineColor = lineColor,
	)
}