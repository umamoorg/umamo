package org.umamo.ui.model.clipboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.umamo.edit.DocumentKey
import org.umamo.render.SourceArtRasters
import org.umamo.storage.UmamoLog
import kotlin.time.measureTimedValue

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
	// A tile that has no usable pixels is left out, for the paste to say so.
	val (pngs, elapsed) = measureTimedValue { readTiles(tileIds, held.art::pngOf) }

	update(held.objects) { current -> current.copy(art = SourceArtRasters.fromPng(pngs::get)) }

	if (tileIds.isNotEmpty()) {
		UmamoLog.info("clipboard: kept ${pngs.size} tile(s), ${pngs.values.sumOf { png -> png.size.toLong() } / 1024} KiB, of the document that closed, in ${elapsed.inWholeMilliseconds} ms")
	}
}