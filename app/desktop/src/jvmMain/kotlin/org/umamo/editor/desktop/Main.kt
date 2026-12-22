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

/** The environment variable that poses the developer dump's first frame (see [applyDumpParamOverrides]). */
internal const val DUMP_PARAMS_VARIABLE = "UMAMO_DUMP_PARAMS"

/**
 * Applies the `UMAMO_DUMP_PARAMS` environment override (e.g. `ParamAngleX=30,ParamAngleY=-10`) to the
 * given live params, so a deformed pose can be dumped headless.  A desktop dev affordance - the shared
 * initialLiveParams stays environment-free.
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
 * Whether this launch is a developer's first-frame dump: the PNG dump or its pose override is asked for.
 * A dump launch loads its document before the window opens, so the first frame it writes is the model and
 * not the empty document every other launch starts in.
 *
 * @param Map environment The process environment.
 * @return Boolean True when either dump variable is set.
 */
internal fun isFirstFrameDumpLaunch(environment: Map<String, String>): Boolean = DUMP_PNG_VARIABLE in environment || DUMP_PARAMS_VARIABLE in environment

/**
 * Loads a first-frame dump launch's document and applies the dump-param overrides.
 *
 * A function rather than inline code in [main] on purpose: main's frame lives for the whole run
 * (application {} blocks), and an interpreted frame keeps every local reachable - a document held
 * in one would stay pinned, retained CMO3 graph and decoded atlas included, long after another
 * file replaces it.  Loading in a popped frame leaves the holder in [main] as the only reference.
 *
 * @param String? initialPath The argv / -Dumamo.testCmo3 path, or null for none.
 * @return Document? The loaded document, or null when there is no path or the load fails.
 */
private fun loadDumpDocument(initialPath: String?): Document? {
	val path = initialPath ?: return null
	// A failed load falls back to the empty document with the failure in the log.  The shell is not up yet to
	// show an alert, and a dump launch has nobody to read one.
	val document = (runBlocking { loadDocument(platformFileFromSavedPath(path)) } as? DocumentLoad.Loaded)?.document
	// PuppetDocument covers both CMO3 and MOC3 documents, so a .moc3 dump poses correctly too.
	(document as? PuppetDocument)?.let { applyDumpParamOverrides(it.liveParams) }

	return document
}

/**
 * The window title: the app name, the open document's name, the unsaved marker, and the read-only marker.
 *
 * The name follows the `.uma` the document saves to once it has one.  A document with no file is named
 * here rather than by [Document.displayName], the plain-text name the log and an export's suggested file
 * name need, because the title is chrome and localizes.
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
 * Whether [path] names a document the editor opens by itself - its own `.uma`, or a `.cmo3` / `.moc3` it imports.
 * One test for the command line and the macOS open-file event, so a file the OS hands over is accepted the same
 * way however it arrives.  The extension only says the path is worth reading; the loader identifies the content.
 *
 * Artwork is deliberately not a document path: it is ADDED to whatever document is open, so a `.psd` argument
 * would have nothing to be added to at this point in the launch.
 *
 * @param String path A path from the command line or the operating system.
 * @return Boolean True when the path has a document extension.
 */
internal fun isOpenableDocumentPath(path: String): Boolean = FormatRegistry.kindForFileName(path)?.role == FileRole.Document

/**
 * Desktop entrypoint: opens a single editor window over the storage/settings foundation, on a new, empty
 * document.  The document a `.uma`, `.cmo3`, or `.moc3` argument or `-Dumamo.testCmo3` names then opens into it
 * the way a recent file does, alerts included.
 *
 * Settings load synchronously here so the window state is ready before the window opens and the window is
 * unconditional - `application {}` exits if it ever has zero windows, which an async settings gate would
 * briefly cause.
 *
 * @param Array<String> args Optional: a `.uma`, `.cmo3`, or `.moc3` path; or `--self-check` and an optional report
 *   file, which runs the headless checks an installer test asks for instead of the editor.
 */
