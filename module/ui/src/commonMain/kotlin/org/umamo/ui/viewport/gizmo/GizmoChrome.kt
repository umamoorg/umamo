package org.umamo.ui.viewport.gizmo

import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.umamo.edit.ActiveSelectTool
import org.umamo.edit.TransformAxisConstraint
import org.umamo.render.ViewportCamera
import org.umamo.render.WorldAxisColors
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.SelectionOverlayStyle
import org.umamo.ui.theme.UmamoCursor
import org.umamo.ui.theme.drawBrushRing
import org.umamo.ui.theme.drawCrosshairGuides
import org.umamo.ui.theme.drawCursor
import org.umamo.ui.theme.drawIcon
import org.umamo.ui.theme.drawSelectionCircle
import org.umamo.ui.viewport.BrushSettings

// Shared, geometry-agnostic chrome drawn identically across the 2D viewport and UV editor gizmo overlays.

// The modal HUD's pivot-to-pointer dash pattern (on, off).
private val MODAL_DASH_ON = 6.dp
private val MODAL_DASH_OFF = 4.dp

// The axis-lock guide colors, constructed from the world axes' own palette (WorldAxisColors.Classic)
// so the guide can never drift from the axis lines it mirrors.
private val AXIS_LOCK_X_COLOR =
	Color(WorldAxisColors.Classic.xRed, WorldAxisColors.Classic.xGreen, WorldAxisColors.Classic.xBlue)
private val AXIS_LOCK_Z_COLOR =
	Color(WorldAxisColors.Classic.zRed, WorldAxisColors.Classic.zGreen, WorldAxisColors.Classic.zBlue)

/**
 * Draws the modal axis-lock guide line through [anchorScreen] in the matching world-axis color.
 *
 * @param TransformAxisConstraint? constraint   Active axis lock, or null.
 * @param Offset                   anchorScreen Gesture anchor in screen pixels.
 * @param Size                     viewport     Viewport size in pixels.
 */
internal fun DrawScope.drawAxisConstraintLine(constraint: TransformAxisConstraint?, anchorScreen: Offset, viewport: Size) {
	when (constraint) {
		TransformAxisConstraint.AxisX -> {
			drawLine(color = AXIS_LOCK_X_COLOR, start = Offset(0f, anchorScreen.y), end = Offset(viewport.width, anchorScreen.y), strokeWidth = 1f)
		}

		TransformAxisConstraint.AxisZ -> {
			drawLine(color = AXIS_LOCK_Z_COLOR, start = Offset(anchorScreen.x, 0f), end = Offset(anchorScreen.x, viewport.height), strokeWidth = 1f)
		}

		null -> {}
	}
}

/**
 * Draws the modal transform HUD for a gesture owned by this area.  Skips reading reactive inputs unless
 * [owned] and [pivotWorld] are present.
 *
 * @param Boolean                 owned                Whether this area owns the active gesture.
 * @param Pair<Float, Float>?     pivotWorld           Gesture pivot in world space, or null.
 * @param ModalGestureState<*, *> gesture              Area modal gesture state.
 * @param State                   axisConstraint       Session axis constraint.
 * @param ViewportCamera          camera               Camera projecting [pivotWorld].
 * @param IntSize                 size                 Area size in pixels.
 * @param Color                   lineColor            HUD line color.
 * @param Function                proportionalRadiusPx Proportional ring radius in pixels, or null; evaluated only when drawn.
 */
internal fun DrawScope.drawOwnedModalTransformHud(
	owned: Boolean,
	pivotWorld: Pair<Float, Float>?,
	gesture: ModalGestureState<*, *>,
	axisConstraint: State<TransformAxisConstraint?>,
	camera: ViewportCamera,
	size: IntSize,
	lineColor: Color,
	proportionalRadiusPx: () -> Float? = { null },
) {
	if (!owned || pivotWorld == null) {
		return
	}

	drawModalTransformHud(
		axisConstraint = axisConstraint.value,
		pivotScreen = worldToScreen(pivotWorld.first, pivotWorld.second, camera, size),
		virtualPointer = gesture.cursorWrap.virtualPointer(gesture.lastPointer),
		realPointer = gesture.lastPointer,
		viewport = Size(size.width.toFloat(), size.height.toFloat()),
		lineColor = lineColor,
		pointerCursor = LocalUmamoCursors.nsewScroll,
		proportionalRadiusPx = proportionalRadiusPx(),
	)
}

/**
 * Draws the modal transform HUD: axis lock line, optional proportional ring, dashed pivot-to-virtual-pointer
 * line, and cursor stand-in.
 *
 * @param TransformAxisConstraint? axisConstraint       Active axis lock, or null.
 * @param Offset                   pivotScreen          Gesture anchor in screen pixels.
 * @param Offset                   virtualPointer       Wrap-continuous pointer in screen pixels.
 * @param Offset                   realPointer          Physical pointer in screen pixels.
 * @param Size                     viewport             Viewport size in pixels.
 * @param Color                    lineColor            Dashed line and ring color.
 * @param UmamoCursor              pointerCursor        Drawn stand-in for the hidden OS cursor.
 * @param Float?                   proportionalRadiusPx Proportional ring radius in screen pixels, or null.
 */
