package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import org.umamo.edit.EditorSession
import org.umamo.format.FileKind
import org.umamo.format.FormatRegistry
import org.umamo.format.art.SourceArt
import org.umamo.format.binary.contentHashOf
import org.umamo.format.cmo3.Cmo3Model
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.skinning.RefusedChain
import org.umamo.interop.skinning.StoredChains
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.progress.ProgressHandle
import org.umamo.ui.viewport.LiveParams
import kotlin.coroutines.cancellation.CancellationException

/** What a document with no file is called wherever a plain string is needed (the log, an export's name). */
const val UNTITLED_DOCUMENT_NAME = "Untitled"

/**
 * An open editor document backed by a parsed source file.  Lives in jvmAndroidMain because loading
 * goes through `:format`'s JVM-only codecs.
 */
sealed interface Document {
	/**
	 * The stored path or URI string (recent-files key and window title source), or null for an unsaved document.
	 */
	val path: String?

	/**
	 * Unlocalized file name for titles, logs, and suggested export names, defaulting to [UNTITLED_DOCUMENT_NAME].
	 * The window title localizes the unsaved case separately.
	 */
	val displayName: String get() = path?.let(::fileDisplayName) ?: UNTITLED_DOCUMENT_NAME
}

/**
 * Shared interface for every document format that imports to a [PuppetModel].
 * Format-specific state stays on concrete subtypes alongside their loaders.
 */
sealed interface PuppetDocument : Document {
	/** The imported runtime puppet the session edits and the viewport renders. */
	val puppet: PuppetModel

	/** The decoded atlas pages + per-drawable page index backing the puppet's preview. */
	val textures: PuppetTextures

	/**
	 * Lazy source-artwork pixel store keyed by atlas tile.  Formats with no retained art (such as MOC3)
	 * still provide a per-document empty store because newly added artwork decodes into it.
	 */
	val artRasters: SourceArtRasters

	/** The live parameter values driving the preview pose. */
	val liveParams: LiveParams

	/**
	 * The skinning chains the import left as segment meshes and glue, each with its reasons - already logged,
	 * kept so the shell can say once that some were left.  Only an import of a CMO3 or a MOC3 has any.
	 */
	val refusedChains: List<RefusedChain> get() = emptyList()

	/**
	 * The file the puppet's skinning chains were merged from: the puppet as that file stores it, and the record
	 * of each merged chain.  An export writes each skin back onto it, under the file's own ids.  Held for the
	 * document's life and never saved, and null for a document whose file held no chain or that has no such file.
	 */
	val storedChains: StoredChains? get() = null
}

/**
 * Returns the model to export for [document]: the session's model if [session] belongs to this
 * document, else the document's unedited puppet.  A mismatched session is logged as an error.
 *
 * @param PuppetDocument document The document being exported.
 * @param EditorSession? session  The shell's current session, if any.
 * @return PuppetModel The model to export.
 */
fun exportedModelFor(document: PuppetDocument, session: EditorSession?): PuppetModel {
	val documentSession = session?.takeIf { candidate -> candidate.baselineModel === document.puppet }

	if (session != null && documentSession == null) {
		UmamoLog.error("export: session does not belong to ${document.displayName}; exporting the unedited document")
	}

	return documentSession?.model?.value ?: document.puppet
}

/**
 * The outcome of loading a file into a [Document]: the document, or the reason there is none.
 * Failures carry a [DocumentOpenFailure] so the caller can surface a localized alert (the shell's
 * document.openFailed command) instead of failing silently to the log.
 */
sealed interface DocumentLoad {
	/** Loaded successfully; [document] is ready to open. */
	class Loaded(val document: Document) : DocumentLoad

	/** Failed to load; [failure] says why and names the file. */
	class Failed(val failure: DocumentOpenFailure) : DocumentLoad
}

