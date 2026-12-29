package org.umamo.ui.app

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.umamo.edit.EditorSession
import org.umamo.settings.Settings
import org.umamo.storage.FilePicker
import org.umamo.storage.OkioAppStorage
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.document.Document
import org.umamo.ui.document.DocumentFile
import org.umamo.ui.document.PuppetDocument
import org.umamo.ui.model.clipboard.EditorClipboard
import org.umamo.ui.workspace.editorstate.AreaViewStates

/**
 * Test fixture for app controllers with in-memory settings, a cancelled file picker, and a registry
 * whose shell commands record invocations instead of opening overlays.
 *
 * Controllers read the open document through [EditorAppServices.current]; assign [context] to swap it.
 *
 * @param CoroutineScope  scope      Scope for controller coroutines.
 * @param HostHeap?       hostHeap   Host memory limit, or null when unset.
 * @param FilePicker      filePicker File dialog implementation.
 * @param EditorClipboard clipboard  Application clipboard instance.
 */
internal class AppControllerFixture(
	private val scope: CoroutineScope,
	hostHeap: HostHeap? = null,
	filePicker: FilePicker = CancelledFilePicker,
	clipboard: EditorClipboard = EditorClipboard(),
) {
	/** Every command the controllers dispatched, in order, with its argument. */
	val invocations = ArrayList<Pair<String, Any?>>()

	/** Every document the controllers swapped in, in order. */
	val opened = ArrayList<Document>()

	/** The settings the controllers write recent files to. */
	val settings: Settings

	/** The registry, holding a recorder for each shell command a controller raises. */
	val registry = CommandRegistry()

	/** Open document context seen by the controllers; starts empty. */
	var context: OpenDocumentContext = contextFor(null)

	/** Collaborators passed to the controllers under test. */
	val services: EditorAppServices

	init {
		val fileSystem = FakeFileSystem()
		val configDirectory = "/config".toPath()
		fileSystem.createDirectories(configDirectory)
		settings = Settings.load(OkioAppStorage(fileSystem, configDirectory, "/data".toPath(), "/cache".toPath()), "{}")

		for (commandId in listOf("document.confirmReplace", "document.confirmExit", "document.openFailed", "document.alert", "document.confirm")) {
			registry.register(Command(commandId, title = null) { argument -> invocations.add(commandId to argument) })
		}

		services =
			EditorAppServices(
				settings = settings,
				scope = scope,
				filePicker = filePicker,
				commandRegistry = registry,
				current = { context },
				onOpen = { document -> opened.add(document) },
				untitledName = { "Untitled" },
				hostHeap = hostHeap,
				clipboard = clipboard,
			)
	}

	/**
	 * Joins all child coroutines launched on the shared scope, excluding the caller's own job.
	 * File reads run on a real IO dispatcher, so the test scheduler's idle point does not cover them.
	 */
	suspend fun settle() {
		val caller = currentCoroutineContext().job
		scope.coroutineContext.job.children.filter { child -> child !== caller }.forEach { child -> child.join() }
	}

	/**
	 * The arguments [commandId] was dispatched with, in order.
	 *
	 * @param String commandId The command.
	 * @return List Its arguments, one per dispatch.
	 */
	fun argumentsOf(commandId: String): List<Any?> = invocations.filter { (id, _) -> id == commandId }.map { (_, argument) -> argument }

	companion object {
		/**
		 * Builds an [OpenDocumentContext] for [document] with no resolved atlas pages and empty area state.
		 *
		 * @param Document? document Open document, or null.
		 * @return OpenDocumentContext Constructed context.
		 */
		fun contextFor(document: Document?): OpenDocumentContext {
			val session = (document as? PuppetDocument)?.let { puppetDocument -> EditorSession(puppetDocument.puppet, puppetDocument.liveParams.values) }

			return OpenDocumentContext(document, session, document?.let { origin -> DocumentFile(origin) }, atlasPages = null, areaViewStates = AreaViewStates(null))
		}
	}
}

/** File picker whose dialogs are always cancelled. */
private object CancelledFilePicker : FilePicker {
	override suspend fun openFile(extensions: List<String>): PlatformFile? = null

	override suspend fun saveFile(suggestedName: String, extension: String): PlatformFile? = null
}