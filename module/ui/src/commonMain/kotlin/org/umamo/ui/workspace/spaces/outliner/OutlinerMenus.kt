package org.umamo.ui.workspace.spaces.outliner

import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandSection
import org.umamo.ui.kit.menu.MenuItem

/** Command dispatched by Select Hierarchy. */
private const val SELECT_HIERARCHY_COMMAND = "outliner.selectHierarchy"

/** Commands dispatched by Add Bone and Add Warp Deformer. */
private const val ADD_BONE_COMMAND = "deformer.addBone"
private const val ADD_WARP_COMMAND = "deformer.addWarp"

/** Clipboard rows shown at the top of an Object-mode row menu. */
internal val CLIPBOARD_ROWS = listOf(CommandMenuRow.Members(CommandSection.EditClipboard))

/**
 * Returns the entities an outliner row menu acts on: the full selection when opened on a selected
 * row, or just [target] otherwise.
 *
 * @param SelectionTarget target    Clicked row's entity.
 * @param Selection       selection Session selection.
 * @return Selection Target entities with [target] active.
 */
internal fun outlinerMenuObjects(target: SelectionTarget, selection: Selection): Selection = Selection(if (target in selection) selection.targets else setOf(target), target)

/**
 * Builds context-menu entries for an outliner row.  Called when the menu opens so mode and
 * command availability reflect live state.
 *
 * @param Selection       objects            Entities targeted by the menu.
 * @param OutlinerLabels  labels             Pre-resolved outliner labels.
 * @param CommandRegistry commands           Registry for Select Hierarchy and deformer creation.
 * @param Function        clipboardMenu      Builds clipboard rows for the given argument.
 * @param Boolean         inObjectMode       Whether Object mode is active (gates clipboard and deformer rows).
 * @param Function        onToggleVisibility Toggles visibility.
 * @param Function        onToggleSelectable Toggles selectability.
 * @param Function        onStartRename      Starts inline rename on the row.
 * @param Function        onRequestDelete    Requests deletion (`true` deletes part subtrees).
 * @return List Menu entries.
 */
internal fun outlinerRowMenuItems(
	objects: Selection,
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
		val clipboardRows = if (inObjectMode) clipboardMenu(objects) else emptyList()

		if (clipboardRows.isNotEmpty()) {
			addAll(clipboardRows)
			add(MenuItem.Separator)
		}

		add(MenuItem.Action(labels.selectHierarchy, onSelect = { commands.invoke(SELECT_HIERARCHY_COMMAND, objects) }))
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
		// Delete removes only the selected items (reparenting a part's children); Delete Hierarchy removes part subtrees.
		add(MenuItem.Action(labels.delete, onSelect = { onRequestDelete(false) }))

		if (objects.targets.any { target -> target is SelectionTarget.Part }) {
			add(MenuItem.Action(labels.deleteHierarchy, onSelect = { onRequestDelete(true) }))
		}
	}