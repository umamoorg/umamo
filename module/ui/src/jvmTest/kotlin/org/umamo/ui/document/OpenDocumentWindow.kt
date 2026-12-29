package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import org.umamo.edit.EditorSession
import org.umamo.format.cmo3.Cmo3
import org.umamo.format.uma.UmaModel
import org.umamo.interop.ExportNotice
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.pasteObjectsLauncher
import org.umamo.ui.model.repack.AtlasRepackHost
import java.io.File
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * An open document and what the shell drives it with, for a test that edits, saves, and exports it the way the app does.
 *
 * @property PuppetDocument document The document.
 * @property CoroutineScope scope    Where its work launches.
 * @param File folder Where a save is written.
 */
internal open class OpenDocumentWindow(val document: PuppetDocument, val scope: CoroutineScope, private val folder: File) {
	val session = EditorSession(document.puppet, document.liveParams.values)
	val rasters: SourceArtRasters = document.artRasters
	val pages = SessionAtlasPages(session, document.puppet.atlas, document.textures, rasters)
	val host =
		AtlasRepackHost(
			session = session,
			artRasters = rasters,
			sessionAtlasPages = pages,
			premultipliedAlpha = document.textures.premultipliedAlpha,
			scope = scope,
			report = { report -> error("must not refuse: ${report.refusals.joinToString { refusal -> refusal.tileName }}") },
			rememberOptions = { _, _ -> },
		)
	private var base: UmaModel = (document as? UmaDocument)?.uma ?: UmaModel.create(umamoWriterInfo())

	/** The one color of a tile's art. */
	fun valueOf(tileId: AtlasTileId): Int? = valueIn(rasters, tileId)

	/** Pastes what [clipboard] holds, and waits for it to land. */
	suspend fun paste(clipboard: EditorClipboard) {
		val launchedBefore = scope.coroutineContext.job.children.toSet()
		pasteObjectsLauncher(host, clipboard)(assertIs<ClipboardContent.Objects>(clipboard.content), null, null) { true }
		(scope.coroutineContext.job.children.toSet() - launchedBefore).forEach { child -> child.join() }
	}

	/** Waits for the pages on screen to be the ones of the model. */
	suspend fun awaitPages() {
		withTimeout(60_000) {
			while (pages.binding.value.atlas !== session.model.value.atlas) {
				yield()
			}
		}
	}

	/** Saves over the last save, or over the file the document was opened from. */
	suspend fun save(): File {
		awaitPages()
		val target = File(folder, "saved.uma")
		val outcome = writeUmaDocument(document, base, session.model.value, pages.binding.value, JsonObject(emptyMap()), PlatformFile(target))
		base = assertIs<UmaWriteOutcome.Written>(outcome, "the save succeeds: ${(outcome as? UmaWriteOutcome.Failed)?.reason}").uma

		return target
	}

	/** Exports a CMO3, which must have nothing to report but what [expected] accepts. */
	suspend fun export(expected: (ExportNotice) -> Boolean = { false }): ByteArray {
		awaitPages()
		val prepared = prepareCmo3Export(document, exportedModelFor(document, session), pages.binding.value.textures, "tiles", nowMillis = 0L, obfuscateKey = 0)
		assertTrue(prepared.report.notices.all(expected), "${prepared.report.notices}")

		return Cmo3.write(prepared.model)
	}
}

/** The one color of the art [rasters] holds for a tile. */
internal fun valueIn(rasters: SourceArtRasters, tileId: AtlasTileId): Int? = rasters.decodeRaster(tileId)?.let { image -> image.rgba[0].toInt() }

/** Opens a file's bytes as the app does. */
internal suspend fun opened(bytes: ByteArray, name: String, path: String): PuppetDocument =
	assertIs<PuppetDocument>(assertIs<DocumentLoad.Loaded>(loadDocument(bytes, name, path)).document)

/** Runs [block] with the window's pages following its session. */
internal suspend fun <TWindow : OpenDocumentWindow> TWindow.whileOpen(block: suspend TWindow.() -> Unit) {
	val follower = scope.launch { pages.follow() }

	try {
		block()
	} finally {
		follower.cancel()
	}
}