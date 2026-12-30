package org.umamo.ui.document

import org.umamo.format.FileRole
import org.umamo.format.FormatRegistry
import org.umamo.storage.UmamoLog
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.workspace.commands.ImportArtworkRequest

/**
 * Classification of a set of dropped files.  The first file's extension selects the route (loaders still verify
 * the real format from bytes), and incompatible files are reported in [ignored].
 */
internal sealed interface DropRoute {
	/** The files the chosen way in cannot use, in the order they were dropped. */
	val ignored: List<String>

	/**
	 * Opens [path] as the document, replacing what is open.  Unrecognized extensions route here so the loader
	 * reports the failure alert.
	 *
	 * @property String       path    The file to open.
	 * @property List<String> ignored The remaining dropped files.
	 */
	class OpenDocument(val path: String, override val ignored: List<String>) : DropRoute

	/**
	 * Add [paths] to the open document as source artwork.
	 *
	 * @property List<String> paths   The artwork files to add, in the order they were dropped.
	 * @property List<String> ignored Everything in the drop that was not artwork.
	 */
	class AddArtwork(val paths: List<String>, override val ignored: List<String>) : DropRoute

	/** Nothing to do - the drop carried no files. */
	data object None : DropRoute {
		override val ignored: List<String> = emptyList()
	}
}

/**
 * Reads what a drop of [paths] means (see [DropRoute] for why the first file decides).
 *
 * @param List<String> paths The dropped files' stored paths, in the order the platform reported them.
 * @return DropRoute The way in, and what it leaves behind.
 */
internal fun dropRouteFor(paths: List<String>): DropRoute {
	val first = paths.firstOrNull() ?: return DropRoute.None

	if (FormatRegistry.kindForFileName(first)?.role == FileRole.Artwork) {
		val artwork = paths.filter { path -> FormatRegistry.kindForFileName(path)?.role == FileRole.Artwork }

		return DropRoute.AddArtwork(artwork, paths - artwork.toSet())
	}

	return DropRoute.OpenDocument(first, paths.drop(1))
}

/**
 * Dispatches dropped [paths] through [commands] so document opens use the unsaved-changes gate and artwork
 * imports use command routing.  Calls [onArtworkRefused] when artwork is dropped on a document that cannot
 * accept it.
 *
 * @param List<String>    paths            The dropped files' stored paths, in the order the platform reported them.
 * @param CommandRegistry commands         The registry the two file commands are registered in.
 * @param Function        onArtworkRefused Called when dropped artwork was not added because the command does not apply.
 */
internal fun openDroppedFiles(paths: List<String>, commands: CommandRegistry, onArtworkRefused: () -> Unit) {
	val route = dropRouteFor(paths)

	if (route.ignored.isNotEmpty()) {
		UmamoLog.info("drag and drop: ${route.ignored.size} dropped file(s) were not used - ${route.ignored.joinToString()}")
	}

	when (route) {
		is DropRoute.OpenDocument -> {
			commands.invoke("file.openPath", route.path)
		}

		is DropRoute.AddArtwork -> {
			if (!commands.invoke("file.importArtwork", ImportArtworkRequest(route.paths))) {
				onArtworkRefused()
			}
		}

		DropRoute.None -> {}
	}
}