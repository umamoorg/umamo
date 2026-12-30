package org.umamo.ui.document

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import org.umamo.edit.seed.ParameterTemplate
import org.umamo.format.FileKind
import org.umamo.format.FileRole
import org.umamo.format.FormatCodec
import org.umamo.format.FormatRegistry
import org.umamo.format.art.SourceArt
import org.umamo.format.binary.contentHashOf
import org.umamo.format.raster.RasterImage
import org.umamo.format.raster.rasterToSourceArt
import org.umamo.interop.art.ArtSourceDescriptor
import org.umamo.interop.art.ArtworkAnchor
import org.umamo.interop.art.BirthMeshMode
import org.umamo.interop.art.BirthMesher
import org.umamo.interop.art.SourceArtImport
import org.umamo.interop.art.SourceArtImportNotice
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.art.SourceArtImportResult
import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.model.artwork.LoggedSourceFilePresence
import org.umamo.ui.model.artwork.SourceFilePresence
import org.umamo.ui.model.artwork.describeImportNotice
import org.umamo.ui.model.artwork.resolveBirths
import org.umamo.ui.model.repack.AtlasRepackRefusalReason
import org.umamo.ui.model.repack.packModelAtOpen
import org.umamo.ui.progress.ProgressHandle
import org.umamo.ui.progress.ProgressLabels
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.initialLiveParams

/**
 * Shared file-presence probe using okio on the IO dispatcher.  URIs and unreadable paths report as unknown (null)
 * so callers do not treat uncheckable paths as missing.  The catch sits inside `withContext` so cancellation
 * propagates instead of being swallowed.
 */
internal val systemSourceFilePresence: SourceFilePresence =
	LoggedSourceFilePresence { path ->
		if (isFileSystemPath(path)) {
			withContext(Dispatchers.IO) { runCatching { FileSystem.SYSTEM.exists(path.toPath()) }.getOrNull() }
		} else {
			null
		}
	}::probe

/** File extensions accepted by File > Import > Artwork, derived from [FormatRegistry]. */
internal val artworkImportExtensions: List<String> = FormatRegistry.extensionsFor(FileRole.Artwork)

/**
 * A document created from a layered artwork file (PSD, CLIP, KRA) or a single-layer flat raster.
 * No source-format graph is retained, so CMO3 export synthesizes a fresh graph on export.
 *
 * @property List importNotices Import notices emitted during load, already logged.
 */
class ArtDocument(
	override val path: String,
	override val puppet: PuppetModel,
	override val textures: PuppetTextures,
	override val artRasters: SourceArtRasters,
	override val liveParams: LiveParams,
	val importNotices: List<SourceArtImportNotice>,
) : PuppetDocument

/**
 * Resolves [SourceArtImportOptions] from [template], [anchor], and [birthMesh].
 *
 * @param ParameterTemplate template  The parameter set to seed.
 * @param ArtworkAnchor     anchor    Where a later file is anchored on the rig's canvas.
 * @param BirthMeshMode     birthMesh The mesh each new drawable starts with.
 * @return SourceArtImportOptions The import options.
 */
fun artworkImportOptions(
	template: ParameterTemplate = ParameterTemplate.Default,
	anchor: ArtworkAnchor = ArtworkAnchor.Default,
	birthMesh: BirthMeshMode = BirthMeshMode.Quad,
): SourceArtImportOptions = SourceArtImportOptions(parameters = template.parameters, anchor = anchor, birthMesh = birthMesh)

/**
 * A layered artwork file, or a flat raster wrapped as one layer, read for the artwork paths: the
 * document open and Add Artwork into an open document.
 *
 * @property SourceArt art          The parsed source art.
 * @property FileKind  kind         The format it was read from.
 * @property String    contentHash  The whole-file content hash of the bytes it was read from.
 * @property Long?     lastModified The file's modification time (epoch milliseconds) when read, or null
 *                                  when the bytes came without a file the platform can stat.
 */
class ReadArtwork(
	val art: SourceArt,
	val kind: FileKind,
	val contentHash: String,
	val lastModified: Long? = null,
)

