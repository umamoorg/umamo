package org.umamo.ui.tracks

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import org.umamo.ui.theme.UmamoColors

/** How much wider than a mark the pending ring is drawn, in pixels, so it rings a key at the same place. */
private const val PENDING_RING_GROWTH_PX = 1.5f

/** The pending ring's stroke width, in pixels. */
private const val PENDING_RING_WIDTH_PX = 1.5f

/**
 * Draws the playhead as a full-height vertical line at [value]'s position.
 *
 * @param Float     value The playhead's value on the axis.
 * @param TrackAxis axis  The axis that maps a value to a position.
 * @param Color     color The line color.
 * @param Float     inset The lane's horizontal inset, in pixels.
 */
internal fun DrawScope.drawPlayhead(value: Float, axis: TrackAxis, color: Color, inset: Float) {
	val x = laneX(axis.fractionOf(value), size.width, inset)
	drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5f)
}

/**
 * Draws one mark centered on [center].
 *
 * Every shape is filled then outlined in the panel color, so marks that land on top of each other (two
 * channels keyed at the same value) stay countable instead of merging into one blob.
 *
 * @param TrackKeyShape shape     The mark's shape.
 * @param Offset        center    The mark's center.
 * @param Float         radius    The mark's radius, in pixels.
 * @param Color         fill      The fill color.
 * @param Color         outline   The outline color.
 * @param Color?        splitFill The top-left half's fill, or null for none.
 */
private fun DrawScope.drawMark(shape: TrackKeyShape, center: Offset, radius: Float, fill: Color, outline: Color, splitFill: Color? = null) {
	drawMarkShape(shape, center, radius, fill, Fill)

	if (splitFill != null) {
		// Paint over the whole fill to avoid an antialiased seam along the diagonal.
		val topLeftHalf =
			Path().apply {
				moveTo(center.x - radius, center.y - radius)
				lineTo(center.x + radius, center.y - radius)
				lineTo(center.x - radius, center.y + radius)
				close()
			}
		clipPath(topLeftHalf) { drawMarkShape(shape, center, radius, splitFill, Fill) }
	}

	drawMarkShape(shape, center, radius, outline, Stroke(width = 1f))
}

/**
 * Draws [shape] centered on [center] in one color, filled or stroked.
 *
 * @param TrackKeyShape shape  The mark's shape.
 * @param Offset        center The mark's center.
 * @param Float         radius The mark's radius, in pixels.
 * @param Color         color  The color.
 * @param DrawStyle     style  The fill or the stroke.
 */
private fun DrawScope.drawMarkShape(shape: TrackKeyShape, center: Offset, radius: Float, color: Color, style: DrawStyle) {
	when (shape) {
		TrackKeyShape.Circle -> {
			drawCircle(color, radius, center, style = style)
		}

		TrackKeyShape.Square -> {
			drawRect(color, Offset(center.x - radius, center.y - radius), Size(radius * 2, radius * 2), style = style)
		}

		TrackKeyShape.Diamond -> {
			val path =
				Path().apply {
					moveTo(center.x, center.y - radius)
					lineTo(center.x + radius, center.y)
					lineTo(center.x, center.y + radius)
					lineTo(center.x - radius, center.y)
					close()
				}
			drawPath(path, color, style = style)
		}
	}
}

/**
 * Draws [mark] at [position] in the colors its state calls for.
 *
 * @param TrackKeyMark mark         The mark.
 * @param Float        position     Where to draw it, in domain units.
 * @param TrackAxis    axis         The domain.
 * @param Float        markRadiusPx Half-extent of a mark and the lane's end inset, in pixels.
 * @param UmamoColors  colors       The theme's colors.
 */
private fun DrawScope.drawLaneMark(mark: TrackKeyMark, position: Float, axis: TrackAxis, markRadiusPx: Float, colors: UmamoColors) {
	val x = laneX(axis.fractionOf(position), size.width, markRadiusPx)
	val fill =
		when {
			!mark.editable -> colors.textDisabled
			mark.selection == TrackMarkSelection.Selected -> colors.accent
			else -> colors.controlGlyph
		}
	val splitFill = colors.accent.takeIf { mark.editable && mark.selection == TrackMarkSelection.PartlySelected }
	drawMark(mark.shape, Offset(x, size.height * 0.5f), markRadiusPx, fill, colors.panelBackground, splitFill)
}

/**
 * Draws one lane's baseline, playhead, marks at their live positions, and any pending unkeyed edit ring.
 *
 * @param List<TrackKeyMark> marks        The marks to draw.
 * @param TrackAxis          axis         The domain.
 * @param Float?             playhead     The playhead's domain value, or null.
 * @param Float              markRadiusPx Half-extent of a mark and the lane's end inset, in pixels.
 * @param UmamoColors        colors       The theme's colors.
 * @param TrackKeyMark?      draggedMark  The mark under the hand, or null when no mark drag is in flight.
 * @param Float              draggedValue Where the dragged mark is drawn, in domain units.
 * @param Float?             groupDelta   The in-flight group-drag offset on every selected mark and on the selected part of
 *                                        every partly-selected one, or null for none.
 * @param Float?             pendingAt    Where the row holds an edit not yet keyed, or null for none.
 */
internal fun DrawScope.drawTrackLane(
	marks: List<TrackKeyMark>,
	axis: TrackAxis,
	playhead: Float?,
	markRadiusPx: Float,
	colors: UmamoColors,
	draggedMark: TrackKeyMark?,
	draggedValue: Float,
	groupDelta: Float?,
	pendingAt: Float? = null,
) {
	// A hairline baseline makes an empty track legible as a track rather than as blank panel.
	drawLine(
		colors.panelBorderHover,
		Offset(0f, size.height * 0.5f),
		Offset(size.width, size.height * 0.5f),
		strokeWidth = 1f,
	)
	playhead?.let { value -> drawPlayhead(value, axis, colors.accent, markRadiusPx) }

	for (mark in marks) {
		// A partly-selected mark comes apart in a group drag: what the drag carries draws selected at the
		// offset, and what it leaves draws unselected in place.  Not at a standstill, where nothing has left.
		if (groupDelta != null && groupDelta != 0f && mark.selection == TrackMarkSelection.PartlySelected) {
			drawLaneMark(mark.copy(selection = TrackMarkSelection.Unselected), mark.position, axis, markRadiusPx, colors)
			drawLaneMark(mark.copy(selection = TrackMarkSelection.Selected), mark.position + groupDelta, axis, markRadiusPx, colors)

			continue
		}

		// A group drag shifts every selected mark by the clamped group offset, checked before draggedMark
		// so the mark under the pointer cannot pull past the clamped group; 0f represents a clamped standstill.
		val drawnPosition =
			when {
				groupDelta != null && mark.selection == TrackMarkSelection.Selected -> mark.position + groupDelta
				mark.keyIndex == draggedMark?.keyIndex -> draggedValue
				else -> mark.position
			}
		drawLaneMark(mark, drawnPosition, axis, markRadiusPx, colors)
	}

	// Over the marks and hollow, so a key already at the same place shows through the ring.
	pendingAt?.let { value ->
		val center = Offset(laneX(axis.fractionOf(value), size.width, markRadiusPx), size.height * 0.5f)
		drawCircle(colors.keyedModified, markRadiusPx + PENDING_RING_GROWTH_PX, center, style = Stroke(width = PENDING_RING_WIDTH_PX))
	}
}