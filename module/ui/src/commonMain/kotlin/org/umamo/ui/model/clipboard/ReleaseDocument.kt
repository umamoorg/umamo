package org.umamo.ui.model.clipboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.umamo.edit.DocumentKey
import org.umamo.render.SourceArtRasters
import org.umamo.storage.UmamoLog
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.measureTimedValue

/**
 * Releases copied art references held from the previous document whenever the open document changes.
 *
 * @param DocumentKey?    document  The open document, or null when none is open.
 * @param EditorClipboard clipboard The application clipboard.
 * @param CoroutineScope  scope     Scope that outlives the closing document.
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
 * Detaches clipboard art from a closing document by encoding its tiles as standalone PNGs off the UI thread.
 * The document is let go of even when its art cannot be kept, and a paste then reports that art as missing.
 *
 * @param DocumentKey document The closing document.
 */
internal suspend fun EditorClipboard.releaseDocument(document: DocumentKey) {
	val held = (content as? ClipboardContent.Objects)?.takeIf { objects -> objects.document === document } ?: return
	val tileIds = held.objects.model.atlas.tiles.map { tile -> tile.id }
	// Tiles without usable pixels are omitted so paste reports them as missing.
	val (pngs, elapsed) =
		measureTimedValue {
			try {
				readTiles(tileIds, held.art::pngOf)
			} catch (failure: CancellationException) {
				throw failure
			} catch (failure: Throwable) {
				// Catch all failures including OOM, which would otherwise end every other job of the window.
				UmamoLog.error("clipboard: the copied art of the document that closed could not be kept", failure)

				emptyMap()
			}
		}

	update(held.objects) { current -> current.copy(art = SourceArtRasters.fromPng(pngs::get)) }

	if (tileIds.isNotEmpty()) {
		UmamoLog.info("clipboard: kept ${pngs.size} tile(s), ${pngs.values.sumOf { png -> png.size.toLong() } / 1024} KiB, of the document that closed, in ${elapsed.inWholeMilliseconds} ms")
	}
}