package org.umamo.ui.workspace.area

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.workspace.layout.DockEdge
import org.umamo.ui.workspace.layout.SplitOrientation
import kotlin.math.max
import kotlin.math.min

/**
 * Visual-only preview of an in-flight corner drag (join, dock, or split), drawn in the shell content
 * Box's content-local space without intercepting pointer input.
 *
 * @param AreaDragController controller The shared corner-drag state.
 * @param Modifier           modifier   The layout modifier (fill the content Box).
 */
@Composable
fun AreaDragOverlay(controller: AreaDragController, modifier: Modifier = Modifier) {
	val state = controller.dragState

	if (state == null) {
		return
	}

	val colors = LocalUmamoColors.current
	val accent = colors.accent
	val fillWash = colors.dropZoneFill
	val emphasisWash = colors.dropZoneEmphasis
	val density = LocalDensity.current
	val largeShape = LocalUmamoShapes.current.large
	val corner =
		with(density) {
			val radius = if (largeShape is RoundedCornerShape) largeShape.topStart.toPx(Size.Zero, this) else 0f
			CornerRadius(radius)
		}
	val gapPx = with(density) { SPLITTER_THICKNESS.toPx() }
	val sourceRect = controller.boundsOf(state.sourceId)

	if (state.validJoin && state.targetId != null) {
		val targetRect = controller.boundsOf(state.targetId)

		if (sourceRect != null && targetRect != null) {
			Canvas(modifier = modifier) { drawJoinHighlight(sourceRect, targetRect, accent, fillWash, emphasisWash, corner) }
		}

		return
	}

	val dockEdge = state.dockEdge

	if (state.validDock && dockEdge != null && sourceRect != null) {
		val dockRatio = state.dockRatio
		Canvas(modifier = modifier) { drawDockHighlight(sourceRect, dockEdge, dockRatio, accent, fillWash, emphasisWash, corner) }

		return
	}

	val orientation = state.splitOrientation

	if (state.validSplit && orientation != null && sourceRect != null) {
		val ratio = state.splitRatio
		Canvas(modifier = modifier) { drawSplitHighlight(sourceRect, orientation, ratio, accent, fillWash, emphasisWash, corner, gapPx) }
	}
}

/**
 * Draws the join preview over the union of [source] and [target], emphasizing the consumed [target].
 *
 * @param Rect         source       The surviving (dragged) area.
 * @param Rect         target       The consumed area.
 * @param Color        accent       The accent color (the outline).
 * @param Color        fillWash     The faint wash over the whole affected region.
 * @param Color        emphasisWash The stronger wash over the part that changes.
 * @param CornerRadius corner       The corner rounding (matches the areas).
 */
private fun DrawScope.drawJoinHighlight(
	source: Rect,
	target: Rect,
	accent: Color,
	fillWash: Color,
	emphasisWash: Color,
	corner: CornerRadius,
) {
	val unionTopLeft = Offset(min(source.left, target.left), min(source.top, target.top))
	val unionSize =
		Size(
			max(source.right, target.right) - unionTopLeft.x,
			max(source.bottom, target.bottom) - unionTopLeft.y,
		)
	drawRoundRect(color = fillWash, topLeft = unionTopLeft, size = unionSize, cornerRadius = corner)
	drawRoundRect(
		color = emphasisWash,
		topLeft = target.topLeft,
		size = target.size,
		cornerRadius = corner,
	)
	drawRoundRect(
		color = accent,
		topLeft = unionTopLeft,
		size = unionSize,
		cornerRadius = corner,
		style = Stroke(width = 2.dp.toPx()),
	)
}

/**
 * Draws the dock preview as a wash over the vacated [source] and an emphasized full-span strip on [edge].
 *
 * @param Rect         source       The area being relocated (its slot is vacated).
 * @param DockEdge     edge         The workspace edge the source docks against.
 * @param Float        ratio        The docked strip's fraction of the perpendicular axis.
 * @param Color        accent       The accent color (the outline).
 * @param Color        fillWash     The faint wash over the vacated slot.
 * @param Color        emphasisWash The stronger wash over the destination strip.
 * @param CornerRadius corner       The corner rounding (matches the areas).
 */
private fun DrawScope.drawDockHighlight(
	source: Rect,
	edge: DockEdge,
	ratio: Float,
	accent: Color,
	fillWash: Color,
	emphasisWash: Color,
	corner: CornerRadius,
) {
	drawRoundRect(color = fillWash, topLeft = source.topLeft, size = source.size, cornerRadius = corner)
	val width = size.width
	val height = size.height
	val strip =
		when (edge) {
			DockEdge.Top -> Rect(left = 0f, top = 0f, right = width, bottom = height * ratio)
			DockEdge.Bottom -> Rect(left = 0f, top = height * (1f - ratio), right = width, bottom = height)
			DockEdge.Left -> Rect(left = 0f, top = 0f, right = width * ratio, bottom = height)
			DockEdge.Right -> Rect(left = width * (1f - ratio), top = 0f, right = width, bottom = height)
		}
	drawRoundRect(color = emphasisWash, topLeft = strip.topLeft, size = strip.size, cornerRadius = corner)
	drawRoundRect(color = accent, topLeft = strip.topLeft, size = strip.size, cornerRadius = corner, style = Stroke(width = 2.dp.toPx()))
}

/**
 * Draws the split preview as two rounded halves separated by [gapPx].
 *
 * @param Rect             source       The area being split.
 * @param SplitOrientation orientation  The split axis.
 * @param Float            ratio        The divider fraction (original side).
 * @param Color            accent       The accent color (the outlines).
 * @param Color            fillWash     The faint wash over the original half.
 * @param Color            emphasisWash The stronger wash over the new half.
 * @param CornerRadius     corner       The corner rounding (matches the areas).
 * @param Float            gapPx        The gap between the halves (the splitter thickness).
 */
private fun DrawScope.drawSplitHighlight(
	source: Rect,
	orientation: SplitOrientation,
	ratio: Float,
	accent: Color,
	fillWash: Color,
	emphasisWash: Color,
	corner: CornerRadius,
	gapPx: Float,
) {
	val halfGap = gapPx / 2f
	val (originalHalf, newHalf) =
		when (orientation) {
			SplitOrientation.Horizontal -> {
				val dividerX = source.left + ratio * source.width
				Rect(source.left, source.top, dividerX - halfGap, source.bottom) to
					Rect(dividerX + halfGap, source.top, source.right, source.bottom)
			}

			SplitOrientation.Vertical -> {
				val dividerY = source.top + ratio * source.height
				Rect(source.left, source.top, source.right, dividerY - halfGap) to
					Rect(source.left, dividerY + halfGap, source.right, source.bottom)
			}
		}
	val stroke = 2.dp.toPx()
	drawRoundRect(color = fillWash, topLeft = originalHalf.topLeft, size = originalHalf.size, cornerRadius = corner)
	drawRoundRect(color = emphasisWash, topLeft = newHalf.topLeft, size = newHalf.size, cornerRadius = corner)
	drawRoundRect(color = accent, topLeft = originalHalf.topLeft, size = originalHalf.size, cornerRadius = corner, style = Stroke(width = stroke))
	drawRoundRect(color = accent, topLeft = newHalf.topLeft, size = newHalf.size, cornerRadius = corner, style = Stroke(width = stroke))
}