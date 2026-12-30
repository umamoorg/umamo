package org.umamo.ui.document

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.umamo.format.art.LayerRaster
import org.umamo.format.art.SourceArt
import org.umamo.format.art.SourceLayerKind
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.interop.art.documentSourceArtOf
import org.umamo.interop.art.placedFor
import org.umamo.interop.cmo3.import.cmo3SourceArtOf
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.model.artwork.SourceFilePresence

/** Where a listed file's art came from when an operation read it. */
internal enum class SourceReadOrigin {
	/** The file itself, from disk. */
	File,

	/** The layer images the official editor decomposed into a CMO3 the document is open from. */
	Cmo3Layers,

	/** The art tiles held by the document for each bound layer. */
	DocumentTiles,
}

/**
 * One listed file's art as an operation read it.
 *
 * @property SourceArt        art          The art.
 * @property String?          contentHash  The whole-file hash of the bytes it came from, or null when it did not come from the file.
 * @property Long?            lastModified The file's modification time when read, or null when it did not come from the file.
 * @property SourceReadOrigin origin       Where the art came from.
 * @property List?            inventory    The inventory the operation must keep for the file, or null to take the art's own: a
 *                                         read of the document's tiles keeps the record's rows as they are, since those tiles carry no hashes or review flags of
 *                                         their own to rewrite them with.
 */
internal class SourceRead(
	val art: SourceArt,
	val contentHash: String?,
	val lastModified: Long?,
	val origin: SourceReadOrigin,
	val inventory: List<ArtSourceLayer>? = null,
)

/**
 * Reads a listed source from [path] and places its art on the document canvas using [source]'s offset.
 *
 * @param ArtSource source The listed file, for its offset.
 * @param String    path   The path to read.
 * @return ReadArtwork? The placed read, or null when the file yields no art.
 */
internal suspend fun readListedArtworkAt(source: ArtSource, path: String): ReadArtwork? {
	val read = readArtworkAt(path) ?: return null

	return ReadArtwork(read.art.placedFor(source), read.kind, read.contentHash, read.lastModified)
}

/**
 * Reads a listed source's art from disk when available, falling back to the CMO3's decomposed layer PNGs and
 * then to the document's own tiles.  The fallbacks are already in document canvas coordinates.
 *
 * @param PuppetDocument     puppetDocument The open document the file is listed on.
 * @param PuppetModel        model          The session's current model.
 * @param ArtSource          source         The listed file.
 * @param SourceFilePresence presence       The file-presence probe.
 * @return SourceRead? The art and where it came from, or null when nothing could be read.
 */
internal suspend fun readSourceArt(
	puppetDocument: PuppetDocument,
	model: PuppetModel,
	source: ArtSource,
	presence: SourceFilePresence = systemSourceFilePresence,
): SourceRead? {
	val path = source.path

	if (path == null) {
		UmamoLog.info("read artwork: '${source.name}' has no recorded path")
	} else if (presence(path) != true) {
		UmamoLog.info("read artwork: '${source.name}' is not at $path")
	} else {
		val read = readListedArtworkAt(source, path)

		if (read != null) {
			UmamoLog.info("read artwork: '${source.name}' read from $path")

			return SourceRead(read.art, read.contentHash, read.lastModified, SourceReadOrigin.File)
		}

		UmamoLog.warn("read artwork: '${source.name}' at $path could not be read")
	}

	val cmo3Document = puppetDocument as? Cmo3Document
	// CMO3: CModelSource is the graph root the decomposed CLayeredImage tree hangs off.
	val root = cmo3Document?.cmo3?.root as? CModelSource

	if (cmo3Document != null && root != null) {
		val art = withContext(Dispatchers.Default) { cmo3SourceArtOf(root, source.id) { resource -> cmo3Document.cmo3.extractLayerPng(resource) } }

		if (art != null) {
			UmamoLog.info("read artwork: '${source.name}' read from the CMO3's own decomposed layers instead")

			return SourceRead(art, contentHash = null, lastModified = null, origin = SourceReadOrigin.Cmo3Layers)
		}
	}

	val held =
		documentSourceArtOf(model, source.id) { tileId ->
			puppetDocument.artRasters.decodeRaster(tileId)?.let { decoded -> LayerRaster(decoded.width, decoded.height, decoded.rgba) }
		}

	if (held == null) {
		UmamoLog.warn("read artwork: '${source.name}' has nothing the document holds to read instead")

		return null
	}

	val withPixels = held.layers.count { layer -> layer.kind == SourceLayerKind.Raster }
	UmamoLog.info("read artwork: '${source.name}' read from the art the document holds instead ($withPixels of ${held.layers.size} layers have pixels)")

	return SourceRead(held, contentHash = null, lastModified = null, origin = SourceReadOrigin.DocumentTiles, inventory = source.layers.filter { row -> row.present })
}