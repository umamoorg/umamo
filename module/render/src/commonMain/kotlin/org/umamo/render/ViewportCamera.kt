package org.umamo.render

import kotlin.math.roundToInt

/**
 * The visible content extent in world space (the renderer's post-deform, Y-up pixel space).  It frames
 * the model for an initial fit; width and height are clamped by the producer to at least 1 so a
 * degenerate model never divides by zero downstream.
 *
 * @property Float minX   Left edge in world units.
 * @property Float minY   Bottom edge in world units.
 * @property Float width  Extent along X in world units.
 * @property Float height Extent along Y in world units.
 */
data class ContentBounds(val minX: Float, val minY: Float, val width: Float, val height: Float)

/**
 * Pure 2D orthographic camera (pan and zoom, no rotation) over world space.
 *
 * At [zoom] == 1, one world unit equals one screen pixel.  Screen coordinates measure +x right and
 * +y down from the top-left; world space is +y up.
 *
 * @property Float centerX World X shown at the viewport center.
 * @property Float centerY World Y shown at the viewport center.
 * @property Float zoom    Screen pixels per world unit (1 == true 1:1).
 */
data class ViewportCamera(val centerX: Float, val centerY: Float, val zoom: Float) {
	/**
	 * Builds the affine world-to-NDC parameters the vertex shader applies as
	 * `ndc = world * (scaleX, scaleY) + (transformX, transformY)`.  A world point at the camera center
	 * maps to NDC origin (the viewport center); a point one unit to the right maps [zoom] pixels right.
	 *
	 * @param Int viewportWidth  Target width in pixels.
	 * @param Int viewportHeight Target height in pixels.
	 * @return FloatArray [scaleX, scaleY, transformX, transformY].
	 */
	fun worldToNdc(viewportWidth: Int, viewportHeight: Int): FloatArray {
		val scaleX = 2f * zoom / viewportWidth
		val scaleY = 2f * zoom / viewportHeight

		return floatArrayOf(scaleX, scaleY, -centerX * scaleX, -centerY * scaleY)
	}

	/**
	 * Pans by a screen-pixel drag delta in grab style - the world point under the pointer stays under
	 * the pointer.  Y carries the screen-down vs world-up sign flip.
	 *
	 * @param Float deltaXpx Horizontal drag in pixels (+ right).
	 * @param Float deltaYpx Vertical drag in pixels (+ down).
	 * @return ViewportCamera The panned camera.
	 */
	fun panByScreen(deltaXpx: Float, deltaYpx: Float): ViewportCamera =
		copy(centerX = centerX - deltaXpx / zoom, centerY = centerY + deltaYpx / zoom)

	/**
	 * Zooms one step about the cursor (the wheel zoom), keeping the world point under the cursor on that same pixel.
	 *
	 * @param Boolean zoomIn         True to zoom in, false to zoom out.
	 * @param Float   stepPercent    The step in percentage points (e.g. 1 or 5).
	 * @param Boolean stepScales     Whether the step grows with the zoom ([steppedZoom]).
	 * @param Float   cursorXpx      Cursor X in pixels from the left.
	 * @param Float   cursorYpx      Cursor Y in pixels from the top.
	 * @param Int     viewportWidth  Viewport width in pixels.
	 * @param Int     viewportHeight Viewport height in pixels.
	 * @return ViewportCamera The zoomed camera.
	 */
	fun zoomAtCursor(zoomIn: Boolean, stepPercent: Float, stepScales: Boolean, cursorXpx: Float, cursorYpx: Float, viewportWidth: Int, viewportHeight: Int): ViewportCamera {
		// Recentering on the snapped, clamped zoom is what holds the pin exactly, even at the limits.
		val newZoom = steppedZoom(zoomIn, stepPercent, stepScales)
		val halfWidth = viewportWidth / 2f
		val halfHeight = viewportHeight / 2f
		val worldX = centerX + (cursorXpx - halfWidth) / zoom
		val worldZ = centerY + (halfHeight - cursorYpx) / zoom

		return ViewportCamera(
			worldX - (cursorXpx - halfWidth) / newZoom,
			worldZ - (halfHeight - cursorYpx) / newZoom,
			newZoom,
		)
	}

