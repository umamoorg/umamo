package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okio.IOException
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.format.raster.fittedInto
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaEntryKind
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.UmaWriteException
import org.umamo.format.uma.textures.UmaPixelSource
import org.umamo.format.uma.textures.UmaRenderPagePixels
import org.umamo.interop.uma.UmaDocumentBridge
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.storage.writeReplacing
import org.umamo.ui.model.thumbnails.DrawableThumbnailer
import org.umamo.ui.viewport.AtlasPageBinding

/** Target edge size for the saved thumbnail (UMA §5.6). */
const val UMA_THUMBNAIL_SIZE = 256

/**
 * Writes [model] as a `.uma` file at [destination], overlaid onto [base].
 *
 * Takes pre-snapshotted inputs so encoding can run off the UI thread.  Editor state is applied as a merge
 * patch over [base] (docs/format/UMA.md §7.5).
 *
 * @param PuppetDocument   document    Open document supplying source pixels.
 * @param UmaModel         base        Base `.uma` model to overlay.
 * @param PuppetModel      model       Snapshotted puppet model.
 * @param AtlasPageBinding binding     Snapshotted atlas page binding.
 * @param JsonObject       editorState Editor state merge patch, or empty.
 * @param PlatformFile     destination Output file destination.
 * @param RasterImage?     thumbnail   Rendered square thumbnail of size [UMA_THUMBNAIL_SIZE], or null to composite on CPU.
 * @return UmaWriteOutcome Written model, or the failure reason.
 */
suspend fun writeUmaDocument(
	document: PuppetDocument,
	base: UmaModel,
	model: PuppetModel,
	binding: AtlasPageBinding,
	editorState: JsonObject,
	destination: PlatformFile,
	thumbnail: RasterImage? = null,
): UmaWriteOutcome {
	val encoded =
		withContext(Dispatchers.Default) {
			try {
				val modelDocument = UmaDocumentBridge.documentOf(base, model, pixelSourceFor(document, base, model, binding, thumbnail))
				// UMA §7.5: patch editor state unless the base holds an entry newer than this version reads.
				val written = if (modelDocument.holdsTooNewEntry(UmaEntryKind.Editor)) modelDocument else modelDocument.withEditorState(editorState)
				UmaWriteOutcome.Written(written) to Uma.write(written)
			} catch (failure: UmaWriteException) {
				UmamoLog.error("save: ${destination.name} refused", failure)

				return@withContext UmaWriteOutcome.Failed(failure.message ?: failure.detail) to null
			} catch (failure: IllegalStateException) {
				// Defensive guard against codec rejection of a read-only document.
				UmamoLog.error("save: ${destination.name} refused", failure)

				return@withContext UmaWriteOutcome.Failed(failure.message.orEmpty()) to null
			}
		}
	val (outcome, bytes) = encoded

	if (bytes == null) {
		return outcome
	}

	return try {
		// Finish writing the encoded bytes even if the caller scope cancels mid-save to avoid partial files.
		withContext(NonCancellable) { destination.writeReplacing(bytes) }
		outcome
	} catch (failure: IOException) {
		UmamoLog.error("save: could not write ${destination.name}", failure)
		UmaWriteOutcome.Failed(failure.message ?: "the file could not be written")
	}
}

/**
 * Collects tile PNGs missing from [base], render page policy, and thumbnail bytes for [UmaDocumentBridge].
 *
 * Pre-fetches tile PNGs before layout so the pixel lambda performs no decoding or encoding.  Falls back to
 * CPU compositing when [thumbnail] is null.
 *
 * @param PuppetDocument   document  Open document.
 * @param UmaModel         base      Base `.uma` model.
 * @param PuppetModel      model     Model being written.
 * @param AtlasPageBinding binding   Snapshotted atlas pages.
 * @param RasterImage?     thumbnail Rendered thumbnail, or null to composite on CPU.
 * @return UmaPixelSource Pixel provider for writing the `.uma`.
 */
private fun pixelSourceFor(document: PuppetDocument, base: UmaModel, model: PuppetModel, binding: AtlasPageBinding, thumbnail: RasterImage?): UmaPixelSource {
	val heldByBase = base.textures?.tiles.orEmpty().mapNotNull { tile -> tile.path?.let { tile.id } }.toHashSet()
	val tilePngs = HashMap<String, ByteArray?>()

	for (tile in model.atlas.tiles) {
		if (tile.id.raw !in heldByBase) {
			tilePngs[tile.id.raw] = document.artRasters.pngOf(tile.id)
		}
	}

	// Keep origin render pages only at the document baseline; derive from tiles after repacking (UMA §5.5).
	val atBaseline = binding.textures === document.textures
	val renderPages: UmaRenderPagePixels =
		when {
			!atBaseline -> UmaRenderPagePixels.Derived
			document is UmaDocument -> if (document.storedPages != null) UmaRenderPagePixels.Retained else UmaRenderPagePixels.Derived
			document is Cmo3Document && document.pageSet.pageBytes.isNotEmpty() -> UmaRenderPagePixels.Stored(document.pageSet.pageBytes, document.pageSet.atlasIndexByDrawableId)
			document is Moc3Document -> UmaRenderPagePixels.Stored(document.pagePngs(), document.textures.atlasIndexByDrawableId)
			else -> UmaRenderPagePixels.Derived
		}
	val thumbnailRaster = thumbnail ?: DrawableThumbnailer(model, binding.textures).modelRasterFor()?.fittedInto(UMA_THUMBNAIL_SIZE)

	return UmaPixelSource({ tileId -> tilePngs[tileId] }, renderPages, thumbnailRaster?.let(PngCodec::write))
}