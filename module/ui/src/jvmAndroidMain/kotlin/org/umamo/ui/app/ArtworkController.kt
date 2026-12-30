package org.umamo.ui.app

import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.umamo.edit.NoticePlacement
import org.umamo.edit.atlas.deleteTile
import org.umamo.edit.atlas.setLayerIgnored
import org.umamo.edit.atlas.setTileSources
import org.umamo.interop.art.ArtSourceDescriptor
import org.umamo.interop.art.placedFor
import org.umamo.reimport.InventoryLayerMatcher
import org.umamo.reimport.WatchedReloadResult
import org.umamo.runtime.model.ArtSourceId
import org.umamo.storage.UmamoLog
import org.umamo.ui.document.DocumentOpenError
import org.umamo.ui.document.DocumentOpenFailure
import org.umamo.ui.document.ReadArtwork
import org.umamo.ui.document.SourceReadOrigin
import org.umamo.ui.document.artworkImportExtensions
import org.umamo.ui.document.fileDisplayName
import org.umamo.ui.document.fileModifiedAtMillis
import org.umamo.ui.document.isFileSystemPath
import org.umamo.ui.document.readArtwork
import org.umamo.ui.document.readArtworkAt
import org.umamo.ui.document.readListedArtworkAt
import org.umamo.ui.document.readSourceArt
import org.umamo.ui.document.systemSourceFilePresence
import org.umamo.ui.model.artwork.AddArtworkRequest
import org.umamo.ui.model.artwork.MatchArtworkRequest
import org.umamo.ui.model.artwork.RelinkArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkRequest
import org.umamo.ui.model.artwork.ReloadArtworkResult
import org.umamo.ui.model.artwork.ReloadEntry
import org.umamo.ui.model.artwork.ReplaceArtworkRequest
import org.umamo.ui.model.artwork.SourceSuggestionState
import org.umamo.ui.model.artwork.SourceSuggestions
import org.umamo.ui.model.artwork.canTakeArtwork
import org.umamo.ui.model.artwork.refuseArtworkAdd
import org.umamo.ui.model.artwork.runAddArtwork
import org.umamo.ui.model.artwork.runMatchArtwork
import org.umamo.ui.model.artwork.runRelinkArtwork
import org.umamo.ui.model.artwork.runReloadArtwork
import org.umamo.ui.model.artwork.runReplaceArtwork
import org.umamo.ui.model.artwork.scoreSourceSuggestions
import org.umamo.ui.model.repack.AtlasRepackHost
import org.umamo.ui.progress.ProgressLabels
import org.umamo.ui.progress.track
import org.umamo.ui.settings.IMPORT_DELETE_ART_IGNORES_LAYER_KEY
import org.umamo.ui.workspace.commands.ArtworkOperations
import org.umamo.ui.workspace.commands.ImportArtworkRequest
import org.umamo.ui.workspace.commands.RelinkRequest
import org.umamo.ui.workspace.commands.ReloadScope
import org.umamo.ui.workspace.commands.ReplaceRequest

/**
 * An artwork file as picked and read for an add or a replace.
 *
 * @property ReadArtwork         read       The parsed art, its format, and its content hash.
 * @property ArtSourceDescriptor descriptor The file's name, path, format, and hash as the document records them.
 */
private class PickedArtwork(
	val read: ReadArtwork,
	val descriptor: ArtSourceDescriptor,
)

/**
 * Artwork operations for one open puppet document: Import Artwork, Reload, relink, Match Automatically,
 * Replace Artwork, Delete Art, and layer ignore.  Each reads files from the picker or file system and
 * applies the result to the session as one undoable edit without replacing the document.
 *
 * Scoped to its [OpenPuppet] so every operation lands on the matching session.  The shell registers
 * the commands (see fileArtworkCommands) and reads [operations] at dispatch to resolve the target area.
 *
 * @property EditorAppServices services The app's shared collaborators.
 * @property OpenPuppet        puppet   The open puppet document with its session and pages.
 * @property DocumentWatch?    watch    The document's artwork watcher, told how each reload ended, or null.
 */