/**
 * The modification time of the file at [path], or null when there is no such file or the string is
 * not a path the platform can stat (a content uri).
 *
 * @param String path The stored path.
 * @return Long? The time in epoch milliseconds, or null.
 */
fun fileModifiedAtMillis(path: String): Long? {
	if (!isFileSystemPath(path)) {
		return null
	}

	return runCatching { FileSystem.SYSTEM.metadataOrNull(path.toPath())?.lastModifiedAtMillis }.getOrNull()
}

/**
 * Parses [bytes] as artwork if they match a registered layered or flat-raster format, or returns null
 * for non-art formats, unrecognized files, or parse failures (which are logged).
 *
 * @param ByteArray bytes The file contents.
 * @param String    name  The file name for extension fallback and logging.
 * @return ReadArtwork? The art and its format, or null.
 */
fun readArtwork(bytes: ByteArray, name: String): ReadArtwork? {
	val codec = FormatRegistry.detect(bytes, name) ?: return null

	return runCatching { artworkOf(codec, bytes, name)?.let { art -> ReadArtwork(art, codec.kind, contentHashOf(bytes)) } }
		.getOrElse { failure ->
			UmamoLog.error("failed to read artwork $name", failure)
			null
		}
}

/**
 * Reads and parses the artwork file at a file-system [path] off the calling thread.  Returns null for
 * content URIs, missing or unreadable files, or non-art bytes; failures are logged.
 *
 * @param String path The recorded path.
 * @return ReadArtwork? The art and its format, or null.
 */
suspend fun readArtworkAt(path: String): ReadArtwork? {
	if (!isFileSystemPath(path)) {
		return null
	}

	val bytes =
		withContext(Dispatchers.IO) {
			runCatching { FileSystem.SYSTEM.read(path.toPath()) { readByteArray() } }
				.getOrElse { failure ->
					UmamoLog.error("failed to read artwork at $path", failure)
					null
				}
		} ?: return null
	val name = path.toPath().name
	val lastModified = withContext(Dispatchers.IO) { fileModifiedAtMillis(path) }
	val read = withContext(Dispatchers.Default) { readArtwork(bytes, name) } ?: return null

	return ReadArtwork(read.art, read.kind, read.contentHash, lastModified)
}

/**
 * The source art [codec] reads out of [bytes]: a layered reader's document as it is, a flat raster
 * wrapped as one layer, or null for a kind that is not artwork at all.
 *
 * @param FormatCodec codec The detected codec.
 * @param ByteArray   bytes The file contents.
 * @param String      name  The file name (a flat raster's one layer is named after it).
 * @return SourceArt? The art, or null for a non-art kind.
 */
internal fun artworkOf(codec: FormatCodec<*>, bytes: ByteArray, name: String): SourceArt? =
	// detect returns a star-projected FormatCodec<*>; each kind's read result is cast to the model
	// type that kind's codec is known to produce.
	when (codec.kind) {
		FileKind.Psd, FileKind.Clip, FileKind.Kra -> codec.read(bytes) as SourceArt
		FileKind.Png, FileKind.Bmp, FileKind.Jpeg, FileKind.WebP, FileKind.Tiff -> rasterToSourceArt(codec.read(bytes) as RasterImage, name)
		FileKind.Cmo3, FileKind.Moc3, FileKind.Json, FileKind.Uma -> null
	}

/**
 * Builds an [ArtDocument] from parsed source art, generating birth meshes sequentially.
 * Callers such as [loadDocument] are responsible for catching reader or packer exceptions.
 *
 * @param SourceArt              art          The parsed source art.
 * @param FileKind               kind         The format it was read from.
 * @param String                 name         The file name.
 * @param String                 path         The stored path or URI string recorded on the document.
 * @param SourceArtImportOptions options      The seed parameters, threshold, and margin.
 * @param String?                contentHash  The whole-file content hash of the source bytes.
 * @param Long?                  lastModified The file's modification time, or null when unknown.
 * @param ProgressHandle?        progress     Progress handle for atlas packing, or null.
 * @return DocumentLoad The loaded document, or NoArtLayers when nothing in the file can be rigged.
 */
