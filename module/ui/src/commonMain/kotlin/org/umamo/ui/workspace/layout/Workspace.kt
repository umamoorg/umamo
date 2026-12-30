package org.umamo.ui.workspace.layout

import kotlinx.serialization.Serializable

/**
 * A top-level workspace tab holding an independent area tree.  Built-ins use fixed ids ("modelling",
 * "texture", "physics") with a null [name] so their tab titles stay localized.
 *
 * @property String   id   The stable workspace identity (also the title-resolution key for built-ins).
 * @property AreaNode root The root of this workspace's area tree.
 * @property String?  name The user-supplied display name, or null for a built-in whose title is
 *                         resolved from [id] (so a built-in's tab label stays localized).  User-created and duplicated
 *                         workspaces carry a literal name here - user data, shown verbatim, never localized.
 */
@Serializable
data class Workspace(
	val id: String,
	val root: AreaNode,
	val name: String? = null,
)

/**
 * The persisted interface layout stored under [INTERFACE_LAYOUT_KEY].  An empty [workspaces] list
 * signals that defaults should be seeded.
 *
 * @property String activeWorkspaceId The id of the workspace currently shown.
 * @property List   workspaces        The workspaces, in tab order.
 */
@Serializable
data class InterfaceLayout(
	val activeWorkspaceId: String,
	val workspaces: List<Workspace>,
) {
	/**
	 * The active workspace, falling back to the first when [activeWorkspaceId] is missing.
	 *
	 * @return Workspace? The workspace to display.
	 */
	fun activeWorkspace(): Workspace? = workspaces.firstOrNull { workspace -> workspace.id == activeWorkspaceId } ?: workspaces.firstOrNull()

	/**
	 * Returns a copy with the active workspace's root replaced by [newRoot].
	 *
	 * @param AreaNode newRoot The replacement root for the active workspace.
	 * @return InterfaceLayout The updated layout (unchanged if there is no active workspace).
	 */
	fun withActiveRoot(newRoot: AreaNode): InterfaceLayout {
		val active = activeWorkspace() ?: return this

		return copy(workspaces = workspaces.map { workspace -> if (workspace.id == active.id) workspace.copy(root = newRoot) else workspace })
	}

	/**
	 * The active workspace's index in tab order, or 0 when [activeWorkspaceId] is missing.
	 *
	 * @return Int The active workspace's index.
	 */
	fun activeIndex(): Int = workspaces.indexOfFirst { workspace -> workspace.id == activeWorkspaceId }.coerceAtLeast(0)

	/**
	 * Moves the active selection [delta] tabs along the strip, wrapping at both ends.
	 *
	 * @param Int delta How many tabs to move (negative is leftward / previous).
	 * @return InterfaceLayout The layout with the active id shifted.
	 */
	fun withActiveShiftedBy(delta: Int): InterfaceLayout {
		if (workspaces.isEmpty()) {
			return this
		}

		val count = workspaces.size
		// Kotlin's % can yield a negative result for a leftward delta; the extra + count and second % fold it back.
		val shiftedIndex = ((activeIndex() + delta) % count + count) % count

		return copy(activeWorkspaceId = workspaces[shiftedIndex].id)
	}

	/**
	 * Inserts [workspace] at [atIndex] (clamped), optionally activating it.
	 *
	 * @param Workspace workspace The workspace to insert.
	 * @param Int       atIndex   The target index (clamped to 0..size).
	 * @param Boolean   activate  Whether to switch the active tab to the inserted workspace.
	 * @return InterfaceLayout The layout with the workspace inserted.
	 */
	fun withWorkspaceInserted(workspace: Workspace, atIndex: Int, activate: Boolean): InterfaceLayout {
		val updated = workspaces.toMutableList()
		updated.add(atIndex.coerceIn(0, updated.size), workspace)

		return copy(
			workspaces = updated,
			activeWorkspaceId = if (activate) workspace.id else activeWorkspaceId,
		)
	}

	/**
	 * Removes the workspace with [id], refusing to remove the last one.
	 *
	 * @param String id The workspace id to remove.
	 * @return InterfaceLayout The layout with the workspace removed (unchanged if it was the last or absent).
	 */
	fun withWorkspaceRemoved(id: String): InterfaceLayout {
		if (workspaces.size <= 1) {
			return this
		}

		val removedIndex = workspaces.indexOfFirst { workspace -> workspace.id == id }

		if (removedIndex < 0) {
			return this
		}

		val remaining = workspaces.filterNot { workspace -> workspace.id == id }
		val nextActiveId =
			if (activeWorkspaceId == id) {
				remaining[removedIndex.coerceAtMost(remaining.size - 1)].id
			} else {
				activeWorkspaceId
			}

		return copy(workspaces = remaining, activeWorkspaceId = nextActiveId)
	}

	/**
	 * Moves the workspace at [fromIndex] to [toIndex] without changing the active selection.
	 *
	 * @param Int fromIndex The current index of the workspace to move.
	 * @param Int toIndex   The destination index in the final ordering.
	 * @return InterfaceLayout The reordered layout (unchanged if fromIndex is out of range).
	 */
	fun withWorkspacesReordered(fromIndex: Int, toIndex: Int): InterfaceLayout {
		if (fromIndex !in workspaces.indices) {
			return this
		}

		val updated = workspaces.toMutableList()
		val moved = updated.removeAt(fromIndex)
		updated.add(toIndex.coerceIn(0, updated.size), moved)

		return copy(workspaces = updated)
	}

	/**
	 * Sets the literal display [name] of the workspace with [id], overriding any built-in title.
	 *
	 * @param String id   The workspace id to rename.
	 * @param String name The new display name.
	 * @return InterfaceLayout The layout with the workspace renamed.
	 */
	fun withWorkspaceRenamed(id: String, name: String): InterfaceLayout =
		copy(workspaces = workspaces.map { workspace -> if (workspace.id == id) workspace.copy(name = name) else workspace })
}