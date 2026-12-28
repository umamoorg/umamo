package org.umamo.interop.art

import org.umamo.format.art.LayerRaster
import org.umamo.format.art.hasPixelsOf
import org.umamo.runtime.model.AtlasTileId

/**
 * Whether [tileId] has stood for other pixels than [raster] since the document was opened, in which case no tile
 * holding [raster] may be given it.
 *
 * An id outlives its tile: A redo brings the tile back, and the saved file keeps the art it holds under an id
 * (UMA §5.7).  With an id given to other pixels, both would show the wrong art.
 *
 * @param AtlasTileId tileId   The id.
 * @param LayerRaster raster   The pixels it would stand for.
 * @param Function    rasterOf The pixels an id stands for, whether or not the document still has its tile, or null
 *   when it never had any.
 * @return Boolean True when the id is spoken for.
 */
fun standsForOtherPixels(tileId: AtlasTileId, raster: LayerRaster, rasterOf: (AtlasTileId) -> LayerRaster?): Boolean {
	val held = rasterOf(tileId) ?: return false

	return !held.hasPixelsOf(raster)
}