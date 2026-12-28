package org.umamo.ui.model.clipboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.umamo.edit.DocumentKey
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.storage.UmamoLog
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.measureTimedValue

/** How many tiles are read at once: enough to be quick, and few enough that their pixels do not add up in memory. */
private const val TILES_READ_AT_ONCE = 4

/**
 * Lets go of each open document as another takes its place ([releaseDocument]).
 *
 * @param DocumentKey?    document  The open document, or null for none.
 * @param EditorClipboard clipboard The application's clipboard.
 * @param CoroutineScope  scope     Where the reading runs, which has to outlast the document.
 */
@Composable
internal fun ReleaseClosedDocuments(document: DocumentKey?, clipboard: EditorClipboard, scope: CoroutineScope) {
	DisposableEffect(document, clipboard) {
		onDispose {
			if (document != null) {
				scope.launch { clipboard.releaseDocument(document) }
			}
		}
	}
}

/**
 * Lets go of a document that is closing: The art of what was copied from it is kept as PNGs of its own, so the document
 * can leave memory and a paste still has its pixels.  The reading runs off the UI thread, and a paste made meanwhile
 * takes the art from the closing document.
 *
 * @param DocumentKey document The document that is closing.
 */
internal suspend fun EditorClipboard.releaseDocument(document: DocumentKey) {
	val held = (content as? ClipboardContent.Objects)?.takeIf { objects -> objects.document === document } ?: return
	val tileIds = held.objects.model.atlas.tiles.map { tile -> tile.id }
	val (pngs, elapsed) = withContext(Dispatchers.Default.limitedParallelism(TILES_READ_AT_ONCE)) { measureTimedValue { pngsOf(tileIds, held.art) } }

	update(held.objects) { current -> current.copy(art = SourceArtRasters.fromPng(pngs::get)) }

	if (tileIds.isNotEmpty()) {
		UmamoLog.info("clipboard: kept ${pngs.size} tile(s), ${pngs.values.sumOf { png -> png.size.toLong() } / 1024} KiB, of the document that closed, in ${elapsed.inWholeMilliseconds} ms")
	}
}

/**
 * The PNG of each tile.  A tile that has no usable pixels is left out, for the paste to say so.
 *
 * @param List<AtlasTileId> tileIds The tiles.
 * @param SourceArtRasters  art     Their pixels.
 * @return Map<AtlasTileId, ByteArray> The PNGs.
 */
private suspend fun pngsOf(tileIds: List<AtlasTileId>, art: SourceArtRasters): Map<AtlasTileId, ByteArray> =
	coroutineScope {
		tileIds
			.map { tileId ->
				async {
					try {
						art.pngOf(tileId)?.let { png -> tileId to png }
					} catch (failure: CancellationException) {
						throw failure
					} catch (failure: Exception) {
						UmamoLog.error("clipboard: the art of tile '${tileId.raw}' could not be kept", failure)

						null
					}
				}
			}.awaitAll()
			.filterNotNull()
			.toMap()
	}