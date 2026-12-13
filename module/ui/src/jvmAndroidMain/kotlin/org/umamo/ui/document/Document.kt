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
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.progress.ProgressHandle
import org.umamo.ui.viewport.LiveParams
import kotlin.coroutines.cancellation.CancellationException

/** What a document with no file is called wherever a plain string is needed (the log, an export's name). */
const val UNTITLED_DOCUMENT_NAME = "Untitled"

/** How many of a refused skinning chain's reasons one log line spells out; a broken chain can break one rule per vertex. */
private const val REFUSED_CHAIN_LOGGED_REASONS = 4

/**
 * An open editor document - a parsed source file the viewport renders.  Lives in jvmAndroidMain (not
 * commonMain) because loading goes through :format's FormatRegistry / CMO3 codec, which is JVM-only
 * API shared by the desktop-JVM and Android targets.
 */
sealed interface Document {
	/**
	 * The stored path or URI string this document was read from (the recent-files key + window title
	 * source), or null for a document that was never on disk - a new, unsaved one.
	 *
	 * Nullable rather than a placeholder string: a stand-in path would be recorded in recent files and
	 * offered as a save target, both of which name a file that does not exist.
	 */
	val path: String?

	/**
	 * File name for titles/menus, falling back to [UNTITLED_DOCUMENT_NAME] for a document with no file.
	 *
	 * Deliberately not localized - this also reaches the log and an export's suggested file name, which
	 * are stable-text surfaces.  The window title localizes the unsaved case itself.
	 */
	val displayName: String get() = path?.let(::fileDisplayName) ?: UNTITLED_DOCUMENT_NAME
}

/**
 * A document the editor shell runs a full puppet session over - the shared face of every format that
 * imports to a [PuppetModel].  The session, viewport, and panels consume only this surface, so a new
 * puppet-producing format plugs in by adding a subtype; format-specific state (the CMO3 model kept for
 * export reconcile, the MOC3 manifest and sidecars a MOC3 export re-emits) stays on the concrete type.
 *
 * Each subtype lives with its loader rather than here (`Cmo3Document` in Cmo3DocumentLoader.kt,
 * `Moc3Document` in Moc3DocumentLoader.kt, and so on), so this file holds only what every format shares.
 */
sealed interface PuppetDocument : Document {
	/** The imported runtime puppet the session edits and the viewport renders. */
	val puppet: PuppetModel

	/** The decoded atlas pages + per-drawable page index backing the puppet's preview. */
	val textures: PuppetTextures

	/**
	 * The source artwork's pixels the puppet was authored against, keyed by atlas tile.  Each
	 * drawable's link to its source tile lives in the model (`PuppetModel.atlas`), not here - this
	 * is only the lazy byte supplier.
	 *
	 * A document that retains no source art (a MOC3) still supplies a store of its own, empty to begin
	 * with, because artwork brought in afterwards decodes into it: a shared empty instance would let one
	 * document's added art read back out of the next document's store.  A surface that shows source art
	 * therefore checks for emptiness rather than assuming.
	 */
	val artRasters: SourceArtRasters

	/** The live parameter values driving the preview pose. */
	val liveParams: LiveParams

	/**
	 * The skinning chains the import was asked to merge and left as segment meshes and glue, each with its
	 * reasons - already logged, kept so the shell can say once that some were left.  Only an import of a CMO3 or
	 * a MOC3 has any.
	 */
	val refusedChains: List<RefusedChain> get() = emptyList()
}

/**
 * The model an export should write for [document]: the session's edited model when [session] belongs
 * to this document, else the document's own unedited puppet.
 *
 * A session left over from a previously opened document would export the WRONG puppet if trusted
 * blindly, so a mismatch is also logged as an error.
 *
 * @param PuppetDocument  document The document being exported.
 * @param EditorSession?  session  The shell's current session, if any.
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
 * Loads a picked or stored file into a [Document], reading through FileKit's common API so desktop
 * paths and Android SAF URIs take the same route.  A `.moc3` routes to the sidecar-discovering loader
 * instead, since its manifest, display info, and atlas pages live in sibling files - which is also why
 * the byte-level overload reports it NotOpenable.
 *
 * @param PlatformFile           file          The picked or reconstructed file handle.
 * @param SourceArtImportOptions importOptions What an artwork import seeds and trims with; ignored by
 *   the model formats.
 * @param ProgressHandle?        progress      The open's task on the status bar, told when an artwork's atlas
 *   packs; or null.
 * @param Boolean                liftSkinning  Whether a CMO3 or MOC3 import merges each skinning chain into one
 *   drawable with bone weights; ignored by the other formats.
 * @return DocumentLoad The loaded document, or the failure reason (missing, unrecognized, or failed to parse).
 */
