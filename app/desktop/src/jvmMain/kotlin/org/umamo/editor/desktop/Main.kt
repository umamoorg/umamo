package org.umamo.editor.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.umamo.editor.desktop.midi.JavaSoundMidiAccess
import org.umamo.editor.desktop.viewport.DUMP_PNG_VARIABLE
import org.umamo.editor.desktop.viewport.OffscreenPuppetService
import org.umamo.format.FileRole
import org.umamo.format.FormatRegistry
import org.umamo.runtime.model.ParameterId
import org.umamo.storage.UmamoLog
import org.umamo.storage.desktopAppStorage
import org.umamo.storage.platformFileFromSavedPath
import org.umamo.ui.LocalSettings
import org.umamo.ui.app.EditorApp
import org.umamo.ui.app.HostOpenRequests
import org.umamo.ui.app.rememberDocumentFileFor
import org.umamo.ui.app.rememberEditorSessionFor
import org.umamo.ui.app.rememberExitGuard
import org.umamo.ui.document.Document
import org.umamo.ui.document.DocumentLoad
import org.umamo.ui.document.PuppetDocument
import org.umamo.ui.document.addRecentFile
import org.umamo.ui.document.fileDisplayName
import org.umamo.ui.document.loadDocument
import org.umamo.ui.document.newBlankDocument
import org.umamo.ui.l10n.FALLBACK_LOCALE_TAG
import org.umamo.ui.l10n.LOCALE_SETTINGS_KEY
import org.umamo.ui.l10n.applyAppLocale
import org.umamo.ui.loadAppSettings
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.app_icon
import org.umamo.ui.resources.app_name
import org.umamo.ui.resources.title_read_only
import org.umamo.ui.resources.title_untitled_document
import org.umamo.ui.theme.ProvideAppThemeFromSettings
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.LiveParams
import java.awt.Desktop
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

/** Environment variable setting parameter overrides for first-frame dumps (see [applyDumpParamOverrides]). */
internal const val DUMP_PARAMS_VARIABLE = "UMAMO_DUMP_PARAMS"

/**
 * Applies `UMAMO_DUMP_PARAMS` (e.g., `ParamAngleX=30,ParamAngleY=-10`) to [liveParams] for headless
 * pose dumps.
 *
 * @param LiveParams liveParams The initial document's parameter hand-off to rewrite.
 */
private fun applyDumpParamOverrides(liveParams: LiveParams) {
	val spec = System.getenv(DUMP_PARAMS_VARIABLE) ?: return
	val values = liveParams.values.toMutableMap()
	spec.split(",").forEach { pair ->
		val parts = pair.split("=")
		val value = parts.getOrNull(1)?.trim()?.toFloatOrNull()

		if (parts.size == 2 && value != null) {
			values[ParameterId(parts[0].trim())] = value
		}
	}
	liveParams.values = values.toMap()
}

/**
 * Whether either first-frame dump environment variable is set (loads the document before the window opens).
 *
 * @param Map environment The process environment.
 * @return Boolean True when either dump variable is set.
 */
internal fun isFirstFrameDumpLaunch(environment: Map<String, String>): Boolean = DUMP_PNG_VARIABLE in environment || DUMP_PARAMS_VARIABLE in environment

/**
 * Loads the dump document in a separate call frame so [main] does not retain its CMO3 graph or atlas after another file opens.
 *
 * @param String? initialPath The argv / -Dumamo.testCmo3 path, or null for none.
 * @return Document? The loaded document, or null when there is no path or the load fails.
 */
private fun loadDumpDocument(initialPath: String?): Document? {
	val path = initialPath ?: return null
	// A failed load falls back to the empty document with the failure logged; no alert UI exists during a dump launch.
	val document = (runBlocking { loadDocument(platformFileFromSavedPath(path)) } as? DocumentLoad.Loaded)?.document
	// PuppetDocument covers both CMO3 and MOC3 documents.
	(document as? PuppetDocument)?.let { applyDumpParamOverrides(it.liveParams) }

	return document
}

