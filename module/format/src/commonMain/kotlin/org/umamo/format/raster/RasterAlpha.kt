package org.umamo.format.raster

/*
 * Alpha conversions for GPU read-back rasters.  Framebuffers hold premultiplied color, while
 * [RasterImage] and image codecs such as PNG hold straight alpha.
 */

/**
 * Converts this raster's premultiplied RGBA to straight alpha in place.
 *
 * Mutates in place to avoid doubling peak memory on large captures.  Channels exceeding alpha (such
 * as additive glow) are clamped to byte range to preserve hue.
 */
public fun RasterImage.unpremultiplyInPlace() {
	var offset = 0

	while (offset < rgba.size) {
		val alpha = rgba[offset + 3].toInt() and 0xFF

		if (alpha == 0) {
			rgba[offset] = 0
			rgba[offset + 1] = 0
			rgba[offset + 2] = 0
		} else if (alpha != 0xFF) {
			rgba[offset] = unpremultiplied(rgba[offset].toInt() and 0xFF, alpha).toByte()
			rgba[offset + 1] = unpremultiplied(rgba[offset + 1].toInt() and 0xFF, alpha).toByte()
			rgba[offset + 2] = unpremultiplied(rgba[offset + 2].toInt() and 0xFF, alpha).toByte()
		}

		offset += 4
	}
}

/**
 * Sets every pixel's alpha to 255 in place, leaving its color as it is.
 *
 * Used for pixels rendered over an opaque background, where any alpha below 255 is blending residue.
 */
public fun RasterImage.setOpaqueAlphaInPlace() {
	var alphaOffset = 3

	while (alphaOffset < rgba.size) {
		rgba[alphaOffset] = 0xFF.toByte()
		alphaOffset += 4
	}
}

/**
 * One premultiplied channel divided back out by its alpha, rounded to nearest and clamped to a byte.
 *
 * @param Int component The premultiplied channel, 0..255.
 * @param Int alpha     The pixel's alpha, 1..255.
 * @return Int The straight channel, 0..255.
 */
private fun unpremultiplied(component: Int, alpha: Int): Int = minOf(255, (component * 255 + alpha / 2) / alpha)