package org.umamo.ui.workspace.layout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.umamo.ui.workspace.SpaceKind

/**
 * Owns the live workspace layout and routes every mutation through [onLayoutChange].  Edits that may
 * dispose or re-home the focused subtree also bump [structuralEditCount] so the shell reclaims focus.
 */
internal class WorkspaceLayoutController(
	initialLayout: InterfaceLayout,
	private val onLayoutChange: (InterfaceLayout) -> Unit,
) {
	/** The live layout every shell chrome piece renders from. */
	var layout: InterfaceLayout by mutableStateOf(initialLayout)
		private set

	/** Bumped on every focus-hazardous edit; the shell's refocus effect keys on it. */
	var structuralEditCount: Int by mutableStateOf(0)
		private set

	/** The workspace currently being renamed in place, or null. */
	var renamingWorkspaceId: String? by mutableStateOf(null)
		private set

	/**
	 * Publishes [newLayout]: swaps the live state, notifies the persistence hook, and bumps the
	 * structural counter when the edit can strand focus.
	 *
	 * @param InterfaceLayout newLayout  The layout to publish.
	 * @param Boolean         structural Whether the edit may have disposed the focused subtree.
	 */
	private fun publish(newLayout: InterfaceLayout, structural: Boolean) {
		layout = newLayout
		onLayoutChange(newLayout)

		if (structural) {
			structuralEditCount++
		}
	}

	/**
	 * Applies a structural edit to the active workspace's area tree and republishes the layout.
	 *
	 * @param AreaCommand command The structural edit.
	 */
	fun applyAreaCommand(command: AreaCommand) {
		val root = layout.activeWorkspace()?.root ?: return
		publish(layout.withActiveRoot(reduce(root, command)), structural = true)
	}

	/**
	 * Replaces the active workspace's root from a ratio drag.
	 *
	 * @param AreaNode newRoot The updated tree.
	 */
	fun updateActiveRoot(newRoot: AreaNode) {
		publish(layout.withActiveRoot(newRoot), structural = false)
	}

	/**
	 * Activates [workspaceId].
	 *
	 * @param String workspaceId The workspace to activate.
	 */
	fun setActiveWorkspace(workspaceId: String) {
		publish(layout.copy(activeWorkspaceId = workspaceId), structural = false)
	}

	/**
	 * Moves the active selection [delta] tabs along the strip, wrapping at both ends.
	 *
	 * @param Int delta Tabs to move by (negative = left).
	 */
	fun switchBy(delta: Int) {
		publish(layout.withActiveShiftedBy(delta), structural = true)
	}

	/**
	 * Appends a new single-viewport workspace named from [suggestedName] (deduped) and activates it.
	 *
	 * @param String suggestedName The localized base name to dedupe from.
	 */
	fun create(suggestedName: String) {
		val workspace =
			Workspace(
				id = newWorkspaceId(),
				root = LeafArea(newAreaId(), SpaceKind.Viewport2D),
				name = uniqueWorkspaceName(suggestedName, layout.workspaces),
			)
		publish(layout.withWorkspaceInserted(workspace, layout.workspaces.size, activate = true), structural = true)
	}

	/**
	 * Inserts a copy of [sourceId] (fresh ids via [cloneAreaTree], deduped [suggestedName]) after it.
	 *
	 * @param String sourceId      The workspace to copy.
	 * @param String suggestedName The name to dedupe from.
	 */
	fun duplicate(sourceId: String, suggestedName: String) {
		val sourceIndex = layout.workspaces.indexOfFirst { workspace -> workspace.id == sourceId }

		if (sourceIndex < 0) {
			return
		}

		val source = layout.workspaces[sourceIndex]
		val copy =
			Workspace(
				id = newWorkspaceId(),
				root = cloneAreaTree(source.root),
				name = uniqueWorkspaceName(suggestedName, layout.workspaces),
			)
		publish(layout.withWorkspaceInserted(copy, sourceIndex + 1, activate = true), structural = true)
	}

	/**
	 * Removes [targetId] (ignored if it is the last workspace) and clears any active rename on it.
	 *
	 * @param String targetId The workspace to remove.
	 */
	fun delete(targetId: String) {
		if (renamingWorkspaceId == targetId) {
			renamingWorkspaceId = null
		}

		publish(layout.withWorkspaceRemoved(targetId), structural = true)
	}

	/**
	 * Moves the workspace at [fromIndex] to [toIndex] in tab order and republishes the layout.
	 *
	 * @param Int fromIndex The dragged tab's index.
	 * @param Int toIndex   The destination index.
	 */
	fun reorder(fromIndex: Int, toIndex: Int) {
		publish(layout.withWorkspacesReordered(fromIndex, toIndex), structural = false)
	}

	/**
	 * Opens the in-place rename editor on [workspaceId]'s tab.  Nothing is renamed until the editor commits.
	 *
	 * @param String workspaceId The workspace to rename; one the layout does not hold is ignored.
	 */
	fun beginRename(workspaceId: String) {
		if (layout.workspaces.any { workspace -> workspace.id == workspaceId }) {
			renamingWorkspaceId = workspaceId
		}
	}

	/** Closes the in-place rename editor without renaming, as Escape or a blank name does. */
	fun cancelRename() {
		renamingWorkspaceId = null
	}

	/**
	 * Sets the display name of [workspaceId] from an inline rename, closes the editor, and republishes the layout.
	 *
	 * @param String workspaceId The workspace to rename.
	 * @param String newName     The new display name.
	 */
	fun rename(workspaceId: String, newName: String) {
		renamingWorkspaceId = null
		publish(layout.withWorkspaceRenamed(workspaceId, newName), structural = false)
	}

	/**
	 * Resets the active workspace to its default tree, or a single 2D viewport for user-created ones.
	 */
	fun resetActive() {
		val active = layout.activeWorkspace() ?: return
		// defaultLayout() mints fresh area ids on every call, so the built-in root is already collision-free.
		val builtinRoot = defaultLayout().workspaces.firstOrNull { workspace -> workspace.id == active.id }?.root
		val resetRoot = builtinRoot ?: LeafArea(newAreaId(), SpaceKind.Viewport2D)
		publish(layout.withActiveRoot(resetRoot), structural = true)
	}

	/**
	 * Appends [imported] as a new active tab with fresh ids and a deduplicated name.
	 *
	 * @param Workspace imported     The parsed workspace to append.
	 * @param String    fallbackName The localized base name used when the import carries none.
	 */
	fun appendImported(imported: Workspace, fallbackName: String) {
		val copy =
			Workspace(
				id = newWorkspaceId(),
				root = cloneAreaTree(imported.root),
				name = uniqueWorkspaceName(imported.name ?: fallbackName, layout.workspaces),
			)
		publish(layout.withWorkspaceInserted(copy, layout.workspaces.size, activate = true), structural = true)
	}

	/**
	 * Replaces the entire layout with [imported].
	 *
	 * @param InterfaceLayout imported The parsed layout to apply.
	 */
	fun applyImported(imported: InterfaceLayout) {
		renamingWorkspaceId = null
		publish(imported, structural = true)
	}
}