internal class ArtworkController(
	private val services: EditorAppServices,
	private val puppet: OpenPuppet,
	private val watch: DocumentWatch?,
) {
	/**
	 * Suggestions scored by the last file-reading operation for unresolved bindings (Sources review chips).
	 * Each operation replaces entries only for the files it read.
	 */
	private val suggestions = MutableStateFlow<SourceSuggestions>(emptyMap())

	/** The published suggestions as the Sources space reads them: one instance for the controller's life. */
	val suggestionState: SourceSuggestionState = SourceSuggestionState(suggestions)

	/** Shared host for artwork operations, matching the repack report route and resolver pre-warm. */
	private val host: AtlasRepackHost =
		AtlasRepackHost(
			session = puppet.session,
			artRasters = puppet.document.artRasters,
			sessionAtlasPages = puppet.atlasPages,
			premultipliedAlpha = puppet.document.textures.premultipliedAlpha,
			scope = services.scope,
			report = { report -> services.commandRegistry.invoke("document.repackReport", report) },
			rememberOptions = { _, _ -> },
			progress = services.progress,
		)

	/**
	 * Operations handed to the shell's artwork command table.  `canReload` checks only for a real path
	 * without touching disk, because the palette queries availability on every listing.
	 */
	val operations: ArtworkOperations =
		ArtworkOperations(
			importArtwork = { request, areaId -> importArtwork(request, areaId) },
			reloadArtwork = { areaId, reloadScope -> reloadArtworkFromDisk(areaId, reloadScope) },
			relinkArtwork = { request, areaId -> relinkArtwork(request, areaId) },
			matchArtwork = { areaId -> matchArtwork(areaId) },
			replaceArtwork = { request, areaId -> replaceArtwork(request, areaId) },
			deleteArt = { request -> puppet.session.deleteTile(request.tileId, ignoreLayer = services.settings.getBoolean(IMPORT_DELETE_ART_IGNORES_LAYER_KEY) == true) },
			ignoreLayer = { request -> puppet.session.setLayerIgnored(request.ref, request.ignored) },
			canReload = { puppet.session.model.value.sources.any { source -> source.path?.let(::isFileSystemPath) == true } },
			canAddArtwork = { canTakeArtwork(puppet.session.model.value) },
		)

	/**
	 * Publishes what one operation scored: the files it read take its proposals (an empty map for a file it
	 * read and found nothing for), and every other file keeps whatever was published last.
	 *
	 * @param Set               covered   The files the operation read.
	 * @param SourceSuggestions published What it scored for them.
	 */
	private fun publishSuggestions(covered: Set<ArtSourceId>, published: SourceSuggestions) {
		suggestions.value = suggestions.value.filterKeys { (sourceId, _) -> sourceId !in covered } + published
	}

	/**
	 * Picks an artwork file and reads it, describing it the way the document records a file.  A file that
	 * will not read raises the same alert an open would.
	 *
	 * @return PickedArtwork? The read file, or null for a cancelled picker or a file that would not read.
	 */
	private suspend fun pickArtwork(): PickedArtwork? {
		val picked = services.filePicker.openFile(artworkImportExtensions) ?: return null
		val bytes =
			runCatching { picked.readBytes() }.getOrElse { failure ->
				UmamoLog.error("failed to read ${picked.name}", failure)
				services.commandRegistry.invoke("document.openFailed", DocumentOpenFailure(DocumentOpenError.ReadFailed, picked.name))

				return null
			}
		// A layered file can take seconds to parse: off the UI thread, under the add's task on the status bar.
		val read =
			services.progress.track(ProgressLabels.ARTWORK_ADDING, listOf(picked.name)) {
				withContext(Dispatchers.Default) { readArtwork(bytes, picked.name) }
			} ?: run {
				services.commandRegistry.invoke("document.openFailed", DocumentOpenFailure(DocumentOpenError.Unrecognized, picked.name))

				return null
			}
		val path = picked.absolutePath()

		return PickedArtwork(read, ArtSourceDescriptor(picked.name, path, read.kind.extension, read.contentHash, path.let(::fileModifiedAtMillis)))
	}

	/**
	 * Imports artwork files into the open document as one undoable edit per file.  When [request] has
	 * multiple paths, they run sequentially so each packs against the model left by the previous add.
	 *
	 * @param ImportArtworkRequest? request The files to add, or null to prompt with the picker.
	 * @param String?               areaId  The area where the operation strip displays.
	 */
	private fun importArtwork(request: ImportArtworkRequest?, areaId: String?) {
		// Guard before opening the picker so an incompatible document never waits on a file read.
		if (refuseArtworkAdd(puppet.session)) {
			return
		}

		services.scope.launch {
			if (request == null) {
				val picked = pickArtwork() ?: return@launch
				addArtwork(picked, areaId)

				return@launch
			}

			for (path in request.paths) {
				addArtwork(readArtworkForPath(path) ?: continue, areaId)
			}
		}
	}

	/**
	 * Reads the artwork file at [path] and raises an unrecognized-file alert if no art is produced.
	 *
	 * @param String path The file's stored path.
	 * @return PickedArtwork? The read file, or null when no art came out of it.
	 */
	private suspend fun readArtworkForPath(path: String): PickedArtwork? {
		val name = fileDisplayName(path)
		val read =
			services.progress.track(ProgressLabels.ARTWORK_ADDING, listOf(name)) { readArtworkAt(path) } ?: run {
				services.commandRegistry.invoke("document.openFailed", DocumentOpenFailure(DocumentOpenError.Unrecognized, name))

				return null
			}

		return PickedArtwork(read, ArtSourceDescriptor(name, path, read.kind.extension, read.contentHash, read.lastModified))
	}

	/**
	 * Adds one read file's layers to the open document as one undoable edit.
	 *
	 * @param PickedArtwork artwork The read file and how the document records it.
	 * @param String?       areaId  The area the operation strip shows in.
	 */
	private suspend fun addArtwork(artwork: PickedArtwork, areaId: String?) {
		runAddArtwork(
			host,
			AddArtworkRequest(artwork.read.art, artwork.descriptor, services.configuredArtworkImportOptions()),
			areaId,
		)
	}

	/**
	 * Reloads listed artwork files present on disk (filtered by [reloadScope], or all) as one undo step,
	 * and notifies the watcher of the outcome.  Handles real file-system paths only.
	 *
	 * @param String?      areaId      The area the operation strip shows in.
	 * @param ReloadScope? reloadScope The files to re-read, or null for every present file.
	 */
	private fun reloadArtworkFromDisk(areaId: String?, reloadScope: ReloadScope?) {
		services.scope.launch {
			val entries = ArrayList<ReloadEntry>()
			val covered = LinkedHashSet<ArtSourceId>()

			for (source in puppet.session.model.value.sources) {
				if (reloadScope != null && source.id !in reloadScope.sourceIds) {
					continue
				}

				val path = source.path ?: continue

				if (systemSourceFilePresence(path) != true) {
					continue
				}

				covered.add(source.id)
				val read = readListedArtworkAt(source, path)

				if (read == null) {
					UmamoLog.warn("reload artwork: '${source.name}' at $path could not be read; skipped")

					continue
				}

				entries.add(ReloadEntry(source.id, read.art, read.contentHash, read.lastModified))
			}

			if (entries.isEmpty()) {
				puppet.session.emitNotice("notice.reload.noFiles", NoticePlacement.StatusBar)
				watch?.coordinator?.reloadFinished(covered, WatchedReloadResult.Abandoned)

				return@launch
			}

			// Publish under-threshold suggestions on apply; re-score as-is when nothing changed.
			val result = runReloadArtwork(host, ReloadArtworkRequest(entries, services.configuredArtworkImportOptions(), InventoryLayerMatcher.DEFAULT_THRESHOLD), areaId) { scored -> publishSuggestions(covered, scored) }

			if (result == ReloadArtworkResult.NothingChanged) {
				publishSuggestions(covered, scoreSourceSuggestions(host, entries))
			}

			watch?.coordinator?.reloadFinished(
				entries.mapTo(LinkedHashSet()) { entry -> entry.sourceId },
				when (result) {
					ReloadArtworkResult.Applied -> WatchedReloadResult.Applied
					ReloadArtworkResult.NothingChanged -> WatchedReloadResult.NothingChanged
					ReloadArtworkResult.Superseded -> WatchedReloadResult.Superseded
					ReloadArtworkResult.Refused -> WatchedReloadResult.Abandoned
				},
			)
		}
	}

	/**
	 * Rebinds one or more tiles as one step, pulling the layer's art in from wherever [readSourceArt] finds it
	 * and changing the bindings alone when nothing has art for the layer.
	 *
	 * @param RelinkRequest request The tiles and the binding they take.
	 * @param String?       areaId  The area the operation strip shows in.
	 */
	private fun relinkArtwork(request: RelinkRequest, areaId: String?) {
		val ref = request.ref

		if (ref == null) {
			puppet.session.setTileSources(request.tileIds, null)

			return
		}

		services.scope.launch {
			val model = puppet.session.model.value
			val source = model.sources.firstOrNull { candidate -> candidate.id == ref.sourceId }
			val read = source?.let { listed -> readSourceArt(puppet.document, model, listed) }
			runRelinkArtwork(
				host,
				RelinkArtworkRequest(
					request.tileIds,
					ref,
					read?.art,
					services.configuredArtworkImportOptions(),
					request.retire,
					inventoryOverride = read?.inventory,
					fromDocument = read?.origin == SourceReadOrigin.DocumentTiles,
				),
				areaId,
			)
		}
	}

	/**
	 * Rebinds unresolved bindings across readable listed files when the matcher is confident, as one
	 * undo step.  Lower-confidence candidates are published as review suggestions.
	 *
	 * @param String? areaId The area the operation strip shows in.
	 */
	private fun matchArtwork(areaId: String?) {
		services.scope.launch {
			val entries = ArrayList<ReloadEntry>()
			val model = puppet.session.model.value

			for (source in model.sources) {
				val read = readSourceArt(puppet.document, model, source) ?: continue
				entries.add(ReloadEntry(source.id, read.art, read.contentHash, read.lastModified, inventoryOverride = read.inventory))
			}

			if (entries.isEmpty()) {
				puppet.session.emitNotice("notice.match.noFiles", NoticePlacement.StatusBar)

				return@launch
			}

			val covered = entries.mapTo(HashSet()) { entry -> entry.sourceId }
			runMatchArtwork(
				host,
				MatchArtworkRequest(entries, InventoryLayerMatcher.DEFAULT_THRESHOLD, services.configuredArtworkImportOptions(), standing = suggestions.value),
				areaId,
			) { scored -> publishSuggestions(covered, scored) }
		}
	}

	/**
	 * Repoints one listed file at another the rigger picks.  The new file is placed by the offset the record
	 * already carries, since it stands in for the same art.
	 *
	 * @param ReplaceRequest request The record to repoint.
	 * @param String?        areaId  The area the operation strip shows in.
	 */
	private fun replaceArtwork(request: ReplaceRequest, areaId: String?) {
		services.scope.launch {
			val source = puppet.session.model.value.sources.firstOrNull { candidate -> candidate.id == request.sourceId } ?: return@launch
			val picked = pickArtwork() ?: return@launch
			runReplaceArtwork(
				host,
				ReplaceArtworkRequest(request.sourceId, picked.read.art.placedFor(source), picked.descriptor, picked.read.contentHash, services.configuredArtworkImportOptions(), InventoryLayerMatcher.DEFAULT_THRESHOLD),
				areaId,
			) { scored -> publishSuggestions(setOf(request.sourceId), scored) }
		}
	}
}