	/**
	 * Zooms one step about the viewport center (the keyboard zoom), keeping the centered world point fixed.
	 *
	 * @param Boolean zoomIn      True to zoom in, false to zoom out.
	 * @param Float   stepPercent The step in percentage points.
	 * @param Boolean stepScales  Whether the step grows with the zoom ([steppedZoom]).
	 * @return ViewportCamera The zoomed camera.
	 */
	fun zoomCentered(zoomIn: Boolean, stepPercent: Float, stepScales: Boolean): ViewportCamera = copy(zoom = steppedZoom(zoomIn, stepPercent, stepScales))

	/**
	 * The zoom one step in or out from here, clamped to the limits.  A step snaps to a grid of its own size, so round
	 * percentages are reached from any fit: from 41.3%, 1% steps pass through 42, 43, and so on.
	 *
	 * With [stepScales] the step doubles at 50% and again at each doubling of the zoom.  25%, 50%, 100%, and every
	 * doubling after are always landed on, even when the step does not divide the range between them.
	 *
	 * @param Boolean zoomIn      True to zoom in, false to zoom out.
	 * @param Float   stepPercent The step in percentage points, the smallest one when it scales.
	 * @param Boolean stepScales  Whether the step grows with the zoom.
	 * @return Float The new zoom scale (screen px per world unit).
	 */
	private fun steppedZoom(zoomIn: Boolean, stepPercent: Float, stepScales: Boolean): Float {
		val percent = zoom * 100f
		val band = if (stepScales) zoomBandAt(percent, zoomIn, stepPercent) else ZoomBand(0f, MAX_PERCENT, stepPercent)
		val stepCount = ((percent - band.fromPercent) / band.stepPercent + if (zoomIn) 1f else -1f).roundToInt()
		val landedPercent = (band.fromPercent + stepCount * band.stepPercent).coerceIn(band.fromPercent, band.toPercent)

		return (landedPercent / 100f).coerceIn(MIN_ZOOM, MAX_ZOOM)
	}

	/**
	 * The band a scaling step moves through from [percent].  An edge belongs to the band being zoomed into, so a step
	 * out of 100% is the one that led up to it.
	 *
	 * @param Float   percent     The zoom in percent.
	 * @param Boolean zoomIn      True to zoom in, false to zoom out.
	 * @param Float   stepPercent The smallest step in percentage points.
	 * @return ZoomBand The band.
	 */
	private fun zoomBandAt(percent: Float, zoomIn: Boolean, stepPercent: Float): ZoomBand {
		var band = ZoomBand(0f, FIRST_BAND_EDGE_PERCENT, stepPercent)

		while (band.toPercent < MAX_PERCENT) {
			// A zoom a rounding error short of an edge counts as on it, or a whole step would go into reaching it.
			val slack = band.toPercent * BAND_EDGE_SLACK
			val isPastBand = if (zoomIn) percent >= band.toPercent - slack else percent > band.toPercent + slack

			if (!isPastBand) {
				break
			}

			val edge = band.toPercent
			band = ZoomBand(edge, edge * 2f, if (edge >= STEP_GROWTH_START_PERCENT) band.stepPercent * 2f else band.stepPercent)
		}

		return band
	}

	/**
	 * A range of zoom that is stepped through evenly, from its lower edge up.
	 *
	 * @property Float fromPercent The lower edge.
	 * @property Float toPercent   The upper edge, landed on even when the steps do not divide the band.
	 * @property Float stepPercent The step within it.
	 */
	private class ZoomBand(val fromPercent: Float, val toPercent: Float, val stepPercent: Float)

