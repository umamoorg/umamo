package org.umamo.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalUriHandler
import dev.atsushieno.ktmidi.MidiAccess
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.stringResource
import org.umamo.edit.EditorSession
import org.umamo.storage.AppStorage
import org.umamo.storage.FileKitFilePicker
import org.umamo.storage.UmamoLog
import org.umamo.ui.LocalSettings
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.document.ArtDocument
import org.umamo.ui.document.Document
import org.umamo.ui.document.DocumentFile
import org.umamo.ui.document.ImageExportSessionOptions
import org.umamo.ui.document.Moc3ExportSessionOptions
import org.umamo.ui.document.PuppetDocument
import org.umamo.ui.document.UmaDocument
import org.umamo.ui.document.openDroppedFiles
import org.umamo.ui.document.recentFiles
import org.umamo.ui.help.openLinkQuietly
import org.umamo.ui.input.midi.LocalMidiInput
import org.umamo.ui.input.midi.rememberMidiInput
import org.umamo.ui.kit.FileDropTarget
import org.umamo.ui.menu.APP_MENU_BAR
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.artwork.refuseArtworkAdd
import org.umamo.ui.model.clipboard.ClipboardFiles
import org.umamo.ui.model.clipboard.ClipboardSharing
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.model.clipboard.FollowSharedClipboard
import org.umamo.ui.model.clipboard.LocalEditorClipboard
import org.umamo.ui.model.clipboard.ReleaseClosedDocuments
import org.umamo.ui.progress.LocalProgressTracker
import org.umamo.ui.progress.ProgressTracker
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.title_untitled_document
import org.umamo.ui.settings.LocalQuickSetup
import org.umamo.ui.settings.LocalUpdateChecks
import org.umamo.ui.settings.QuickSetupState
import org.umamo.ui.sidebar.rememberSidebarRegistry
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.PuppetViewportServiceFactory
import org.umamo.ui.viewport.rememberBrushSettingsStore
import org.umamo.ui.workspace.AppAlertQueues
import org.umamo.ui.workspace.LocalAppAlerts
import org.umamo.ui.workspace.commands.fileCommands
import org.umamo.ui.workspace.commands.fileExportCommands
import org.umamo.ui.workspace.commands.logFolderCommands
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.updateCommands
import org.umamo.ui.workspace.editorstate.AreaViewStates
import org.umamo.ui.workspace.editorstate.EDITOR_STATE_AREAS
import org.umamo.ui.workspace.editorstate.EDITOR_STATE_SESSION
import org.umamo.ui.workspace.editorstate.LocalAreaViewStates
import org.umamo.ui.workspace.editorstate.sessionViewStateOf

/**
 * Remembers the editing session for [document], owned at host level so host chrome shares it.
 *
 * For a `.uma` document, restores saved view state into the initial snapshot so it does not create an undo step (UMA §7.4).
 *
 * @param Document? document Open document, or null.
 * @return EditorSession? Editing session for a puppet document, or null.
 */
@Composable
fun rememberEditorSessionFor(document: Document?): EditorSession? =
	remember(document) {
		(document as? PuppetDocument)?.let { puppetDocument ->
			val savedState = (puppetDocument as? UmaDocument)?.uma?.editorState?.get(EDITOR_STATE_SESSION) as? JsonObject
			EditorSession(puppetDocument.puppet, puppetDocument.liveParams.values, initialViewState = sessionViewStateOf(savedState))
		}
	}

/**
 * Remembers the [DocumentFile] save target for [document], owned at host level alongside the session.
 *
 * @param Document? document Open document, or null.
 * @return DocumentFile? Save target, or null when no document is open.
 */
@Composable
fun rememberDocumentFileFor(document: Document?): DocumentFile? = remember(document) { document?.let { DocumentFile(it) } }

/**
 * Shared editor shell mounted by desktop and Android hosts, with an in-window menu bar over the document viewport.
 *
 * @param Document?                     document               Open document, or null.
 * @param EditorSession?                session                Editing session for the open puppet document, or null.
 * @param DocumentFile?                 documentFile           Save target for the open document, or null.
 * @param Function                      onOpen                 Invoked with a newly opened document.
 * @param Function                      onExit                 Closes the application after the unsaved-changes guard approves.
 * @param ExitGuard                     exitGuard              Host exit hook routed through the same unsaved-changes guard.
 * @param PuppetViewportServiceFactory? viewportServiceFactory Platform render service factory, or null without GPU rendering.
 * @param HostOpenRequests?             openRequests           Stream of OS file-open requests, or null if unsupported.
 * @param HostHeap?                     hostHeap               Host memory limit used for low-memory and OOM notices, or null.
 * @param Function?                     openLogFolder          Opens the log folder in the file manager, returning an error path on failure, or null if unsupported.
 * @param UpdateTransport?              updateTransport        HTTP GET transport for update checks, or null to disable update UI.
 * @param Function?                     midiAccess             Factory for platform MIDI access, or null if unsupported.
 * @param AppStorage?                   storage                App storage used for cross-instance clipboard sharing, or null for process-local clipboard.
 */
