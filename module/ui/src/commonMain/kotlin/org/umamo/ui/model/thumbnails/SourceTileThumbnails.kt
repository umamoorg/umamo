package org.umamo.ui.model.thumbnails

import androidx.compose.ui.graphics.ImageBitmap
import org.umamo.format.raster.RasterImage
import org.umamo.format.raster.fittedInto
import org.umamo.render.DecodedImage
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.ui.graphics.RgbaAlphaType
import org.umamo.ui.graphics.rgbaToImageBitmap

/**
 * The square edge, in pixels, a tile's preview is fitted into: the size [DrawableThumbnailer] composites a
 * part to, so a Sources layer and an Outliner part read at the same sharpness in the same 120dp slot.
 */
private const val TILE_PREVIEW_EDGE = 128

/**
 * Small previews of a document's unpacked source-art tiles from [SourceArtRasters], used by the
 * Sources space hover.  Fitted via premultiplied area averaging (matching CMO3 layer icons) and
 * cached while the store returns the same raster instance.
 *
 * UI-thread only, like [SourceArtRasters.rasterFor].
 *
 * @property SourceArtRasters rasters The document's source-art pixels.
 */
class SourceTileThumbnails(
	private val rasters: SourceArtRasters,
) {
	/** A fitted preview and the raster it was fitted from, which decides whether it is still current. */
	private class Entry(val raster: DecodedImage, val bitmap: ImageBitmap)

	private val cache = HashMap<AtlasTileId, Entry>()

	/**
	 * The preview of a tile's source art, fitted into a [TILE_PREVIEW_EDGE] square, or null when the tile
	 * has no pixels the store can decode.
	 *
	 * @param AtlasTileId tileId The tile to preview.
	 * @return ImageBitmap? The preview, or null.
	 */
	fun thumbnailFor(tileId: AtlasTileId): ImageBitmap? {
		val raster = rasters.rasterFor(tileId) ?: return null
		cache[tileId]?.let { entry ->
			if (entry.raster === raster) {
				return entry.bitmap
			}
		}
		val fitted = RasterImage(raster.width, raster.height, raster.rgba).fittedInto(TILE_PREVIEW_EDGE)
		val bitmap = rgbaToImageBitmap(fitted.rgba, fitted.width, fitted.height, RgbaAlphaType.Straight)
		cache[tileId] = Entry(raster, bitmap)

		return bitmap
	}
}