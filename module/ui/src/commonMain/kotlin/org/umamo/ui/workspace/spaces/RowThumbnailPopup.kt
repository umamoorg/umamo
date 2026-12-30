package org.umamo.ui.workspace.spaces

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import org.umamo.ui.kit.POINTER_ARROW_CLEARANCE
import org.umamo.ui.kit.Surface
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.ThumbnailSlot
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import kotlin.math.max
import kotlin.math.roundToInt

/** The edge length of a row's hover preview, larger than the picker slot for legibility. */
private val ROW_PREVIEW_SIZE = 120.dp

/**
 * Computes a row hover preview's top-left in window pixels: beside the row when there is room, else
 * anchored to the pointer.
 *
 * Never clamps over the row itself, which would steal hover and flicker the preview.
 *
 * @param Rect     anchorRect   The hovered row's visible bounds in window pixels.
 * @param Function pointer      The pointer in window pixels, or null if unknown.
 * @param Int      gapPx        The gap between the row and a side-placed preview in pixels.
 * @param Int      pointerGapPx The gap between the pointer and a pointer-anchored preview in pixels.
 * @param IntSize  windowSize   The host window size.
 * @param IntSize  popupSize    The measured preview size.
 * @return IntOffset The preview's top-left.
 */
internal fun rowPreviewPosition(
	anchorRect: Rect,
	pointer: () -> Offset?,
	gapPx: Int,
	pointerGapPx: Int,
	windowSize: IntSize,
	popupSize: IntSize,
): IntOffset {
	val farthestX = max(0, windowSize.width - popupSize.width)
	val farthestY = max(0, windowSize.height - popupSize.height)
	val rightOfRow = anchorRect.right.roundToInt() + gapPx
	val leftOfRow = anchorRect.left.roundToInt() - gapPx - popupSize.width
	val levelWithRow = anchorRect.top.roundToInt().coerceIn(0, farthestY)

	if (rightOfRow + popupSize.width <= windowSize.width) {
		return IntOffset(rightOfRow, levelWithRow)
	}

	if (leftOfRow >= 0) {
		return IntOffset(leftOfRow, levelWithRow)
	}

	val pointerPosition = pointer() ?: return IntOffset(leftOfRow.coerceIn(0, farthestX), levelWithRow)
	val pointerX = pointerPosition.x.roundToInt()
	val pointerY = pointerPosition.y.roundToInt()
	val rightOfPointer = pointerX + pointerGapPx
	val belowPointer = pointerY + pointerGapPx
	val x =
		if (rightOfPointer + popupSize.width <= windowSize.width) {
			rightOfPointer
		} else {
			pointerX - pointerGapPx - popupSize.width
		}
	val y =
		if (belowPointer + popupSize.height <= windowSize.height) {
			belowPointer
		} else {
			pointerY - pointerGapPx - popupSize.height
		}

	return IntOffset(x.coerceIn(0, farthestX), y.coerceIn(0, farthestY))
}

/**
 * Positions a row's hover preview using [anchorRect] directly instead of the Popup's anchor layout.
 *
 * Reads [pointerInWindow] during layout so pointer-anchored previews track movement without
 * recomposition.
 *
 * @property Rect     anchorRect      The hovered row's bounds in window pixels.
 * @property Function pointerInWindow The pointer in window pixels, or null if unknown.
 * @property Int      gapPx           The gap between the row and a side-placed preview in pixels.
 * @property Int      pointerGapPx    The gap between the pointer and a pointer-anchored preview in pixels.
 */
private class RowPreviewPositionProvider(
	private val anchorRect: Rect,
	private val pointerInWindow: () -> Offset?,
	private val gapPx: Int,
	private val pointerGapPx: Int,
) : PopupPositionProvider {
	/**
	 * Computes the preview's top-left in window coordinates.
	 *
	 * @param IntRect         anchorBounds     The Popup's anchor layout bounds (unused - the row rect is the anchor).
	 * @param IntSize         windowSize       The host window size.
	 * @param LayoutDirection layoutDirection  The layout direction (unused; the preview is LTR-neutral).
	 * @param IntSize         popupContentSize The measured preview size.
	 * @return IntOffset The preview's top-left.
	 */
	override fun calculatePosition(
		anchorBounds: IntRect,
		windowSize: IntSize,
		layoutDirection: LayoutDirection,
		popupContentSize: IntSize,
	): IntOffset = rowPreviewPosition(anchorRect, pointerInWindow, gapPx, pointerGapPx, windowSize, popupContentSize)
}

/**
 * Shows a non-focusable hover preview card with [thumbnail] and [name] beside the hovered row.
 *
 * @param String      name            The row's display name (document data, not localized).
 * @param ImageBitmap thumbnail       The cropped art preview.
 * @param Rect        anchorRect      The hovered row's bounds in window pixels.
 * @param Function    pointerInWindow The pointer in window pixels, or null if unknown; read only when
 *                                    there is no room beside the row.
 */
@Composable
fun RowThumbnailPreview(name: String, thumbnail: ImageBitmap, anchorRect: Rect, pointerInWindow: () -> Offset?) {
	val colors = LocalUmamoColors.current
	val shapes = LocalUmamoShapes.current
	val typography = LocalUmamoTypography.current
	val gapPx = with(LocalDensity.current) { 8.dp.roundToPx() }
	// Clear of the cursor, and never under it.
	val pointerGapPx = with(LocalDensity.current) { POINTER_ARROW_CLEARANCE.roundToPx() }
	val positionProvider =
		remember(anchorRect, pointerInWindow, gapPx, pointerGapPx) {
			RowPreviewPositionProvider(anchorRect, pointerInWindow, gapPx, pointerGapPx)
		}
	Popup(
		popupPositionProvider = positionProvider,
		properties = PopupProperties(focusable = false),
	) {
		Surface(
			color = colors.menuBackground,
			shape = shapes.medium,
			border = BorderStroke(1.dp, colors.panelBorder),
			shadowElevation = 8.dp,
		) {
			Column(modifier = Modifier.padding(6.dp)) {
				ThumbnailSlot(thumbnail = thumbnail, size = ROW_PREVIEW_SIZE)
				Spacer(modifier = Modifier.height(4.dp))
				Text(
					text = name,
					style = typography.bodySmall,
					color = colors.text,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
					modifier = Modifier.widthIn(max = ROW_PREVIEW_SIZE),
				)
			}
		}
	}
}