@Composable
fun EditorApp(
	document: Document?,
	session: EditorSession?,
	documentFile: DocumentFile?,
	onOpen: (Document) -> Unit,
	onExit: () -> Unit,
	exitGuard: ExitGuard,
	viewportServiceFactory: PuppetViewportServiceFactory?,
	openRequests: HostOpenRequests? = null,
	hostHeap: HostHeap? = null,
	openLogFolder: (() -> String?)? = null,
	updateTransport: UpdateTransport? = null,
	midiAccess: (() -> MidiAccess)? = null,
	storage: AppStorage? = null,
) {
	val settings = LocalSettings.current
	val scope = rememberCoroutineScope()
	val filePicker = remember { FileKitFilePicker() }
	val commandRegistry = remember { CommandRegistry() }
	// Held per window so registrations survive document swaps.
	val sidebarRegistry = rememberSidebarRegistry()
	// Held per window so MIDI ports stay open across document swaps.
	val midiInput = rememberMidiInput(midiAccess)
	// Sticky session-scoped state kept outside document-keyed remember blocks.
	val moc3ExportOptions = remember { Moc3ExportSessionOptions() }
	val imageExportOptions = remember { ImageExportSessionOptions() }
	val clipboard = remember { EditorClipboard(storage?.let { ClipboardSharing(ClipboardFiles(it), scope) }) }
	// Visible on first launch when no user settings file exists; survives document swaps.
	val quickSetup = remember { QuickSetupState(visible = !settings.foundUserFile) }
	val appAlerts = remember { AppAlertQueues() }
	val brushSettings = rememberBrushSettingsStore(session)
	val progress = remember { ProgressTracker() }
	// Effective atlas pages shared by viewport, save, and export across repacks and undo.
	val sessionAtlasPages =
		remember(document, session) {
			if (document is PuppetDocument && session != null) {
				SessionAtlasPages(session, document.puppet.atlas, document.textures, document.artRasters)
			} else {
				null
			}
		}
	LaunchedEffect(sessionAtlasPages) {
		sessionAtlasPages?.follow()
	}
	ReleaseClosedDocuments(session?.documentKey, clipboard, scope)
	FollowSharedClipboard(clipboard)
	// Keyed on session so notices target the newly opened session.
	LaunchedEffect(document, session) {
		if (document is ArtDocument && session != null && document.importNotices.isNotEmpty()) {
			session.emitNotice("notice.import.artworkNotes")
		}

		if (document is PuppetDocument && session != null && document.refusedChains.isNotEmpty()) {
			session.emitNotice("notice.import.skinningKept", arguments = listOf(document.refusedChains.size.toString()))
		}
	}
	// Seed area view states from the saved .uma editor state (UMA §7.3).
	val areaViewStates = remember(document) { AreaViewStates((document as? UmaDocument)?.uma?.editorState?.get(EDITOR_STATE_AREAS) as? JsonObject) }
	// Holds the live render service for save cameras, thumbnails, and image export.
	val viewportSlot = remember(document) { DocumentViewportSlot() }

	// Bundle per-document state into one value so controllers stay internally consistent.
	val context =
		remember(document, session, documentFile, sessionAtlasPages, areaViewStates, viewportSlot) {
			OpenDocumentContext(document, session, documentFile, sessionAtlasPages, areaViewStates, viewportSlot)
		}
	val currentContext by rememberUpdatedState(context)
	val currentOnOpen by rememberUpdatedState(onOpen)
	val currentOnExit by rememberUpdatedState(onExit)
	val currentUntitledName by rememberUpdatedState(stringResource(Res.string.title_untitled_document))
	val services =
		remember {
			EditorAppServices(
				settings = settings,
				scope = scope,
				filePicker = filePicker,
				commandRegistry = commandRegistry,
				current = { currentContext },
				onOpen = { opened -> currentOnOpen(opened) },
				untitledName = { currentUntitledName },
				hostHeap = hostHeap,
				progress = progress,
				clipboard = clipboard,
			)
		}
	val save = remember { DocumentSaveController(services) }
	val open = remember { DocumentOpenController(services, save) }

	// Handle files opened via the OS.
	LaunchedEffect(openRequests) {
		openRequests?.requests?.collect { requestedPath -> open.openStoredPath(requestedPath) }
	}

	// Warn once per launch when a JAR starts with a small heap limit.
	LaunchedEffect(Unit) {
		val notice = lowMemoryNoticeRequest(hostHeap, settings) ?: return@LaunchedEffect
		snapshotFlow { quickSetup.visible }.first { visible -> !visible }
		snapshotFlow { commandRegistry.revision }.first { commandRegistry.invoke("document.alert", notice) }
	}

	// Open release pages in the platform browser via the same URI handler as Help links.
	val currentUriHandler by rememberUpdatedState(LocalUriHandler.current)
	val openPage = remember { { url: String -> currentUriHandler.openLinkQuietly(url) } }
	// Wait for Quick Setup and shell command registration before showing a launch update prompt.
	LaunchedEffect(Unit) {
		val transport = updateTransport ?: return@LaunchedEffect
		snapshotFlow { quickSetup.visible }.first { visible -> !visible }
		val notice = updateNoticeAtLaunch(transport, settings, openPage, System::currentTimeMillis) ?: return@LaunchedEffect
		snapshotFlow { commandRegistry.revision }.first { commandRegistry.invoke("document.confirm", notice) }
	}

	val documentWatch = rememberDocumentWatch(document, session, scope, settings, commandRegistry)
	// Recreate per-document controllers with the context so each uses a consistent document, session, and page set.
	val artwork = remember(context, documentWatch) { context.puppet?.let { puppet -> ArtworkController(services, puppet, documentWatch) } }
	val export = remember(context) { DocumentExportController(services, context.puppet, context.file, moc3ExportOptions) }
	// Image export requires a puppet document and a platform render service.
	val imageExport =
		remember(context) {
			context.puppet?.takeIf { viewportServiceFactory != null }?.let { puppet ->
				ImageExportController(services, puppet, context.file, context.viewport, imageExportOptions)
			}
		}
	val exportImage = remember(imageExport) { imageExport?.let { controller -> { viewportAreaId: String? -> controller.exportImage(viewportAreaId) } } }

	// The host's exits pass through the same guard as File > Exit.
	DisposableEffect(exitGuard) {
		val cleanup = exitGuard.install(workRunning = { services.writesForExit }) { exit -> save.confirmExit(exit) }
		onDispose { cleanup() }
	}

	// Register the document operations as real commands so the keymap and the palette drive them.
	DisposableEffect(commandRegistry) {
		val cleanup =
			commandRegistry.registerAll(
				fileCommands(
					onNew = { open.newDocument() },
					onOpen = { open.openViaPicker() },
					onSave = { save.save(saveAs = false) },
					onSaveAs = { save.save(saveAs = true) },
					canSave = { save.canSaveNow() },
					onImportCmo3 = { open.importCmo3ViaPicker() },
					onImportMoc3 = { open.importMoc3ViaPicker() },
					onOpenPath = { path -> open.openStoredPath(path) },
					recentFiles = { settings.recentFiles() },
					onExit = {
						UmamoLog.info("quit requested: file.exit")
						save.confirmExit { currentOnExit() }
					},
				),
			)
		onDispose { cleanup() }
	}
	// Help > Open Log Folder, registered only where the host can show a folder.
	DisposableEffect(commandRegistry, openLogFolder) {
		val cleanup =
			if (openLogFolder == null) {
				{}
			} else {
				commandRegistry.registerAll(logFolderCommands { openLogFolderOrAlert(services, openLogFolder) })
			}
		onDispose { cleanup() }
	}
	// Help > Check for Updates, registered only where the host can make the request.
	DisposableEffect(commandRegistry, updateTransport) {
		val cleanup =
			if (updateTransport == null) {
				{}
			} else {
				commandRegistry.registerAll(
					updateCommands {
						checkForUpdatesOnRequest(
							services,
							updateTransport,
							openPage,
							System::currentTimeMillis,
						)
					},
				)
			}
		onDispose { cleanup() }
	}
	// Keyed on export so handlers always reference the current document/session pair.
	DisposableEffect(commandRegistry, export) {
		val cleanup =
			commandRegistry.registerAll(
				fileExportCommands(
					canExport = { export.canExport },
					onExportCmo3 = { export.exportCmo3() },
					onExportMoc3 = { export.exportMoc3() },
				),
			)
		onDispose { cleanup() }
	}

	// Dispatch dropped files through the command registry to reuse availability gates and target-area routing.
	FileDropTarget(onDrop = { paths -> openDroppedFiles(paths, commandRegistry) { session?.let { open -> refuseArtworkAdd(open) } } }) {
		CompositionLocalProvider(
			LocalAreaViewStates provides areaViewStates,
			LocalQuickSetup provides quickSetup,
			LocalAppAlerts provides appAlerts,
			LocalBrushSettings provides brushSettings,
			LocalUpdateChecks provides (updateTransport != null),
			LocalProgressTracker provides progress,
			LocalMidiInput provides midiInput,
			LocalEditorClipboard provides clipboard,
		) {
			DocumentViewport(
				document = document,
				session = session,
				sessionAtlasPages = sessionAtlasPages,
				commandRegistry = commandRegistry,
				sidebarRegistry = sidebarRegistry,
				appMenu = APP_MENU_BAR,
				viewportServiceFactory = viewportServiceFactory,
				filePicker = filePicker,
				artwork = artwork?.operations,
				sourceWatch = documentWatch?.state,
				sourceSuggestions = artwork?.suggestionState,
				viewportSlot = viewportSlot,
				exportImage = exportImage,
			)
		}
	}
}