/**
 * Window title: Application name, document name, dirty marker, and read-only marker.  Uses the localized
 * untitled label when unsaved.
 *
 * @param Document? document  The open document.
 * @param String?   savedPath The `.uma` the document saves to, or null before its first save.
 * @param Boolean   readOnly  Whether the document opened read-only.
 * @param Boolean   dirty     Whether the session has unsaved edits.
 * @return String The title.
 */
@Composable
private fun windowTitleFor(document: Document?, savedPath: String?, readOnly: Boolean, dirty: Boolean): String {
	val untitled = stringResource(Res.string.title_untitled_document)
	val readOnlyMarker = stringResource(Res.string.title_read_only)
	val name = savedPath?.let(::fileDisplayName) ?: document?.let { open -> if (open.path == null) untitled else open.displayName }
	val markers = (if (dirty) " *" else "") + (if (readOnly) " $readOnlyMarker" else "")

	return stringResource(Res.string.app_name) + (name?.let { " - $it$markers" }.orEmpty())
}

/**
 * Whether [path] has a document extension (`.uma`, `.cmo3`, `.moc3`).  Artwork is excluded because it
 * imports into an open document.
 *
 * @param String path A path from the command line or the operating system.
 * @return Boolean True when the path has a document extension.
 */
internal fun isOpenableDocumentPath(path: String): Boolean = FormatRegistry.kindForFileName(path)?.role == FileRole.Document

/**
 * Desktop entrypoint.  Settings load synchronously so the window opens immediately (`application {}`
 * exits if it ever has zero windows).
 *
 * @param Array<String> args Optional: a `.uma`, `.cmo3`, or `.moc3` path; or `--self-check` and an optional report
 *                           file, which runs the headless checks an installer test asks for instead of the editor.
 */
