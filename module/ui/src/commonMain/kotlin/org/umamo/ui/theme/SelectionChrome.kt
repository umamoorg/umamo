package org.umamo.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

// The on/off dash length (equal halves, so offsetting the second pass by one length makes its dashes fall in
// the first pass's gaps - the alternating "marching ants" look).
private val ANTS_DASH = 5.dp

// The affordance line width, shared so the crosshair, box, and circle read identically.
private val ANTS_STROKE = 1.dp

// Mostly transparent fill alpha, just enough to read the enclosed selection region over busy art.
private const val SELECTION_FILL_ALPHA = 0.12f

// Alpha multiplier for the inner strength ring so the outer radius ring stays visually dominant.
private const val STRENGTH_RING_OPACITY = 0.5f

/**
 * Two-tone "marching ants" palette for region-selection affordances (crosshair guides, box, and circle).
 * Contrasting dash tones stay legible over any viewport background.
 *
 * @property Color primary   The first dash tone (the theme marquee).
 * @property Color secondary The contrasting dash tone that fills the primary's gaps.
 * @property Color fill      The mostly-transparent region fill for the box and circle (the guides use no fill).
 */
class SelectionOverlayStyle(val primary: Color, val secondary: Color, val fill: Color)

/**
 * Builds the [SelectionOverlayStyle] from the active theme colors: the marquee and its contrast tone for the
 * two-tone dash, and a low-alpha marquee wash for the region fill.
 *
 * @param UmamoColors colors The active theme palette.
 * @return SelectionOverlayStyle The shared affordance style.
 */
fun selectionOverlayStyle(colors: UmamoColors): SelectionOverlayStyle =
	SelectionOverlayStyle(
		primary = colors.viewportMarquee,
		secondary = colors.viewportMarqueeContrast,
		fill = colors.viewportMarquee.copy(alpha = SELECTION_FILL_ALPHA),
	)

/**
 * Strokes a shape twice with the marching-ants dash - once in each tone, the second offset by one dash so
 * the tones alternate along the outline.  The single primitive behind every selection affordance, so the
 * crosshair, box, and circle cannot drift apart.
 *
 * @param SelectionOverlayStyle style      The two-tone palette.
 * @param Float                 dashPx     The dash length, in pixels.
 * @param Function              drawStroke Strokes the shape with the given color and dash path effect; called twice.
 */
private inline fun strokeMarchingAnts(style: SelectionOverlayStyle, dashPx: Float, drawStroke: (Color, PathEffect) -> Unit) {
	val intervals = floatArrayOf(dashPx, dashPx)
	drawStroke(style.primary, PathEffect.dashPathEffect(intervals, 0f))
	drawStroke(style.secondary, PathEffect.dashPathEffect(intervals, dashPx))
}

/**
 * Draws full-area crosshair guides for an armed region gesture (box-select and zoom region): horizontal
 * and vertical marching-ants lines through [cursor], clipped by the caller to the area bounds.
 *
 * @param Offset                cursor The pointer position in area-local pixels.
 * @param Size                  size   The area size in pixels.
 * @param SelectionOverlayStyle style  The shared two-tone style.
 */
fun DrawScope.drawCrosshairGuides(cursor: Offset, size: Size, style: SelectionOverlayStyle) {
	val strokeWidth = ANTS_STROKE.toPx()
	strokeMarchingAnts(style, ANTS_DASH.toPx()) { color, dash ->
		drawLine(color = color, start = Offset(0f, cursor.y), end = Offset(size.width, cursor.y), strokeWidth = strokeWidth, pathEffect = dash)
		drawLine(color = color, start = Offset(cursor.x, 0f), end = Offset(cursor.x, size.height), strokeWidth = strokeWidth, pathEffect = dash)
	}
}

