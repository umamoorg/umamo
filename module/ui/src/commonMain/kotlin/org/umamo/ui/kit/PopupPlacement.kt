package org.umamo.ui.kit

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.max

/** How far a card beside the pointer keeps from it where the pointer's arrow hangs: right of and below the hotspot. */
internal val POINTER_ARROW_CLEARANCE = 16.dp

/**
 * True while composing inside a popup that already owns outside-click and Esc dismiss.  Nested popups
 * should remain non-focusable so clicks inside them do not dismiss the outer popup.
 */
val LocalPopupDismissOwned = compositionLocalOf { false }

/**
 * Positions a popup below its anchor's bottom-left, flipping above if it overflows the bottom edge and
 * clamping to keep it inside the window.
 */
internal object BelowAnchorPositionProvider : PopupPositionProvider {
	override fun calculatePosition(
		anchorBounds: IntRect,
		windowSize: IntSize,
		layoutDirection: LayoutDirection,
		popupContentSize: IntSize,
	): IntOffset {
		val left = clampedStart(anchorBounds.left, popupContentSize.width, windowSize.width)
		val top = flippedStart(anchorBounds.bottom, anchorBounds.top - popupContentSize.height, popupContentSize.height, windowSize.height)

		return IntOffset(left, clampedStart(top, popupContentSize.height, windowSize.height))
	}
}

/**
 * Positions a popup at a point [localOffset] inside its anchor (the context-menu host), so the menu opens
 * at the cursor.  The point is offset by the anchor's window origin and then clamped to keep the whole
 * menu on screen.
 *
 * @property IntOffset localOffset The cursor point relative to the anchor's top-left.
 */
internal class AtPointPositionProvider(private val localOffset: IntOffset) : PopupPositionProvider {
	override fun calculatePosition(
		anchorBounds: IntRect,
		windowSize: IntSize,
		layoutDirection: LayoutDirection,
		popupContentSize: IntSize,
	): IntOffset {
		val x = clampedStart(anchorBounds.left + localOffset.x, popupContentSize.width, windowSize.width)
		val y = clampedStart(anchorBounds.top + localOffset.y, popupContentSize.height, windowSize.height)

		return IntOffset(x, y)
	}
}

/**
 * Positions a popup beside [cursorOffset], flipping to the opposite side on an axis when it would
 * cross [windowMargin] and clamping if neither side fits.
 *
 * Separate gaps account for the pointer arrow hanging right and down from its hotspot.
 *
 * @property IntOffset cursorOffset The cursor point relative to the anchor's top-left, in pixels.
 * @property Int       gapAfter     The gap between the cursor and a card right of or below it, in pixels.
 * @property Int       gapBefore    The gap between the cursor and a card left of or above it, in pixels.
 * @property Int       windowMargin The band along the window's edges the card stays out of, in pixels.
 */
internal class CursorClearPositionProvider(
	private val cursorOffset: IntOffset,
	private val gapAfter: Int,
	private val gapBefore: Int,
	private val windowMargin: Int,
) : PopupPositionProvider {
	/**
	 * Computes the card's top-left in window coordinates, choosing a side of the cursor per axis.
	 *
	 * @param IntRect         anchorBounds     The anchor's bounds in the window; the cursor is relative to its top-left.
	 * @param IntSize         windowSize       The host window size.
	 * @param LayoutDirection layoutDirection  Which horizontal side the card prefers (the trailing one).
	 * @param IntSize         popupContentSize The measured card size.
	 * @return IntOffset The card's top-left.
	 */
	override fun calculatePosition(
		anchorBounds: IntRect,
		windowSize: IntSize,
		layoutDirection: LayoutDirection,
		popupContentSize: IntSize,
	): IntOffset {
		val x =
			startClearOfCursor(
				cursor = anchorBounds.left + cursorOffset.x,
				extent = popupContentSize.width,
				windowExtent = windowSize.width,
				prefersAfter = layoutDirection == LayoutDirection.Ltr,
			)
		val y =
			startClearOfCursor(
				cursor = anchorBounds.top + cursorOffset.y,
				extent = popupContentSize.height,
				windowExtent = windowSize.height,
				prefersAfter = true,
			)

		return IntOffset(x, y)
	}

	/**
	 * Picks the card's start on one axis, using the preferred side of the cursor when the card fits there
	 * inside the margin, else the other side, else the preferred side clamped into the window.
	 *
	 * @param Int     cursor       The cursor's window coordinate on this axis.
	 * @param Int     extent       The card's size on this axis.
	 * @param Int     windowExtent The window's size on this axis.
	 * @param Boolean prefersAfter Whether the card goes after the cursor (right or below) when both sides fit.
	 * @return Int The card's start coordinate on this axis.
	 */
	private fun startClearOfCursor(cursor: Int, extent: Int, windowExtent: Int, prefersAfter: Boolean): Int =
		flippedStart(cursor + gapAfter, cursor - gapBefore - extent, extent, windowExtent, windowMargin, prefersAfter)
}

/**
 * A popup's start on one axis, clamped so the whole popup stays inside the window's margin; one larger
 * than the room starts at the margin.
 *
 * @param Int start        The start wanted.
 * @param Int extent       The popup's size on this axis.
 * @param Int windowExtent The window's size on this axis.
 * @param Int margin       The band along the window's edges the popup stays out of.
 * @return Int The start.
 */
internal fun clampedStart(start: Int, extent: Int, windowExtent: Int, margin: Int = 0): Int = start.coerceIn(margin, max(margin, windowExtent - margin - extent))

/**
 * A popup's start on one axis, on one side of what it sits beside or flipped to the other: the
 * preferred side when the popup fits there inside the margin, else the other side, else the preferred
 * side clamped into the window.
 *
 * @param Int     after        The start that puts the popup after it (right or below).
 * @param Int     before       The start that puts the popup before it (left or above).
 * @param Int     extent       The popup's size on this axis.
 * @param Int     windowExtent The window's size on this axis.
 * @param Int     margin       The band along the window's edges the popup stays out of.
 * @param Boolean prefersAfter Whether the popup goes after when both sides fit.
 * @return Int The start.
 */
internal fun flippedStart(after: Int, before: Int, extent: Int, windowExtent: Int, margin: Int = 0, prefersAfter: Boolean = true): Int {
	val fitsAfter = after + extent <= windowExtent - margin
	val fitsBefore = before >= margin

	return when {
		fitsAfter && (prefersAfter || !fitsBefore) -> after
		fitsBefore -> before
		else -> clampedStart(if (prefersAfter) after else before, extent, windowExtent, margin)
	}
}