fun main(args: Array<String>) {
	// Run headless self-check (SelfCheck.kt) before initializing AWT, settings, or logs.
	if (args.firstOrNull() == SELF_CHECK_FLAG) {
		prepareSelfCheckProcess()
		exitProcess(runSelfCheck(args.getOrNull(1)))
	}

	// Relaunch low-heap jars before AWT init (one Dock icon on macOS) and before opening a session log.
	val jarLaunch = gatherJarLaunchFacts()
	val relaunchNote = relaunchForHeapIfDue(jarLaunch, args)
	// Attach session logging early so initial loads and startup crashes are recorded.  Building storage does no IO.
	val storage = desktopAppStorage("umamo")
	val sessionLog = attachSessionLog(storage)
	installUncaughtExceptionLogging()
	val hostHeap = detectHostHeap(jarLaunch)
	logLaunchFacts(hostHeap, sessionLog)
	relaunchNote?.let { note -> UmamoLog.warn(note) }

	// Honor OS proxy settings for the update check unless overridden on the command line.
	if (System.getProperty("java.net.useSystemProxies") == null) {
		System.setProperty("java.net.useSystemProxies", "true")
	}

	// FileKit's native dialogs need a one-time init; `appId` names the per-OS data/cache dirs it uses.
	FileKit.init(appId = "umamo")
	// Pick the first document argument; loadDocument detects format by magic bytes (and discovers sidecars for .moc3).
	val initialPath =
		args.firstOrNull(::isOpenableDocumentPath)
			?: System.getProperty("umamo.testCmo3")?.takeIf { previewPath -> File(previewPath).isFile }
	// Register the macOS open-file handler before the window opens so cold-launch events are buffered until the shell collects them.
	val openRequests = HostOpenRequests()

	if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_FILE)) {
		Desktop.getDesktop().setOpenFileHandler { event ->
			event.files.map { file -> file.absolutePath }.firstOrNull(::isOpenableDocumentPath)?.let(openRequests::request)
		}
	}

	val firstFrameDump = isFirstFrameDumpLaunch(System.getenv())

	if (initialPath != null && !firstFrameDump) {
		openRequests.request(initialPath)
	}

	// One-shot holder cleared on first composition so the application closure does not retain the initial document.
	val initialDocumentHolder = AtomicReference((if (firstFrameDump) loadDumpDocument(initialPath) else null) ?: newBlankDocument())
	val initialDocumentPath = initialDocumentHolder.get()?.path
	// First run also seeds the system locale here, before the window and Quick Setup open.
	val settings = runBlocking { loadAppSettings(storage) }
	// Apply the UI language before the window opens so the menu bar resolves it from the start.
	applyAppLocale(settings.getString(LOCALE_SETTINGS_KEY) ?: FALLBACK_LOCALE_TAG)
	UmamoLog.info("config=${storage.configDirectory}")

	application {
		var document by remember { mutableStateOf(initialDocumentHolder.getAndSet(null)) }
		// Mirrored from the session inside the window content.
		var dirty by remember { mutableStateOf(false) }
		// Mirrored from the document's save target inside the window content.
		var savedPath by remember { mutableStateOf<String?>(null) }
		var readOnly by remember { mutableStateOf(false) }
		val windowState = remember { settings.savedWindowState() }
		// Record dump-launch files here since they loaded before the window opened; other CLI files are recorded when opened.
		LaunchedEffect(Unit) { initialDocumentPath?.let { settings.addRecentFile(it) } }

		val quitting = remember { AtomicBoolean(false) }

		/** Saves the window geometry, logs the quit, and exits the application. */
		fun closeApp() {
			if (!quitting.compareAndSet(false, true)) {
				return
			}

			settings.saveWindowState(windowState)
			// A session log ending here indicates a clean quit.
			UmamoLog.info("quit")
			exitApplication()
		}
		// Window close, File > Exit, and macOS Quit all route through exitGuard.
		val exitGuard = rememberExitGuard()
		// macOS routes Cmd+Q and Dock Quit through the application quit handler; cancel it and delegate to exitGuard.
		DisposableEffect(exitGuard) {
			val quitHandlerSupported = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_HANDLER)

			if (quitHandlerSupported) {
				Desktop.getDesktop().setQuitHandler { _, response ->
					UmamoLog.info("quit requested: macOS quit handler")
					response.cancelQuit()
					exitGuard.request { closeApp() }
				}
				UmamoLog.info("macOS quit handler installed")
			}

			onDispose {
				if (quitHandlerSupported) {
					Desktop.getDesktop().setQuitHandler(null)
				}
			}
		}
		Window(
			onCloseRequest = {
				UmamoLog.info("quit requested: window close")
				exitGuard.request { closeApp() }
			},
			state = windowState,
			// Window + taskbar/dock icon; regenerate via docs/design/appicon/generate.sh.
			icon = painterResource(Res.drawable.app_icon),
			// Use the localized untitled label for unsaved documents.
			title = windowTitleFor(document, savedPath, readOnly, dirty),
		) {
			// Derive session and documentFile here so both always match document in the same frame; deriving
			// them outside Window lags by one composition frame on open.
			val session = rememberEditorSessionFor(document)
			val documentFile = rememberDocumentFileFor(document)
			LaunchedEffect(documentFile) {
				readOnly = documentFile?.readOnly == true
				snapshotFlow { documentFile?.umaPath }.collect { path -> savedPath = path }
			}
			LaunchedEffect(session) {
				if (session == null) {
					dirty = false
				} else {
					session.dirty.collect { dirty = it }
				}
			}
			CompositionLocalProvider(LocalSettings provides settings) {
				ProvideAppThemeFromSettings {
					// Wrap here so LocalUmamoColors resolves for both WindowsTitleBarTint and the GL viewport host.
					UmamoTheme {
						WindowsTitleBarTint(window)
						WindowResizeHeal(window)
						EditorApp(
							document = document,
							session = session,
							documentFile = documentFile,
							onOpen = { document = it },
							onExit = { closeApp() },
							exitGuard = exitGuard,
							viewportServiceFactory = { puppet, textures, liveParams ->
								OffscreenPuppetService(puppet, textures, liveParams).also { it.start() }
							},
							openRequests = openRequests,
							hostHeap = hostHeap,
							openLogFolder = { openLogFolder(storage) },
							updateTransport = HttpUpdateTransport(System.getProperty(UPDATE_CHECK_URL_PROPERTY)),
							midiAccess = { JavaSoundMidiAccess() },
							storage = storage,
						)
					}
				}
			}
		}
	}
}