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
import org.umamo.ui.viewport.PuppetViewportServiceFactory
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
 * The one editing session per open puppet document (the undo history + dirty state live here),
 * recreated when the document swaps; null for no document.  Owned at the host level so both the host's
 * own chrome (e.g. the desktop title's unsaved marker) and [EditorApp] share the one session.
 *
 * A `.uma` opens on the session state it was saved with (docs/format/UMA.md § 7.4): the selection, the mode, the
 * cursors, and the tool settings are laid into the session's FIRST snapshot, so none of it is an undo step.  The
 * pose arrives the same way every document's does, through its live parameters.
 *
 * @param Document? document The open document, or null.
 * @return EditorSession? The document's session, or null with no puppet document open.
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
 * Where the open document saves - one [DocumentFile] per document, keyed on the same identity as the session
 * and owned at the host level for the same reason: the desktop title shows the `.uma` name the holder carries.
 *
 * @param Document? document The open document, or null.
 * @return DocumentFile? The document's save target, or null with no document.
 */
@Composable
fun rememberDocumentFileFor(document: Document?): DocumentFile? = remember(document) { document?.let { DocumentFile(it) } }

/**
 * The shared editor shell both apps mount: a custom in-window menu bar over the document viewport.
 * [document] is owned by the caller, so host chrome like the window title tracks it, and [onOpen] swaps it.
 *
 * The menu bar is drawn in-window (not a host-OS menu strip) so it looks and behaves identically on
 * every platform and can sit on the workspace tab row to save vertical space - the Blender-style
 * choice.  The trade-off is deliberate: there is no macOS system menu strip.
 *
 * @param Document?                     document               The open document, or null.
 * @param EditorSession?                session                The open document's editing session (non-null for a puppet document); drives
 *   undo/redo, the Edit-menu enabled state, and the saved marker.
 * @param DocumentFile?                 documentFile           Where the document saves (the `.uma` path and the model the next save lays
 *   over), remembered by the host beside the session; null with no document.
 * @param Function                      onOpen                 Called with a newly-opened document.
 * @param Function                      onExit                 Closes the application; File > Exit runs it through the unsaved-changes guard.
 * @param ExitGuard                     exitGuard              The host's route into the same guard, for the exits the host owns (the window's
 *   close button, the OS's quit, Android's back gesture); the shell installs its guard here while composed.
 * @param PuppetViewportServiceFactory? viewportServiceFactory Creates the platform render service, or
 *   null on a platform without a puppet renderer yet (viewport areas render placeholders).
 * @param HostOpenRequests?             openRequests           Files the operating system asks the running editor to open, or null for
 *   a host that receives none.
 * @param HostHeap?                     hostHeap               The memory limit the host started the editor with, or null for a host that has no
 *   say in it; a jar launch with a small one is warned at launch and told how to raise it when an export runs out.
 * @param Function?                     openLogFolder          Hands the session-log folder to the platform's file manager, returning null once it
 *   did or the folder's path when it could not; null for a host with no file manager to hand it to, which leaves
 *   Help > Open Log Folder out.
 * @param UpdateTransport?              updateTransport        The host's HTTP GET for the update check;
 *   null for a host that makes no network request, which leaves Help > Check for Updates, the check at launch, and
 *   the setting's row out.
 * @param Function?                     midiAccess             Makes the platform's MIDI access the editor listens to
 *   controllers through, or null for a host with no MIDI, whose MIDI preferences then say so.
 * @param AppStorage?                   storage                Where the editor shares its clipboard with the others that
 *   run and with the next one started, or null for a host whose clipboard is its own and ends with it.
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
	// The sidebar's tabs and panels, held per window like the commands so a document swap keeps every
	// registration (and a contributor's) in place.
	val sidebarRegistry = rememberSidebarRegistry()
	// Held per window like the registries: the ports stay open across a document swap.
	val midiInput = rememberMidiInput(midiAccess)
	// The MOC3 export dialog's session memory: sticky for the application's life, never persisted.
	// Held here rather than in the shell because it must survive document swaps (nothing in this
	// remember block is keyed on the document), which is also why it outlives the export controller.
	val moc3ExportOptions = remember { Moc3ExportSessionOptions() }
	// Export Image's session memory, held here for the same reason.
	val imageExportOptions = remember { ImageExportSessionOptions() }
	// The clipboard, held here for the same reason: what was copied stays through a File > Open.
	val clipboard = remember { EditorClipboard(storage?.let { ClipboardSharing(ClipboardFiles(it), scope) }) }
	// Quick Setup opens on a first run - no user settings file when the app loaded - and is held here for the
	// same reason: a file opened while it is up swaps the document and rebuilds the shell, which must not close it.
	val quickSetup = remember { QuickSetupState(visible = !settings.foundUserFile) }
	// The alerts the app raises about work that can finish across a document swap, held here for the same reason.
	val appAlerts = remember { AppAlertQueues() }
	// The long operations running now, for the status bar: held here for the same reason, since an open runs
	// before the document it opens has a session and its progress must outlast the swap.
	val progress = remember { ProgressTracker() }
	// The session's effective atlas pages: a repack swaps them and undo swaps them back, driven by the
	// model through the resolver's collector.  Created up here rather than in the viewport wiring so
	// a save and an export read the same page set the viewport shows.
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
	// An artwork import that could not carry everything as drawn says so once, on the status bar; the
	// detail is already in the log.  Keyed on the session as well, so the notice lands on the session
	// that owns the new document rather than the one being torn down.
	LaunchedEffect(document, session) {
		if (document is ArtDocument && session != null && document.importNotices.isNotEmpty()) {
			session.emitNotice("notice.import.artworkNotes")
		}

		// The same for an import that left some skinning chains as the glued meshes the file holds.
		if (document is PuppetDocument && session != null && document.refusedChains.isNotEmpty()) {
			session.emitNotice("notice.import.skinningKept", arguments = listOf(document.refusedChains.size.toString()))
		}
	}
	// Every area's view state for this document, seeded from the editor state the file was saved with (UMA §7.3).
	// Remembered here, beside the document read, so it is never paired with another document's areas.
	val areaViewStates = remember(document) { AreaViewStates((document as? UmaDocument)?.uma?.editorState?.get(EDITOR_STATE_AREAS) as? JsonObject) }
	// Where this document's render service is handed to a save's cameras and thumbnail and Export Image, filled
	// by the viewport wiring while the service lives.
	val viewportSlot = remember(document) { DocumentViewportSlot() }

	// Everything derived from the open document, as one value built beside the document read.  The
	// controllers made per document hold it; the ones that outlive documents read it through the holder
	// below.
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

	// A file the operating system hands the editor.
	LaunchedEffect(openRequests) {
		openRequests?.requests?.collect { requestedPath -> open.openStoredPath(requestedPath) }
	}

	// A JAR launch with a small memory limit is told how to raise it, once per launch.
	LaunchedEffect(Unit) {
		val notice = lowMemoryNoticeRequest(hostHeap, settings) ?: return@LaunchedEffect
		snapshotFlow { quickSetup.visible }.first { visible -> !visible }
		snapshotFlow { commandRegistry.revision }.first { commandRegistry.invoke("document.alert", notice) }
	}

	// The update notice: Umamo says a newer release is published and never installs it.
	// The release page opens in the platform's browser, through the handler the Help links use.
	val currentUriHandler by rememberUpdatedState(LocalUriHandler.current)
	val openPage = remember { { url: String -> currentUriHandler.openLinkQuietly(url) } }
	// The check at launch, once per launch and at most once a day.  It waits for Quick Setup on a first run, where the
	// rigger may turn the check off, and then for the shell's confirm command, which registers from the shell's effect.
	LaunchedEffect(Unit) {
		val transport = updateTransport ?: return@LaunchedEffect
		snapshotFlow { quickSetup.visible }.first { visible -> !visible }
		val notice = updateNoticeAtLaunch(transport, settings, openPage, System::currentTimeMillis) ?: return@LaunchedEffect
		snapshotFlow { commandRegistry.revision }.first { commandRegistry.invoke("document.confirm", notice) }
	}

	// The document's artwork watcher with its whole life (see rememberDocumentWatch): it follows the
	// model's source list and the watch-mode setting, and lands its events on the session.
	val documentWatch = rememberDocumentWatch(document, session, scope, settings, commandRegistry)
	// The per-document controllers, remade with the context so each works from one consistent document,
	// session, and page set.  Artwork exists only for a puppet document; without one the shell hides its commands.
	val artwork = remember(context, documentWatch) { context.puppet?.let { puppet -> ArtworkController(services, puppet, documentWatch) } }
	val export = remember(context) { DocumentExportController(services, context.puppet, context.file, moc3ExportOptions) }
	// Export Image draws through the puppet renderer, so it exists only for a puppet document on a platform
	// that has one; without it the shell hides the command and the menu disables its row.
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
	// Keyed on the export controller, which is remade with the document and the session: the handlers
	// always reach the pair the export reconciles from, consistent by construction.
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

	// A file dropped on the window takes the same way in as one chosen from a dialog: a document replaces
	// what is open (through the unsaved-changes gate file.openPath carries), artwork is added to it.  Both
	// go through the registry rather than straight to a controller - that is what gives the add the hovered
	// area its operation strip shows in, and what keeps a drop under the same availability gate as the menu.
	// Where that gate turns artwork away because the open puppet cannot take it, the drop says so: the menu
	// row is grayed, and a drop has no row to read.
	FileDropTarget(onDrop = { paths -> openDroppedFiles(paths, commandRegistry) { session?.let { open -> refuseArtworkAdd(open) } } }) {
		CompositionLocalProvider(
			LocalAreaViewStates provides areaViewStates,
			LocalQuickSetup provides quickSetup,
			LocalAppAlerts provides appAlerts,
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