	/**
	 * Returns the camera at true 1:1 (zoom 1) about the current center - the "actual size" / 100% view.
	 *
	 * @return ViewportCamera The 1:1 camera.
	 */
	fun withActualSize(): ViewportCamera = copy(zoom = 1f)

	/**
	 * Frames a screen-pixel rectangle, centered on its center.  Corners may be given in any order.
	 *
	 * @param Float leftPx         One horizontal box edge in screen pixels.
	 * @param Float topPx          One vertical box edge in screen pixels.
	 * @param Float rightPx        The other horizontal box edge in screen pixels.
	 * @param Float bottomPx       The other vertical box edge in screen pixels.
	 * @param Int   viewportWidth  The viewport width in pixels.
	 * @param Int   viewportHeight The viewport height in pixels.
	 * @return ViewportCamera The camera framing the box.
	 */
	fun framingScreenRect(leftPx: Float, topPx: Float, rightPx: Float, bottomPx: Float, viewportWidth: Int, viewportHeight: Int): ViewportCamera {
		val minX = minOf(leftPx, rightPx)
		val maxX = maxOf(leftPx, rightPx)
		val minY = minOf(topPx, bottomPx)
		val maxY = maxOf(topPx, bottomPx)
		val rectWidth = (maxX - minX).coerceAtLeast(1f)
		val rectHeight = (maxY - minY).coerceAtLeast(1f)
		// min() so the whole box fits inside the viewport (letterboxed on the looser axis), never cropped.
		val fitScale = minOf(viewportWidth / rectWidth, viewportHeight / rectHeight)
		val newZoom = (zoom * fitScale).coerceIn(MIN_ZOOM, MAX_ZOOM)
		val rectCenterXpx = (minX + maxX) / 2f
		val rectCenterYpx = (minY + maxY) / 2f
		// Unproject the box center through the current camera (screen-down to world-up).
		val worldCenterX = centerX + (rectCenterXpx - viewportWidth / 2f) / zoom
		val worldCenterZ = centerY + (viewportHeight / 2f - rectCenterYpx) / zoom

		return ViewportCamera(worldCenterX, worldCenterZ, newZoom)
	}

	companion object {
		/** Hard zoom floor / ceiling, so a stray wheel spin can't lose or explode the model. */
		const val MIN_ZOOM: Float = 0.02f
		const val MAX_ZOOM: Float = 64f

		/** [MAX_ZOOM] in percent, the top edge of the last band. */
		private const val MAX_PERCENT: Float = MAX_ZOOM * 100f

		/** The first percentage a scaling step always lands on; each doubling of it is another. */
		private const val FIRST_BAND_EDGE_PERCENT: Float = 25f

		/** The percentage from which a scaling step grows. */
		private const val STEP_GROWTH_START_PERCENT: Float = 50f

		/** How close to a band's edge counts as on it, as a share of the edge. */
		private const val BAND_EDGE_SLACK: Float = 1e-4f

		/** Fraction of the viewport a fit leaves the content occupying, so it isn't edge-to-edge. */
		const val FIT_MARGIN: Float = 0.9f

		/**
		 * Frames [content] centered in the viewport with a small margin - the default view on open and the
		 * target of the Fit command.
		 *
		 * @param ContentBounds content        The extent to frame.
		 * @param Int           viewportWidth  Viewport width in pixels.
		 * @param Int           viewportHeight Viewport height in pixels.
		 * @return ViewportCamera The fitted camera.
		 */
		fun fit(content: ContentBounds, viewportWidth: Int, viewportHeight: Int): ViewportCamera {
			val zoom =
				(FIT_MARGIN * minOf(viewportWidth.toFloat() / content.width, viewportHeight.toFloat() / content.height))
					.coerceIn(MIN_ZOOM, MAX_ZOOM)

			return ViewportCamera(content.minX + content.width / 2f, content.minY + content.height / 2f, zoom)
		}
	}
}