suspend fun loadDocument(
	file: PlatformFile,
	importOptions: SourceArtImportOptions = artworkImportOptions(),
	progress: ProgressHandle? = null,
	liftSkinning: Boolean = false,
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
		return loadMoc3Document(file, bytes, liftSkinning)
	}

	val path = file.absolutePath()

	// Artwork meshes its layers in parallel here, which the byte-level loader below cannot: it is not suspending.
	return loadDocumentWith(bytes, file.name, path, liftSkinning) { artwork, kind ->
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
 * @param Boolean                liftSkinning  Whether a CMO3 import merges each skinning chain into one drawable
 *   with bone weights; ignored by the other formats.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
fun loadDocument(
	bytes: ByteArray,
	name: String,
	path: String,
	importOptions: SourceArtImportOptions = artworkImportOptions(),
	progress: ProgressHandle? = null,
	liftSkinning: Boolean = false,
): DocumentLoad =
	loadDocumentWith(bytes, name, path, liftSkinning) { artwork, kind ->
		buildArtDocument(artwork, kind, name, path, importOptions, contentHashOf(bytes), fileModifiedAtMillis(path), progress)
	}

/**
 * The format detection and the branch every loader shares: a native document, a CMO3, artwork handed to
 * [buildArt], or a failure - logged, never thrown, except a cancellation, which propagates.  Inline so a
 * suspending loader can pass a suspending art build.
 *
 * @param ByteArray bytes        The file contents.
 * @param String    name         The file name.
 * @param String    path         The stored path or URI string.
 * @param Boolean   liftSkinning Whether a CMO3 import merges its skinning chains.
 * @param Function  buildArt     Builds the document from parsed artwork and the format it came in.
 * @return DocumentLoad The loaded document, or the failure reason.
 */
private inline fun loadDocumentWith(bytes: ByteArray, name: String, path: String, liftSkinning: Boolean, buildArt: (SourceArt, FileKind) -> DocumentLoad): DocumentLoad =
	runCatching {
		val codec = FormatRegistry.detect(bytes, name)

		if (codec == null) {
			UmamoLog.warn("$path is not a format that Umamo recognizes")

			return@runCatching DocumentLoad.Failed(DocumentOpenFailure(DocumentOpenError.Unrecognized, name))
		}

		// The native document: read whole, never imported.
		if (codec.kind == FileKind.Uma) {
			return@runCatching buildUmaDocument(bytes, name, path)
		}

		if (codec.kind == FileKind.Cmo3) {
			// detect returns a star-projected FormatCodec<*>; each kind's read result is cast to the model
			// type that kind's codec is known to produce.
			return@runCatching buildCmo3Document(codec.read(bytes) as Cmo3Model, name, path, liftSkinning)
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

/**
 * Logs each skinning chain an import was asked to merge and left as its segment meshes and glue, with what stopped
 * it.  The shell only says that some were left, so the reasons are read here.
 *
 * @param String             path          The imported file.
 * @param PuppetModel        puppet        The imported puppet, for the segments' names.
 * @param List<RefusedChain> refusedChains The chains left as they are.
 */
internal fun logRefusedChains(path: String, puppet: PuppetModel, refusedChains: List<RefusedChain>) {
	if (refusedChains.isEmpty()) {
		return
	}

	val nameById = puppet.drawables.associate { drawable -> drawable.id to drawable.name }

	for (chain in refusedChains) {
		val names = chain.segmentIds.joinToString { segmentId -> nameById[segmentId] ?: segmentId.raw }
		val reasons = chain.violations.take(REFUSED_CHAIN_LOGGED_REASONS).joinToString("; ") { violation -> violation.description }
		val unlisted = chain.violations.size - REFUSED_CHAIN_LOGGED_REASONS
		val tail = if (unlisted > 0) "; and $unlisted more" else ""
		UmamoLog.warn("import: $path: the glued meshes $names were not merged into one mesh with bone weights: $reasons$tail")
	}
}