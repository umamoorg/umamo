package org.umamo.interop.art

import org.umamo.format.art.LayerRaster
import org.umamo.format.art.hasPixelsOf
import org.umamo.format.binary.contentHashOf
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.AtlasTile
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

/**
 * The id a tile takes when it is pasted into another document, where the one it has may be another tile's.
 *
 * It is made from the pixels, so it stands for the same ones in every document, and a second paste finds the tile the
 * first one added.  The tile's own id and its artwork file are in it as well: Two layers may look the same now and not
 * after a reload.
 *
 * @param AtlasTile  tile        The tile, as the document it is copied from has it.
 * @param ArtSource? file        The artwork file it came from, or null when that document lists none.
 * @param String     contentHash The content hash of its pixels ([contentHashOf]).
 * @return AtlasTileId The id.
 */
fun pastedTileId(tile: AtlasTile, file: ArtSource?, contentHash: String): AtlasTileId =
	AtlasTileId("pasted/" + contentHashOf("$contentHash ${tile.width}x${tile.height} ${tile.id.raw} ${file?.path.orEmpty()}".encodeToByteArray()))