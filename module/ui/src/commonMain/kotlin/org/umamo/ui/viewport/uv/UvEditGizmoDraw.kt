package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.ActiveOperator
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.BrushKind
import org.umamo.edit.MeshSelection
import org.umamo.edit.ProportionalEditState
import org.umamo.edit.TransformAxisConstraint
import org.umamo.render.ViewportCamera
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.SelectionOverlayStyle
import org.umamo.ui.theme.drawRubberBand
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.gizmo.BrushStrokeController
import org.umamo.ui.viewport.gizmo.MarqueeSelectController
import org.umamo.ui.viewport.gizmo.ModalGestureState
import org.umamo.ui.viewport.gizmo.drawBrushAffordance
import org.umamo.ui.viewport.gizmo.drawOwnedModalTransformHud
import org.umamo.ui.viewport.gizmo.drawSelectToolAffordances

/**
 * Draws the UV Edit overlay's gesture chrome: the rubber band, the armed select tool's or brush's affordance, and the
 * modal HUD with its proportional ring.  Everything gesture-live is read here, in the draw phase, never
 * while the overlay composes, so a pointer move or a mid-gesture change redraws this layer without
 * recomposing anything.
 *
 * @param MarqueeSelectController<MeshSelection>       marquee          The area's box / circle machinery.
 * @param ModalGestureState<UvEditGesture, FloatArray> gesture          The area's modal gesture state.
 * @param ActiveSelectTool?                            ownedSelectTool  The select tool armed in this area, or null.
 * @param BrushKind?                                   shownBrush       The brush this area shows at the pointer, or null.
 * @param BrushStrokeController                        brushStroke      The area's brush strokes.
 * @param BrushSettingsStore                           brushSettings    The application's brush settings, for the ring's size and strength.
 * @param ActiveOperator?                              hudOperator      The latched UV operator, whichever area owns it.
 * @param State                                        axisConstraint   The session's axis constraint.
 * @param State                                        proportionalEdit The session's proportional editing state.
 * @param ViewportCamera                               camera           The frame camera.
 * @param IntSize                                      size             The area size in pixels.
 * @param SelectionOverlayStyle                        style            The marching-ants style for the band and the affordances.
 * @param Color                                        lineColor        The HUD's line color.
 */
internal fun DrawScope.drawUvEditGizmoChrome(
	marquee: MarqueeSelectController<MeshSelection>,
	gesture: ModalGestureState<UvEditGesture, FloatArray>,
	ownedSelectTool: ActiveSelectTool?,
	shownBrush: BrushKind?,
	brushStroke: BrushStrokeController<*, *>,
	brushSettings: BrushSettingsStore,
	hudOperator: ActiveOperator?,
	axisConstraint: State<TransformAxisConstraint?>,
	proportionalEdit: State<ProportionalEditState?>,
	camera: ViewportCamera,
	size: IntSize,
	style: SelectionOverlayStyle,
	lineColor: Color,
) {
	drawRubberBand(marquee.boxStart, marquee.boxCurrent, style)

	// Only the arming area draws select-tool affordances since the latch is session-global.
	drawSelectToolAffordances(
		tool = ownedSelectTool,
		gesture = gesture,
		marquee = marquee,
		viewport = Size(size.width.toFloat(), size.height.toFloat()),
		style = style,
		crosshairCursor = LocalUmamoCursors.crosshair,
	)

	if (shownBrush != null) {
		drawBrushAffordance(brushSettings[shownBrush], brushStroke.isRunning, gesture, style, LocalUmamoCursors.crosshair)
	}

	// Only the initiating area owns the capture and draws the modal transform HUD.
	drawOwnedModalTransformHud(
		owned = hudOperator != null,
		pivotWorld = gesture.capture?.transform?.anchor,
		gesture = gesture,
		axisConstraint = axisConstraint,
		camera = camera,
		size = size,
		lineColor = lineColor,
		proportionalRadiusPx = {
			if (proportionalEdit.value != null) {
				(gesture.capture?.proportionalRadius?.value ?: 0f).takeIf { radius -> radius > 0f }?.times(camera.zoom)
			} else {
				null
			}
		},
	)
}