/**
 * Draws a rubber-band selection / zoom box with a mostly-transparent fill and a two-tone marching-ants border.
 * The single shared style for the non-armed and armed Box-select and for the Zoom Region gesture.
 *
 * @param Offset                topLeft The box top-left in area-local pixels.
 * @param Size                  size    The box size in pixels.
 * @param SelectionOverlayStyle style   The shared two-tone style.
 */
fun DrawScope.drawSelectionBox(topLeft: Offset, size: Size, style: SelectionOverlayStyle) {
	drawRect(color = style.fill, topLeft = topLeft, size = size)
	val strokeWidth = ANTS_STROKE.toPx()
	strokeMarchingAnts(style, ANTS_DASH.toPx()) { color, dash ->
		drawRect(color = color, topLeft = topLeft, size = size, style = Stroke(width = strokeWidth, pathEffect = dash))
	}
}

/**
 * Draws the Circle-select brush with a mostly-transparent fill disc and a two-tone marching-ants outline,
 * matching the box and crosshair style.
 *
 * @param Offset                center The brush center in area-local pixels.
 * @param Float                 radius The brush radius in pixels.
 * @param SelectionOverlayStyle style  The shared two-tone style.
 */
fun DrawScope.drawSelectionCircle(center: Offset, radius: Float, style: SelectionOverlayStyle) {
	drawCircle(color = style.fill, radius = radius, center = center)
	val strokeWidth = ANTS_STROKE.toPx()
	strokeMarchingAnts(style, ANTS_DASH.toPx()) { color, dash ->
		drawCircle(color = color, radius = radius, center = center, style = Stroke(width = strokeWidth, pathEffect = dash))
	}
}

/**
 * Draws an armed brush's solid outer radius ring and a fainter inner strength ring scaled by
 * [strength].  Unfilled solid strokes distinguish brushes from Circle select and keep underlying art clear.
 *
 * @param Offset                center   The brush center in area-local pixels.
 * @param Float                 radius   The brush radius in pixels.
 * @param Float                 strength The brush strength, from 0 to 1.
 * @param SelectionOverlayStyle style    The shared two-tone style.
 */
fun DrawScope.drawBrushRing(center: Offset, radius: Float, strength: Float, style: SelectionOverlayStyle) {
	drawTwoToneRing(center, radius, style, opacity = 1f)

	// Skip the inner ring at 0 (collapses to a dot) and at 1 (coincides with the outer ring).
	if (strength > 0f && strength < 1f) {
		drawTwoToneRing(center, radius * strength, style, opacity = STRENGTH_RING_OPACITY)
	}
}

/**
 * Draws a concentric solid two-tone ring for contrast over arbitrary backgrounds.
 *
 * @param Offset                center  The ring center in area-local pixels.
 * @param Float                 radius  The inner stroke radius in pixels.
 * @param SelectionOverlayStyle style   The shared two-tone style.
 * @param Float                 opacity Alpha multiplier applied to both tones.
 */
private fun DrawScope.drawTwoToneRing(center: Offset, radius: Float, style: SelectionOverlayStyle, opacity: Float) {
	val strokeWidth = ANTS_STROKE.toPx()
	drawCircle(color = style.primary, radius = radius, center = center, alpha = opacity, style = Stroke(width = strokeWidth))
	drawCircle(color = style.secondary, radius = radius + strokeWidth, center = center, alpha = opacity, style = Stroke(width = strokeWidth))
}

/**
 * Draws a rubber band between two corners in either drag direction, or nothing when either is null.
 *
 * @param Offset?               start The corner the drag began at, or null when no drag is in flight.
 * @param Offset?               end   The corner the pointer is at now, or null.
 * @param SelectionOverlayStyle style The shared two-tone style.
 */
fun DrawScope.drawRubberBand(start: Offset?, end: Offset?, style: SelectionOverlayStyle) {
	if (start == null || end == null) {
		return
	}

	val topLeft = Offset(min(start.x, end.x), min(start.y, end.y))
	val boxSize = Size(abs(end.x - start.x), abs(end.y - start.y))
	drawSelectionBox(topLeft, boxSize, style)
}