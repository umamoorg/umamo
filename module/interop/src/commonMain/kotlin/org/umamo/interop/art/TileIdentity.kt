package org.umamo.interop.art

import org.umamo.format.art.LayerRaster
import org.umamo.format.art.hasPixelsOf
import org.umamo.format.binary.contentHashOf
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId

/**
 * Returns whether [tileId] already refers to different pixels than [raster] in the open document.
 *
 * Tile ids outlive their tiles across redo and in saved archives (UMA §5.7), so reusing an id for
 * different pixels would display the wrong art.
 *
 * @param AtlasTileId tileId   The candidate tile id.
 * @param LayerRaster raster   The pixels to associate with the id.
 * @param Function    rasterOf Looks up the pixels bound to an id (including removed tiles), or null if unused.
 * @return Boolean True if [tileId] is already bound to different pixels.
 */
fun standsForOtherPixels(tileId: AtlasTileId, raster: LayerRaster, rasterOf: (AtlasTileId) -> LayerRaster?): Boolean {
	val held = rasterOf(tileId) ?: return false

	return !held.hasPixelsOf(raster)
}

/**
 * Derives a deterministic id for a tile pasted into another document, avoiding collisions with target tile ids.
 *
 * Hashing the pixel content deduplicates repeated pastes of the same tile.  Including the source tile id and
 * artwork path keeps distinct layers separated even if their current pixels match.
 *
 * @param AtlasTile  tile        Source tile.
 * @param ArtSource? file        Origin artwork file, or null if unlisted.
 * @param String     contentHash Content hash of the tile's pixels ([contentHashOf]).
 * @return AtlasTileId The derived pasted tile id.
 */
fun pastedTileId(tile: AtlasTile, file: ArtSource?, contentHash: String): AtlasTileId =
	AtlasTileId("pasted/" + contentHashOf("$contentHash ${tile.width}x${tile.height} ${tile.id.raw} ${file?.path.orEmpty()}".encodeToByteArray()))