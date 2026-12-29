package org.umamo.ui.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.seed.ParameterTemplate
import org.umamo.interop.art.ArtworkAnchor
import org.umamo.interop.art.BirthMeshMode
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.art.mesh.ArtMeshPreset
import org.umamo.settings.Settings
import org.umamo.storage.FilePicker
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.document.Document
import org.umamo.ui.document.DocumentFile
import org.umamo.ui.document.PuppetDocument
import org.umamo.ui.document.artworkImportOptions
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.progress.ProgressTracker
import org.umamo.ui.settings.BirthMeshSetting
import org.umamo.ui.settings.IMPORT_ALIGNMENT_KEY
import org.umamo.ui.settings.IMPORT_BIRTH_MESH_KEY
import org.umamo.ui.settings.IMPORT_PARAMETER_TEMPLATE_KEY
import org.umamo.ui.settings.MESH_GENERATION_PRESET_KEY
import org.umamo.ui.viewport.AtlasPageBinding
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.workspace.editorstate.AreaViewStates

/**
 * Bundles an open puppet document with its editing session and resolved atlas pages so operations read them together.
 *
 * @property PuppetDocument     document   Open puppet document.
 * @property EditorSession      session    Editing session for [document].
 * @property SessionAtlasPages? atlasPages Resolved atlas pages for [session], or null.
 */
internal class OpenPuppet(
	val document: PuppetDocument,
	val session: EditorSession,
	val atlasPages: SessionAtlasPages?,
) {
	/**
	 * Returns the atlas page binding currently resolved by the session, falling back to the document's pages.
	 *
	 * @return AtlasPageBinding Atlas metadata and corresponding page pixels.
	 */
	fun pageBinding(): AtlasPageBinding = atlasPages?.binding?.value ?: AtlasPageBinding(document.puppet.atlas, document.textures)
}

/**
 * Snapshot of all app state derived from the open document.
 *
 * @property Document?            document       Open document, or null.
 * @property EditorSession?       session        Editing session for the open puppet document, or null.
 * @property DocumentFile?        file           Save target for the open document, or null.
 * @property SessionAtlasPages?   atlasPages     Resolved atlas pages for the open puppet document, or null.
 * @property AreaViewStates       areaViewStates Per-area view states for this document.
 * @property DocumentViewportSlot viewport       Slot holding the live render service.
 */
internal class OpenDocumentContext(
	val document: Document?,
	val session: EditorSession?,
	val file: DocumentFile?,
	val atlasPages: SessionAtlasPages?,
	val areaViewStates: AreaViewStates,
	val viewport: DocumentViewportSlot = DocumentViewportSlot(),
) {
	/** Open puppet bundle when both a [PuppetDocument] and its session are present. */
	val puppet: OpenPuppet? =
		if (document is PuppetDocument && session != null) {
			OpenPuppet(document, session, atlasPages)
		} else {
			null
		}
}

/**
 * Indirection holding the active document's render service for non-viewport operations such as thumbnails and image export.
 *
 * Populated by viewport wiring for the lifetime of the service and cleared on disposal.
 */
internal class DocumentViewportSlot {
	/** Live render service, or null when inactive. */
	var service: PuppetViewportService? = null
}

/**
 * Collaborators shared across app controllers for the lifetime of the application.
 *
 * @property Settings        settings        Settings store.
 * @property CoroutineScope  scope           Coroutine scope for controller work.
 * @property FilePicker      filePicker      Native open and save dialogs.
 * @property CommandRegistry commandRegistry Command registry used for shell dialogs and alerts.
 * @property Function        current         Returns the currently open [OpenDocumentContext].
 * @property Function        onOpen          Swaps in a newly opened document.
 * @property Function        untitledName    Localized default name for saving an untitled document.
 * @property HostHeap?       hostHeap        Host memory limit reported in OOM notices, or null.
 * @property ProgressTracker progress        Tracker for active background operations.
 * @property EditorClipboard clipboard       Application clipboard whose pending writes delay exit.
 */
internal class EditorAppServices(
	val settings: Settings,
	val scope: CoroutineScope,
	val filePicker: FilePicker,
	val commandRegistry: CommandRegistry,
	val current: () -> OpenDocumentContext,
	val onOpen: (Document) -> Unit,
	val untitledName: () -> String,
	val hostHeap: HostHeap? = null,
	val progress: ProgressTracker = ProgressTracker(),
	val clipboard: EditorClipboard = EditorClipboard(),
) {
	/** Gate serializing model exports and delaying quit or document replacement. */
	val modelExports: ModelExportGate = ModelExportGate()

	/**
	 * Runs [action] once no model export is in flight, emitting a status notice while waiting.
	 *
	 * @param Function action Callback invoked when exports are idle.
	 */
	fun afterRunningExport(action: () -> Unit) {
		modelExports.afterPendingExport(
			scope,
			onWaiting = { current().session?.emitNotice("notice.document.waitingForExport", NoticePlacement.StatusBar) },
			action = action,
		)
	}

	/** Whether a model export or shared-clipboard write is currently in progress. */
	val writesForExit: Boolean
		get() = modelExports.isBusy || clipboard.sharing?.writing != null

	/**
	 * Runs [exit] after all active model exports and shared-clipboard writes complete.
	 *
	 * @param Function exit Closes the application.
	 */
	fun exitAfterWrites(exit: () -> Unit) {
		afterRunningExport {
			val writing = clipboard.sharing?.writing

			if (writing == null) {
				exit()
			} else {
				current().session?.emitNotice("notice.document.waitingForCopy", NoticePlacement.StatusBar)
				scope.launch {
					writing.join()
					// Re-check in case another export or clipboard write started while waiting.
					exitAfterWrites(exit)
				}
			}
		}
	}

	/**
	 * Reads current artwork import options from [settings].
	 *
	 * @return SourceArtImportOptions Import options for template, anchor, and initial mesh.
	 */
	fun configuredArtworkImportOptions(): SourceArtImportOptions =
		artworkImportOptions(
			ParameterTemplate.fromKey(settings.getString(IMPORT_PARAMETER_TEMPLATE_KEY)),
			ArtworkAnchor.fromKey(settings.getString(IMPORT_ALIGNMENT_KEY)),
			configuredBirthMesh(settings),
		)
}

/**
 * Resolves the birth mesh mode configured in [settings].
 *
 * @param Settings settings Settings store.
 * @return BirthMeshMode Configured birth mesh mode.
 */
internal fun configuredBirthMesh(settings: Settings): BirthMeshMode =
	when (BirthMeshSetting.fromKey(settings.getString(IMPORT_BIRTH_MESH_KEY))) {
		BirthMeshSetting.Quad -> BirthMeshMode.Quad
		BirthMeshSetting.Automatic -> BirthMeshMode.Automatic(ArtMeshPreset.fromKey(settings.getString(MESH_GENERATION_PRESET_KEY)).settings)
	}