/**
 * Loads a picked or stored file into a [Document] via FileKit.  Routes `.moc3` files to
 * [loadMoc3Document] so sibling sidecars and atlas pages can be discovered.
 *
 * @param PlatformFile           file          The picked or reconstructed file handle.
 * @param SourceArtImportOptions importOptions What an artwork import seeds and trims with; ignored by
 *                                             the model formats.
 * @param ProgressHandle?        progress      The open's task on the status bar, told when an artwork's atlas
 *                                             packs; or null.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
suspend fun loadDocument(
	file: PlatformFile,
	importOptions: SourceArtImportOptions = artworkImportOptions(),
	progress: ProgressHandle? = null,
): DocumentLoad {
	val bytes =
		runCatching { file.readBytes() }.getOrElse { failure ->
			// A cancelled read is the caller going away, not a file that would not read.
			if (failure is CancellationException) {
				throw failure
			}

			UmamoLog.error("failed to read ${file.name}", failure)

			return DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.ReadFailed, file.name))
		}

	if (FormatRegistry.detect(bytes, file.name)?.kind == FileKind.Moc3) {
		return loadMoc3Document(file, bytes)
	}

	val path = file.absolutePath()

	// Artwork meshes its layers in parallel here, which the byte-level loader below cannot: it is not suspending.
	return loadDocumentWith(bytes, file.name, path) { artwork, kind ->
		buildArtDocumentConcurrently(artwork, kind, file.name, path, importOptions, contentHashOf(bytes), fileModifiedAtMillis(path), progress)
	}
}

/**
 * Loads [bytes] into a [Document], detecting the format from the contents via [FormatRegistry] with a
 * file-extension fallback on [name].  Failures are logged and returned, never thrown, so the UI keeps
 * the document it had.
 *
 * @param ByteArray              bytes         The file contents.
 * @param String                 name          The file name (the extension fallback for detection; the failure display name).
 * @param String                 path          The stored path or URI string recorded on the document.
 * @param SourceArtImportOptions importOptions What an artwork import seeds and trims with.
 * @param ProgressHandle?        progress      Told when an artwork's atlas packs, or null.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
fun loadDocument(
	bytes: ByteArray,
	name: String,
	path: String,
	importOptions: SourceArtImportOptions = artworkImportOptions(),
	progress: ProgressHandle? = null,
): DocumentLoad =
	loadDocumentWith(bytes, name, path) { artwork, kind ->
		buildArtDocument(artwork, kind, name, path, importOptions, contentHashOf(bytes), fileModifiedAtMillis(path), progress)
	}

/**
 * The format detection and the branch every loader shares: a native document, a CMO3, artwork handed to
 * [buildArt], or a failure - logged, never thrown, except a cancellation, which propagates.  Inline so a
 * suspending loader can pass a suspending art build.
 *
 * @param ByteArray bytes    The file contents.
 * @param String    name     The file name.
 * @param String    path     The stored path or URI string.
 * @param Function  buildArt Builds the document from parsed artwork and the format it came in.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
private inline fun loadDocumentWith(bytes: ByteArray, name: String, path: String, buildArt: (SourceArt, FileKind) -> DocumentLoad): DocumentLoad =
	runCatching {
		val codec = FormatRegistry.detect(bytes, name)

		if (codec == null) {
			UmamoLog.warn("$path is not a format that Umamo recognizes")

			return@runCatching DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.Unrecognized, name))
		}

		// The native document is read whole and never imported.
		if (codec.kind == FileKind.Uma) {
			return@runCatching buildUmaDocument(bytes, name, path)
		}

		if (codec.kind == FileKind.Cmo3) {
			// detect returns a star-projected FormatCodec<*>; each kind's read result is cast to the model
			// type that kind's codec is known to produce.
			return@runCatching buildCmo3Document(codec.read(bytes) as Cmo3Model, name, path)
		}

		val artwork = artworkOf(codec, bytes, name)

		if (artwork == null) {
			UmamoLog.warn("$path is a .${codec.kind.extension} file, which the editor shell can't open")

			return@runCatching DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.NotOpenable, name))
		}

		buildArt(artwork, codec.kind)
	}.getOrElse { failure ->
		if (failure is CancellationException) {
			throw failure
		}

		UmamoLog.error("failed to open $path", failure)
		DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.ParseFailed, name))
	}