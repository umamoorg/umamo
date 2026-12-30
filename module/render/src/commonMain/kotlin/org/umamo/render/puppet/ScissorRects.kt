package org.umamo.render.puppet

import org.umamo.render.device.ScissorRect
import org.umamo.render.device.WorldToNdc
import kotlin.math.ceil
import kotlin.math.floor

// On-screen pixel padding around composite layer bounds (scaled by pixelScale) so bilinear sampling
// and float rounding at mesh edges cannot clip fringe pixels.
private const val SCISSOR_PAD_PX = 2

/**
 * Maps world bounds to a padded, viewport-clamped scissor rectangle (top-left-origin pixels),
 * or null when the bounds land entirely off the viewport.
 *
 * Backend-neutral helper that decides where a layer's work is confined without referencing a backend.
 *
 * @param PosedAabb  bounds         The world-space bounds.
 * @param WorldToNdc affine         The camera affine.
 * @param Int        viewportWidth  The viewport width in pixels.
 * @param Int        viewportHeight The viewport height in pixels.
 * @param Float      pixelScale     Framebuffer pixels per on-screen pixel (1 = native, 2 = a 2x supersample).
 * @return ScissorRect? The scissor rect, or null when empty.
 */
internal fun scissorRectOf(
	bounds: PosedAabb,
	affine: WorldToNdc,
	viewportWidth: Int,
	viewportHeight: Int,
	pixelScale: Float,
): ScissorRect? {
	val ndcXa = affine.scaleX * bounds.minX + affine.offsetX
	val ndcXb = affine.scaleX * bounds.maxX + affine.offsetX
	val ndcYa = affine.scaleY * bounds.minY + affine.offsetY
	val ndcYb = affine.scaleY * bounds.maxY + affine.offsetY
	val pixelLeft = (minOf(ndcXa, ndcXb) * 0.5f + 0.5f) * viewportWidth
	val pixelRight = (maxOf(ndcXa, ndcXb) * 0.5f + 0.5f) * viewportWidth
	// NDC +Y is up; top-left-origin rows count down from the top.
	val pixelTop = (0.5f - maxOf(ndcYa, ndcYb) * 0.5f) * viewportHeight
	val pixelBottom = (0.5f - minOf(ndcYa, ndcYb) * 0.5f) * viewportHeight
	// Keep the fringe guard constant in on-screen pixels across supersample factors.
	val pad = SCISSOR_PAD_PX * pixelScale
	val viewportWidthF = viewportWidth.toFloat()
	val viewportHeightF = viewportHeight.toFloat()
	// Pad and clamp in float space before converting to Int so warp-extrapolated vertices past Int
	// range cannot saturate and wrap across the viewport on pad arithmetic.  NaN edges are filtered
	// earlier by deformedWorldBounds.
	val left = (floor(pixelLeft) - pad).coerceIn(0f, viewportWidthF).toInt()
	val right = (ceil(pixelRight) + pad).coerceIn(0f, viewportWidthF).toInt()
	val top = (floor(pixelTop) - pad).coerceIn(0f, viewportHeightF).toInt()
	val bottom = (ceil(pixelBottom) + pad).coerceIn(0f, viewportHeightF).toInt()

	if (right <= left || bottom <= top) {
		return null
	}

	return ScissorRect(left, top, right - left, bottom - top)
}

/**
 * Intersects two scissor rects, treating null as "the whole viewport".  A composite layer's own
 * bounds ([first]) are always contained in its parent layer's ([second]) by construction, so a
 * non-empty intersection is expected; an empty intersection (only reachable if that containment ever
 * failed) falls back to [first], the layer's own rect, rather than null - so it can never silently
 * widen to the whole viewport.
 *
 * @param ScissorRect? first  The inner rect (the composite layer's own bounds), or null.
 * @param ScissorRect? second The outer rect (the enclosing span's scissor), or null.
 * @return ScissorRect? The intersection, or [first] on an empty intersection, or null when both are null.
 */
internal fun intersectScissor(first: ScissorRect?, second: ScissorRect?): ScissorRect? {
	if (first == null) {
		return second
	}

	if (second == null) {
		return first
	}

	val left = maxOf(first.x, second.x)
	val top = maxOf(first.y, second.y)
	val right = minOf(first.x + first.width, second.x + second.width)
	val bottom = minOf(first.y + first.height, second.y + second.height)

	if (right <= left || bottom <= top) {
		return first
	}

	return ScissorRect(left, top, right - left, bottom - top)
}