fun main(args: Array<String>) {
	// The headless self-check an installer test runs (SelfCheck.kt), ahead of everything else: it opens no window,
	// reads and writes no setting, writes no session log, and never needs the jar's relaunch.
	if (args.firstOrNull() == SELF_CHECK_FLAG) {
		prepareSelfCheckProcess()
		exitProcess(runSelfCheck(args.getOrNull(1)))
	}

	// Before anything else the editor does, a jar started with too little memory starts itself again with enough
	// and does not return (JarRelaunch.kt): ahead of AWT, so macOS shows one Dock icon, and ahead of the session
	// log, so the short-lived first launch does not spend one of the ten kept.  The launch's facts are gathered
	// once, here, and the heap detection below reads the same ones.
	val jarLaunch = gatherJarLaunchFacts()
	val relaunchNote = relaunchForHeapIfDue(jarLaunch, args)
	// Then, so the initial document load and everything after it - and the reason for a crash - reach the
	// log file a bug report attaches.  Building the storage does no IO; the log opens its own file under the
	// data directory.
	val storage = desktopAppStorage("umamo")
	val sessionLog = attachSessionLog(storage)
	installUncaughtExceptionLogging()
	val hostHeap = detectHostHeap(jarLaunch)
	logLaunchFacts(hostHeap, sessionLog)
	relaunchNote?.let { note -> UmamoLog.warn(note) }

	// The update check's one request goes through the operating system's proxy settings, as a browser's would, so a
	// studio behind a proxy is not left without it.  Read once, when the first connection is made; a value given on
	// the command line stands.
	if (System.getProperty("java.net.useSystemProxies") == null) {
		System.setProperty("java.net.useSystemProxies", "true")
	}

	// FileKit's native dialogs need a one-time init; `appId` names the per-OS data/cache dirs it uses.
	FileKit.init(appId = "umamo")
	// Pick the first document argument; loadDocument then does the real magic-byte detection once the file
	// is actually read (a .moc3 routes to the sidecar-discovering loader).  This is how Windows and Linux hand
	// over a double-clicked file.
	val initialPath =
		args.firstOrNull(::isOpenableDocumentPath)
			?: System.getProperty("umamo.testCmo3")?.takeIf { previewPath -> File(previewPath).isFile }
	// macOS hands a double-clicked file over as an open-file event instead, at launch and for as long as the
	// app runs.  Installed before the window exists: a cold launch's event can arrive before the first
	// composition, and the requests wait in their buffer until the shell collects them.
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

	// The document reaches the first composition through a one-shot holder rather than a plain local:
	// the application closure lives for the whole run, so a direct capture would keep the first
	// document reachable after the user opens something else.  remember empties the holder on first
	// composition; only the path string stays behind for the recent-files record.
	val initialDocumentHolder = AtomicReference((if (firstFrameDump) loadDumpDocument(initialPath) else null) ?: newBlankDocument())
	val initialDocumentPath = initialDocumentHolder.get()?.path
	// A first run also seeds the system's language here, so the window - and the Quick Setup modal it opens
	// with - is already in that language.
	val settings = runBlocking { loadAppSettings(storage) }
	// Apply the UI language before the window opens so the menu bar (which lives outside the shell's
	// own locale scope) and every other stringResource resolve to the configured locale from the start.
	applyAppLocale(settings.getString(LOCALE_SETTINGS_KEY) ?: FALLBACK_LOCALE_TAG)
	UmamoLog.info("config=${storage.configDirectory}")

	application {
		var document by remember { mutableStateOf(initialDocumentHolder.getAndSet(null)) }
		// The title's unsaved marker, mirrored from the session's dirty flag by the window content below,
		// which is where the session lives.
		var dirty by remember { mutableStateOf(false) }
		// The title's file name and read-only marker, mirrored the same way from the document's save target,
		// which is also derived inside the window content.
		var savedPath by remember { mutableStateOf<String?>(null) }
		var readOnly by remember { mutableStateOf(false) }
		val windowState = remember { settings.savedWindowState() }
		// A dump launch's file was opened before the window, so it is recorded here; every other file the
		// command line names is recorded by the open that loads it.
		LaunchedEffect(Unit) { initialDocumentPath?.let { settings.addRecentFile(it) } }

		val quitting = remember { AtomicBoolean(false) }

		/** Saves the window geometry, logs the quit, and exits the application. */
		fun closeApp() {
			if (!quitting.compareAndSet(false, true)) {
				return
			}

			settings.saveWindowState(windowState)
			// A session log that ends here was a clean quit; one that ends anywhere else was not.
			UmamoLog.info("quit")
			exitApplication()
		}
		// Every way out passes through the shell's unsaved-changes guard: the window's close button here, File >
		// Exit inside the shell, and the macOS Quit below.
		val exitGuard = rememberExitGuard()
		// macOS routes Cmd+Q and the Dock's Quit through the application's quit handler, not the window's
		// close request.  Cancelling the OS's quit and asking the guard keeps one path; the handler is
		// unsupported, and nothing is installed, on Windows and Linux.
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
			// Window + taskbar/dock icon.  painterResource decodes the bundled app_icon PNG (the same
			// mascot the packaged installer icons derive from); regenerate via docs/design/appicon/generate.sh.
			icon = painterResource(Res.drawable.app_icon),
			// A document that has never been saved has no file name to show, so the title localizes its own
			// name for it rather than showing the plain-text one the log and export names use.
			title = windowTitleFor(document, savedPath, readOnly, dirty),
		) {
			// The session is derived HERE, in the composition that reads the document, and not in the
			// application scope above.  Window content is its own composition: it reads the document
			// state directly, but sees a value from the outer scope only through the content lambda it
			// was last handed.  A session derived outside reaches EditorApp one frame late, so a newly
			// opened document composes once with the previous document's session - and the export
			// command, the File menu, and the page resolver registered in that frame keep the stale
			// pair.  Deriving both in one place keeps them consistent in every frame.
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
					// Run the whole window content inside UmamoTheme so LocalUmamoColors resolves to the active
					// scheme for everything created here - the Windows title-bar tint AND the GL viewport host,
					// which reads the themed grid-backdrop colors at creation (it lives outside the shell's
					// own UmamoTheme).  The shell re-applies the same theme to its subtree, an idempotent,
					// cheap re-provide.  Without this wrap LocalUmamoColors would fall back to its static dark
					// default, and the viewport grid would not track the theme.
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
						)
					}
				}
			}
		}
	}
}