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

/** Concurrency cap for decoding clipboard tiles without spiking memory. */
private const val TILES_READ_AT_ONCE = 4

/**
 * Decoded artwork prepared for pasting into another document.
 *
 * @property Map<AtlasTileId, CopiedTile>   tiles   Tile metadata keyed by source tile id.
 * @property Map<AtlasTileId, DecodedImage> rasters Decoded pixels keyed by destination tile id.
 */
internal class CopiedArt(
	val tiles: Map<AtlasTileId, CopiedTile>,
	val rasters: Map<AtlasTileId, DecodedImage>,
)

/**
 * Decodes all readable tiles from [copied] off the UI thread.
 *
 * @param PuppetModel      copied The copied objects' model.
 * @param SourceArtRasters art    The tile raster store.
 * @return CopiedArt Decoded tiles, omitting any without usable pixels.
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
 * Runs [read] for each tile in parallel on a bounded worker pool.
 *
 * @param List<AtlasTileId> tileIds The tiles to process.
 * @param Function          read    Thread-safe per-tile reader returning null when unavailable.
 * @return Map<AtlasTileId, TRead> Results keyed by tile id, omitting nulls and failures.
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