internal fun buildArtDocument(
	art: SourceArt,
	kind: FileKind,
	name: String,
	path: String,
	options: SourceArtImportOptions,
	contentHash: String? = null,
	lastModified: Long? = null,
	progress: ProgressHandle? = null,
): DocumentLoad {
	val imported = SourceArtImport.fromSourceArt(art, ArtSourceDescriptor(name, path.takeIf { stored -> stored.isNotEmpty() }, kind.extension, contentHash, lastModified), options)

	return finishArtDocument(imported.withBirths(BirthMesher.resolveSequentially(imported.pendingBirths)), name, path, progress)
}

/**
 * [buildArtDocument] with the birth meshes made in parallel and counted on [progress]: what an open from
 * the app runs, off the UI thread.
 *
 * @param SourceArt              art          The parsed source art.
 * @param FileKind               kind         The format it was read from.
 * @param String                 name         The file name.
 * @param String                 path         The stored path or URI string recorded on the document.
 * @param SourceArtImportOptions options      The seed parameters, threshold, margin, and birth mesh.
 * @param String?                contentHash  The whole-file content hash of the bytes the art was read from.
 * @param Long?                  lastModified The file's modification time when read; null when unknown.
 * @param ProgressHandle?        progress     Counts the birth meshes and says when the atlas packs, or null.
 * @return DocumentLoad The loaded document, or NoArtLayers when nothing in the file can be rigged.
 */
internal suspend fun buildArtDocumentConcurrently(
	art: SourceArt,
	kind: FileKind,
	name: String,
	path: String,
	options: SourceArtImportOptions,
	contentHash: String?,
	lastModified: Long?,
	progress: ProgressHandle?,
): DocumentLoad {
	val imported = SourceArtImport.fromSourceArt(art, ArtSourceDescriptor(name, path.takeIf { stored -> stored.isNotEmpty() }, kind.extension, contentHash, lastModified), options)

	return finishArtDocument(imported.withBirths(resolveBirths(imported.pendingBirths, cache = null, progress)), name, path, progress)
}

/**
 * Packs the imported drawables' atlas, logs notices, and returns the assembled [ArtDocument].
 *
 * @param SourceArtImportResult imported The import, its births landed.
 * @param String                name     The file name.
 * @param String                path     The stored path or URI string recorded on the document.
 * @param ProgressHandle?       progress Progress handle for atlas packing, or null.
 * @return DocumentLoad The loaded document, or NoArtLayers when nothing in the file can be rigged.
 */
private fun finishArtDocument(imported: SourceArtImportResult, name: String, path: String, progress: ProgressHandle?): DocumentLoad {
	if (imported.puppet.drawables.isEmpty()) {
		for (notice in imported.notices) {
			UmamoLog.warn("import: ${describeImportNotice(notice)}")
		}

		UmamoLog.error("failed to import $path: no layer has pixels to rig")

		return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.NoArtLayers, name))
	}

	// Wrap each raster once so cached and uncached reads return the same instance for renderer identity checks.
	val decodedByTile = imported.rasterByTile.mapValues { (_, raster) -> DecodedImage(raster.rgba, raster.width, raster.height) }
	val decodeRaster: (AtlasTileId) -> DecodedImage? = { tileId -> decodedByTile[tileId] }
	progress?.stage(ProgressLabels.ATLAS_PACKING)
	val packed = packModelAtOpen(imported.puppet, decodeRaster)
	val notices =
		imported.notices +
			packed.refusals.map { refusal ->
				when (refusal.reason) {
					AtlasRepackRefusalReason.LargerThanPage -> SourceArtImportNotice.LayerLargerThanPage(refusal.tileName)
					else -> SourceArtImportNotice.LayerNotPacked(refusal.tileName, refusal.reason.name)
				}
			}

	for (notice in notices) {
		UmamoLog.warn("import: ${describeImportNotice(notice)}")
	}

	val puppet = packed.model
	UmamoLog.info(
		"import: $name -> ${puppet.drawables.size} drawable(s), ${puppet.parts.size} part(s), ${puppet.atlas.pages.size} page(s)," +
			" ${puppet.parameters.size} parameter(s); ${notices.size} note(s)",
	)

	return DocumentLoad.Loaded(ArtDocument(path, puppet, packed.textures, SourceArtRasters(decodeRaster), initialLiveParams(puppet), notices))
}