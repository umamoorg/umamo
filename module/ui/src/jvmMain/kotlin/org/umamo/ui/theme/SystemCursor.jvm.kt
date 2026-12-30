package org.umamo.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.awt.Dimension
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/** Fallback cursor size in pixels when the toolkit reports 0. */
private const val FALLBACK_CURSOR_SIZE = 32

/** Fraction of the cursor box spanned by the art, leaving margin for edge hotspots and outlines. */
private const val CURSOR_ART_FRACTION = 0.9f

/**
 * Cached baked cursors keyed by [UmamoCursor], avoiding re-rasterization on every composition.
 * Uses [ConcurrentHashMap] because composition is not confined to one thread.
 */
private val bakedCursors = ConcurrentHashMap<UmamoCursor, PointerIcon>()

/**
 * A single cached transparent AWT cursor; falls back to the default pointer if the toolkit cannot build a
 * custom cursor (a locked-down or headless environment).
 */
private val hiddenCursorIcon: PointerIcon by lazy {
	try {
		val transparent = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
		val cursor = Toolkit.getDefaultToolkit().createCustomCursor(transparent, Point(0, 0), "umamo-hidden")
		PointerIcon(cursor)
	} catch (error: Exception) {
		// HeadlessException, IndexOutOfBoundsException (bad hotspot), or a toolkit failure - fall back.
		PointerIcon.Default
	}
}

/**
 * Rasterizes [cursor] into an AWT custom cursor at the toolkit's preferred size.
 * Resolves the hotspot against the painted bounds to match `drawCursor`.
 *
 * @param UmamoCursor cursor The cursor definition to bake.
 * @return PointerIcon The AWT-backed cursor, or the default if the toolkit refuses one.
 */
private fun bakeCursor(cursor: UmamoCursor): PointerIcon =
	try {
		val toolkit = Toolkit.getDefaultToolkit()
		val preferred: Dimension? = toolkit.getBestCursorSize(FALLBACK_CURSOR_SIZE, FALLBACK_CURSOR_SIZE)
		val boxSize = max(preferred?.width ?: 0, preferred?.height ?: 0).takeIf { it > 0 } ?: FALLBACK_CURSOR_SIZE
		val artSpan = boxSize * CURSOR_ART_FRACTION

		// Match drawCursor: scale so the longer side spans artSpan, preserving aspect ratio.
		val bounds = cursor.bounds
		val drawScale = artSpan / max(bounds.width, bounds.height)
		val artWidth = bounds.width * drawScale
		val artHeight = bounds.height * drawScale
		// Center the art in the box, then resolve the hotspot inside it.
		val hotspotX = (boxSize - artWidth) / 2f + cursor.hotspot.fractionX * artWidth
		val hotspotY = (boxSize - artHeight) / 2f + cursor.hotspot.fractionY * artHeight

		val bitmap = ImageBitmap(boxSize, boxSize)
		CanvasDrawScope().draw(
			density = Density(1f),
			layoutDirection = LayoutDirection.Ltr,
			canvas = Canvas(bitmap),
			size = Size(boxSize.toFloat(), boxSize.toFloat()),
		) {
			// drawCursor places the hotspot exactly on the anchor, so anchoring at the resolved hotspot
			// lands the art where the centering math intends.
			drawCursor(cursor, Offset(hotspotX, hotspotY), pixelSize = artSpan)
		}

		val awtHotspot =
			Point(
				hotspotX.roundToInt().coerceIn(0, boxSize - 1),
				hotspotY.roundToInt().coerceIn(0, boxSize - 1),
			)
		PointerIcon(toolkit.createCustomCursor(bitmap.toAwtImage(), awtHotspot, "umamo-cursor"))
	} catch (error: Exception) {
		// HeadlessException, an unsupported cursor size, or a raster failure - a stock pointer still works.
		PointerIcon.Default
	}

/**
 * Desktop actual: bakes the vector cursor into an AWT custom cursor once and reuses it thereafter.
 *
 * @param UmamoCursor cursor The cursor definition to rasterize.
 * @return PointerIcon The AWT-backed cursor showing that art.
 */
actual fun umamoPointerIcon(cursor: UmamoCursor): PointerIcon = bakedCursors.getOrPut(cursor) { bakeCursor(cursor) }

/**
 * Desktop actual: an invisible cursor built from a fully transparent 16x16 image.
 *
 * @return PointerIcon The transparent cursor, or the default where none can be built.
 */
actual fun hiddenPointerIcon(): PointerIcon = hiddenCursorIcon