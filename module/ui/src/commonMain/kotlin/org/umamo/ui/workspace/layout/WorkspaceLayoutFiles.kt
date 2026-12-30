package org.umamo.ui.workspace.layout

import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.readString
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.umamo.settings.Settings
import org.umamo.storage.FilePicker
import org.umamo.storage.UmamoLog
import org.umamo.ui.action.CommandRegistry

/**
 * File import and export for workspace layouts.  Exports flush [commitPendingLayout] before reading
 * settings so pending edits are included.  Imports dispatch `workspace.applyLayout` or
 * `workspace.appendWorkspace` rather than mutating layout state directly.
 *
 * @property Settings        settings            The settings the persisted layout is read from.
 * @property FilePicker      filePicker          The native open and save dialogs.
 * @property CoroutineScope  scope               The scope the dialogs and the file IO run in.
 * @property CommandRegistry commandRegistry     The registry an imported layout or workspace is applied through.
 * @property Function        commitPendingLayout Writes the live layout to settings now if the debounce has yet
 *                                               to; the owner of that debounce supplies it, and keeps its own rules (nothing is written mid-drag).
 */
internal class WorkspaceLayoutFiles(
	private val settings: Settings,
	private val filePicker: FilePicker,
	private val scope: CoroutineScope,
	private val commandRegistry: CommandRegistry,
	private val commitPendingLayout: () -> Unit,
) {
	/**
	 * Returns the text Export All Workspaces writes, containing the whole persisted layout pretty-printed as of now.
	 *
	 * @return String? The layout JSON, or null when no layout has been saved yet.
	 */
	internal fun allWorkspacesText(): String? {
		commitPendingLayout()

		return exportLayoutText(settings)
	}

	/**
	 * Returns the active workspace from the persisted layout as of now for Export This Workspace.
	 *
	 * @return Workspace? The active workspace, or null when no layout has been saved yet.
	 */
	internal fun activeWorkspaceToExport(): Workspace? {
		commitPendingLayout()

		return settings.get(INTERFACE_LAYOUT_KEY)?.let { element -> decodeLayout(element) }?.activeWorkspace()
	}

	/** Exports the whole interface.layout, pretty-printed, to a file; does nothing when no layout has been saved yet. */
	fun exportAllWorkspaces() {
		val text = allWorkspacesText() ?: return
		scope.launch {
			filePicker.saveFile("workspaces", "json")?.let { destination ->
				destination.writeString(text)
				UmamoLog.info("exported all workspaces to ${destination.absolutePath()}")
			}
		}
	}

	/** Exports the active workspace of the persisted layout to a file; its display name (or id) seeds the suggested filename. */
	fun exportThisWorkspace() {
		val active = activeWorkspaceToExport() ?: return
		val text = exportWorkspaceText(active)
		scope.launch {
			filePicker.saveFile(active.name ?: active.id, "json")?.let { destination ->
				destination.writeString(text)
				UmamoLog.info("exported workspace to ${destination.absolutePath()}")
			}
		}
	}

	/**
	 * Imports a layout or workspace JSON file, dispatching based on shape and logging invalid files.
	 */
	fun importWorkspace() {
		scope.launch {
			filePicker.openFile(listOf("json"))?.let { picked ->
				val text = picked.readString()
				val importedLayout = decodeLayoutText(text)

				if (importedLayout != null) {
					commandRegistry.invoke("workspace.applyLayout", importedLayout)
				} else {
					val importedWorkspace = decodeWorkspaceText(text)

					if (importedWorkspace != null) {
						commandRegistry.invoke("workspace.appendWorkspace", importedWorkspace)
					} else {
						UmamoLog.warn("invalid workspace file: ${picked.absolutePath()}")
					}
				}
			}
		}
	}
}