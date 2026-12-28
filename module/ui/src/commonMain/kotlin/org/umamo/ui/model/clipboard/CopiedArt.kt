package org.umamo.ui.model.clipboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.umamo.edit.clipboard.CopiedTile
import org.umamo.format.binary.contentHashOf
import org.umamo.interop.art.pastedTileId
import org.umamo.render.DecodedImage
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import kotlin.coroutines.cancellation.CancellationException

/** How many tiles are read at once: enough to be quick, and few enough that their pixels do not add up in memory. */
private const val TILES_READ_AT_ONCE = 4

/**
 * The art of a copy as a paste into another document takes it.
 *
 * @property Map<AtlasTileId, CopiedTile>   tiles   What the paste goes by, for each tile that could be read, by the id it
 *   was copied with.
 * @property Map<AtlasTileId, DecodedImage> rasters Their pixels, by the id each has when it is pasted.
 */
internal class CopiedArt(
	val tiles: Map<AtlasTileId, CopiedTile>,
	val rasters: Map<AtlasTileId, DecodedImage>,
)

/**
 * Reads the art of [copied], off the UI thread.
 *
 * @param PuppetModel      copied The copied objects' model.
 * @param SourceArtRasters art    The pixels of its tiles.
 * @return CopiedArt The art, without the tiles that have no usable pixels.
 */
internal suspend fun copiedArtOf(copied: PuppetModel, art: SourceArtRasters): CopiedArt {
	val fileById = copied.sources.associateBy { source -> source.id }
	val read =
		readTiles(copied.atlas.tiles.map { tile -> tile.id }) { tileId ->
			art.decodeRaster(tileId)?.let { raster ->
				val tile = copied.atlas.tileById.getValue(tileId)
				val contentHash = contentHashOf(raster.rgba)

				CopiedTile(pastedTileId(tile, tile.source?.let { layer -> fileById[layer.sourceId] }, contentHash), contentHash) to raster
			}
		}

	return CopiedArt(read.mapValues { (_, found) -> found.first }, read.values.associate { (tile, raster) -> tile.pastedId to raster })
}

/**
 * Reads something of each tile, a few at a time and off the UI thread.
 *
 * @param List<AtlasTileId> tileIds The tiles.
 * @param Function          read    Reads one, or gives null when it has no usable pixels.  Called from several threads.
 * @return Map<AtlasTileId, TRead> What was read, without the tiles there was nothing of or that failed.
 */
internal suspend fun <TRead : Any> readTiles(tileIds: List<AtlasTileId>, read: (AtlasTileId) -> TRead?): Map<AtlasTileId, TRead> =
	withContext(Dispatchers.Default.limitedParallelism(TILES_READ_AT_ONCE)) {
		coroutineScope {
			tileIds
				.map { tileId ->
					async {
						try {
							read(tileId)?.let { found -> tileId to found }
						} catch (failure: CancellationException) {
							throw failure
						} catch (failure: Exception) {
							UmamoLog.error("clipboard: the art of tile '${tileId.raw}' could not be read", failure)

							null
						}
					}
				}.awaitAll()
				.filterNotNull()
				.toMap()
		}
	}