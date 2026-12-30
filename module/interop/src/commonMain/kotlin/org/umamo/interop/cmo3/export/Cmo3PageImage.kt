package org.umamo.interop.cmo3.export

import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage

/**
 * One atlas page: its PNG bytes, pixel dimensions, and optional pre-decoded pixels.
 * Passing the viewport's already-decoded read-only buffer avoids decoding a second copy during export.
 *
 * @property ByteArray    pngBytes The page's PNG bytes, written into the file as they are.
 * @property Int          width    The page's width in pixels.
 * @property Int          height   The page's height in pixels.
 * @property RasterImage? decoded  The pixels [pngBytes] decodes to, straight alpha, or null to decode them.
 */
public class Cmo3PageImage(
	public val pngBytes: ByteArray,
	public val width: Int,
	public val height: Int,
	public val decoded: RasterImage? = null,
) {
	init {
		if (decoded != null) {
			require(decoded.width == width && decoded.height == height && decoded.rgba.size == width * height * 4) {
				"decoded pixels ${decoded.width}x${decoded.height} (${decoded.rgba.size} bytes) do not match the ${width}x$height page"
			}
		}
	}

	/**
	 * Returns the page's pixels, using the caller's decoded ones when provided or a fresh decode the
	 * caller owns and drops when done with the page.
	 *
	 * @return RasterImage The page's straight-alpha pixels.
	 */
	internal fun decodedPixels(): RasterImage = decoded ?: PngCodec.read(pngBytes)
}