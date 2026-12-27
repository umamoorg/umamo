package org.umamo.ui.workspace.spaces.outliner

import org.umamo.edit.SelectionTarget
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandSection
import org.umamo.ui.kit.menu.MenuItem

/** The command Select Hierarchy dispatches, so the palette and a future binding share the edit. */
private const val SELECT_HIERARCHY_COMMAND = "outliner.selectHierarchy"

/** The command Add Warp Deformer dispatches, so the palette, the viewport's menu, and this row share the edit. */
private const val ADD_BONE_COMMAND = "deformer.addBone"
private const val ADD_WARP_COMMAND = "deformer.addWarp"

/** A row's Cut, Copy, and Paste, to be run with the row's entity. */
internal val CLIPBOARD_ROWS = listOf(CommandMenuRow.Members(CommandSection.EditClipboard))

/**
 * Builds the context-menu entries for a real outliner row, by entity kind.  Selectability gates only viewport
 * picking, so every entry stays enabled on an unselectable row.
 *
 * A plain function over the resolved labels: the row builds it as its menu opens, so the mode and the command's
 * availability are read as they are then.
 *
 * @param SelectionTarget target             The row's entity.
 * @param OutlinerLabels  labels             The outliner's localized chrome.
 * @param CommandRegistry commands           The registry Select Hierarchy (with the row as its argument) and Add Warp Deformer
 *   dispatch through.
 * @param Function        clipboardMenu      The clipboard rows, each acting on the entity it is handed.
 * @param Boolean         inObjectMode       Whether the session is in Object mode, the only mode the clipboard rows, Add Bone, and
 *   Add Warp Deformer are listed in.
 * @param Function        onToggleVisibility Flips the entity's visibility.
 * @param Function        onToggleSelectable Flips the entity's selectability.
 * @param Function        onStartRename      Opens the inline rename.
 * @param Function        onRequestDelete    Requests a delete (true = the part's whole subtree, false = just this item, a
 *   part's contents rising to its parent).
 * @return List The menu entries.
 */
internal fun outlinerRowMenuItems(
	target: SelectionTarget,
	labels: OutlinerLabels,
	commands: CommandRegistry,
	clipboardMenu: (argument: Any?) -> List<MenuItem>,
	inObjectMode: Boolean,
	onToggleVisibility: () -> Unit,
	onToggleSelectable: () -> Unit,
	onStartRename: () -> Unit,
	onRequestDelete: (cascade: Boolean) -> Unit,
): List<MenuItem> =
	buildList {
		val clipboardRows = if (inObjectMode) clipboardMenu(target) else emptyList()

		if (clipboardRows.isNotEmpty()) {
			addAll(clipboardRows)
			add(MenuItem.Separator)
		}

		add(MenuItem.Action(labels.selectHierarchy, onSelect = { commands.invoke(SELECT_HIERARCHY_COMMAND, target) }))
		add(MenuItem.Separator)
		add(MenuItem.Action(labels.visibility, onSelect = onToggleVisibility))

		add(MenuItem.Action(labels.selectable, onSelect = onToggleSelectable))
		add(MenuItem.Action(labels.rename, onSelect = onStartRename))

		if (inObjectMode) {
			add(MenuItem.Separator)
			add(MenuItem.Action(labels.addBone, onSelect = { commands.invoke(ADD_BONE_COMMAND) }, enabled = commands[ADD_BONE_COMMAND]?.isAvailable() == true))
			add(MenuItem.Action(labels.addWarp, onSelect = { commands.invoke(ADD_WARP_COMMAND) }, enabled = commands[ADD_WARP_COMMAND]?.isAvailable() == true))
		}

		add(MenuItem.Separator)
		// "Delete" removes just this item (a part keeps its contents, which rise to the parent); "Delete
		// Hierarchy" removes a part's whole subtree.  A drawable / deformer has no hierarchy, so just "Delete".
		add(MenuItem.Action(labels.delete, onSelect = { onRequestDelete(false) }))

		if (target is SelectionTarget.Part) {
			add(MenuItem.Action(labels.deleteHierarchy, onSelect = { onRequestDelete(true) }))
		}
	}