internal fun DrawScope.drawModalTransformHud(
	axisConstraint: TransformAxisConstraint?,
	pivotScreen: Offset,
	virtualPointer: Offset,
	realPointer: Offset,
	viewport: Size,
	lineColor: Color,
	pointerCursor: UmamoCursor,
	proportionalRadiusPx: Float? = null,
) {
	drawAxisConstraintLine(axisConstraint, pivotScreen, viewport)

	if (proportionalRadiusPx != null) {
		drawCircle(color = lineColor, radius = proportionalRadiusPx, center = pivotScreen, style = Stroke(width = 1f))
	}

	drawLine(
		color = lineColor,
		start = pivotScreen,
		end = virtualPointer,
		strokeWidth = 1.dp.toPx(),
		pathEffect = PathEffect.dashPathEffect(floatArrayOf(MODAL_DASH_ON.toPx(), MODAL_DASH_OFF.toPx()), 0f),
	)
	drawCursor(pointerCursor, realPointer)
}

/**
 * Draws the armed select-tool affordances (Blender B / C) shared by the gizmo overlays, including the
 * drawn crosshair that stands in for the OS cursor hidden while a select tool is armed.  With no drag held they show
 * only while the pointer is over the overlay, so none is left behind at the edge of a toolbar or panel.
 *
 * @param ActiveSelectTool?          tool            The armed select tool, or null.
 * @param ModalGestureState<*, *>    gesture         The area's gesture state, for the pointer.
 * @param MarqueeSelectController<*> marquee         The area's box / circle machinery, for the drag it holds and the circle's size.
 * @param Size                       viewport        The viewport size in pixels.
 * @param SelectionOverlayStyle      style           The shared two-tone marching-ants style.
 * @param UmamoCursor                crosshairCursor The drawn stand-in for the hidden OS cursor.
 */
internal fun DrawScope.drawSelectToolAffordances(
	tool: ActiveSelectTool?,
	gesture: ModalGestureState<*, *>,
	marquee: MarqueeSelectController<*>,
	viewport: Size,
	style: SelectionOverlayStyle,
	crosshairCursor: UmamoCursor,
) {
	if (tool == null || !(gesture.pointerInside || marquee.isDragging)) {
		return
	}

	val pointer = gesture.lastPointer

	when (tool) {
		is ActiveSelectTool.BoxArmed -> {
			// The rubber-band takes the guides' place once a box is dragged.
			if (marquee.boxStart == null) {
				drawCrosshairGuides(pointer, viewport, style)
			}

			drawCursor(crosshairCursor, pointer)
		}

		is ActiveSelectTool.Circle -> {
			drawSelectionCircle(pointer, marquee.circleSize, style)
			drawCursor(crosshairCursor, pointer)
		}
	}
}

/**
 * Draws an armed brush at the pointer: its rings, and the drawn crosshair that stands in for the OS cursor hidden while a
 * brush is armed.  With no stroke held it shows only while the pointer is over the overlay, as the select tools do.
 *
 * @param BrushSettings           settings        The brush's settings, for its size and strength.
 * @param Boolean                 strokeHeld      Whether a stroke is held.
 * @param ModalGestureState<*, *> gesture         The area's gesture state, for the pointer.
 * @param SelectionOverlayStyle   style           The shared two-tone style.
 * @param UmamoCursor             crosshairCursor The drawn stand-in for the hidden OS cursor.
 */
internal fun DrawScope.drawBrushAffordance(settings: BrushSettings, strokeHeld: Boolean, gesture: ModalGestureState<*, *>, style: SelectionOverlayStyle, crosshairCursor: UmamoCursor) {
	if (!(gesture.pointerInside || strokeHeld)) {
		return
	}

	drawBrushRing(gesture.lastPointer, settings.size, settings.strength, style)
	drawCursor(crosshairCursor, gesture.lastPointer)
}

/**
 * The cursor crosshair marker (the authored dashed-ring icon) at a projected screen point, drawn at a
 * screen-constant size - shared by the 2D viewport's cursor overlay and the UV editor's.
 *
 * @param Offset center The marker's center in area-local pixels.
 * @param Color  tint   The icon tint.
 */
internal fun DrawScope.drawCursorMarker(center: Offset, tint: Color) {
	val iconSizePx = 36.dp.toPx()
	// drawIcon fills the DrawScope's square, so shrink the bounds to an icon-sized box centered
	// on the projected point (negative insets are fine when the cursor sits near an edge).
	inset(
		left = center.x - iconSizePx / 2f,
		top = center.y - iconSizePx / 2f,
		right = size.width - center.x - iconSizePx / 2f,
		bottom = size.height - center.y - iconSizePx / 2f,
	) {
		drawIcon(LocalUmamoIcons.cursor2d, tint)
	}
}