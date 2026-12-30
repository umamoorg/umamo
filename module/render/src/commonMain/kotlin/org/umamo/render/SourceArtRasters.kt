package org.umamo.render

import org.umamo.format.png.PngCodec
import org.umamo.runtime.model.AtlasTileId
import kotlin.concurrent.Volatile

/**
 * Lazily decoded source-art pixel store keyed by atlas tile id.
 * Kept separate from [PuppetModel] so rasters do not bloat undo snapshots.
 * Decoded tiles are cached for the document's lifetime.
 *
 * @property Function decode  Returns decoded pixels for a tile, or null.  Must be thread-safe and return
 *                            stable instances where possible so identity-based caches match.
 * @property Function readPng Returns raw PNG bytes for a tile, or null.  Must be thread-safe.
 */
class SourceArtRasters private constructor(
	private val decode: (AtlasTileId) -> DecodedImage?,
	private val readPng: (AtlasTileId) -> ByteArray?,
) {
	/**
	 * Creates a store backed by decoded rasters only.
	 *
	 * @param Function decode Returns decoded pixels for a tile, or null.
	 */
	constructor(decode: (AtlasTileId) -> DecodedImage?) : this(decode, { null })

	// Use containsKey rather than getOrPut so null failures are cached and not retried.
	private val decodedByTile = HashMap<AtlasTileId, DecodedImage?>()

	// Rasters added after construction, swapped atomically for safe off-thread reads.
	@Volatile
	private var added: Map<AtlasTileId, DecodedImage> = emptyMap()

	/**
	 * Registers pre-decoded rasters for newly added or replaced tiles.  Entries persist for the document's
	 * lifetime so redo remains valid.
	 *
	 * @param Map rasters Decoded pixels keyed by tile id.
	 */
	fun addDecoded(rasters: Map<AtlasTileId, DecodedImage>) {
		if (rasters.isEmpty()) {
			return
		}

		added = added + rasters
	}

	/**
	 * Returns decoded pixels for [tileId], caching the result (including failures).
	 * Must be called from a single thread (the UI thread); use [decodeRaster] off-thread.
	 *
	 * @param AtlasTileId tileId Tile to read.
	 * @return DecodedImage? Decoded raster, or null if unavailable.
	 */
	fun rasterFor(tileId: AtlasTileId): DecodedImage? {
		added[tileId]?.let { raster -> return raster }

		if (decodedByTile.containsKey(tileId)) {
			return decodedByTile[tileId]
		}

		// Delegate to decodeRaster so cached and uncached reads share one decode path.
		val decoded = decodeRaster(tileId)
		decodedByTile[tileId] = decoded

		return decoded
	}

	/**
	 * Decodes and returns [tileId]'s pixels without touching the cache.  Thread-safe.
	 *
	 * @param AtlasTileId tileId Tile to read.
	 * @return DecodedImage? Decoded raster, or null if unavailable.
	 */
	fun decodeRaster(tileId: AtlasTileId): DecodedImage? = added[tileId] ?: decode(tileId)

	/**
	 * Returns PNG bytes for [tileId], preferring raw source bytes over re-encoding.  Thread-safe.
	 *
	 * @param AtlasTileId tileId Tile to read.
	 * @return ByteArray? Read-only PNG bytes, or null if unavailable.
	 */
	fun pngOf(tileId: AtlasTileId): ByteArray? {
		val raster = added[tileId] ?: return readPng(tileId) ?: decode(tileId)?.let(::encodeAtlasPng)

		return encodeAtlasPng(raster)
	}

	companion object {
		/**
		 * Creates a store that lazily decodes embedded PNG bytes (used for CMO3).
		 *
		 * @param Function readBytes Returns PNG bytes for a tile, or null.
		 * @return SourceArtRasters Store returning null for unreadable bytes.
		 */
		fun fromPng(readBytes: (AtlasTileId) -> ByteArray?): SourceArtRasters =
			SourceArtRasters(
				decode = { tileId ->
					readBytes(tileId)?.let { bytes ->
						try {
							val image = PngCodec.read(bytes)
							DecodedImage(image.rgba, image.width, image.height)
						} catch (_: Exception) {
							null
						}
					}
				},
				readPng = readBytes,
			)
	}
}