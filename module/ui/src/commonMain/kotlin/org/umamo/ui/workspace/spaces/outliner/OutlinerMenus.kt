package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.ui.action.CommandMenuRow
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.rememberCommandMenuFor
import org.umamo.ui.kit.menu.MenuItem

/** Command dispatched by Select Hierarchy. */
private const val SELECT_HIERARCHY_COMMAND = "outliner.selectHierarchy"

/** Clipboard rows shown at the top of an Object-mode row menu. */
private val CLIPBOARD_ROWS = listOf(CommandMenuRow.Members(CommandSection.EditClipboard))

/** The rows that fold a row's hierarchy, which a synthetic row has alone. */
private val FOLD_ROWS = listOf(CommandMenuRow.Single("outliner.expandHierarchy"), CommandMenuRow.Single("outliner.collapseHierarchy"))

/** The rows that add a deformer over what the menu acts on. */
private val ADD_ROWS = listOf(CommandMenuRow.Single("deformer.addBone"), CommandMenuRow.Single("deformer.addWarp"))

/** The row that deletes what the menu acts on, leaving what was under it. */
private val DELETE_ROWS = listOf(CommandMenuRow.Single("object.delete"))

/**
 * The parts of a row's menu that are read from the command registry, each built as the menu opens for the argument its
 * commands are to run with.
 *
 * @property Function clipboard Builds Cut, Copy, and Paste.
 * @property Function folds     Builds Expand Hierarchy and Collapse Hierarchy.
 * @property Function adds      Builds Add Bone and Add Warp Deformer.
 * @property Function delete    Builds Delete.
 */
@Immutable
internal class OutlinerCommandMenus(
	val clipboard: (argument: Any?) -> List<MenuItem>,
	val folds: (argument: Any?) -> List<MenuItem>,
	val adds: (argument: Any?) -> List<MenuItem>,
	val delete: (argument: Any?) -> List<MenuItem>,
)

/**
 * The registry-built parts of the outliner's row menus, one set shared by every row.
 *
 * @return OutlinerCommandMenus The builders, the same instance until the registry or the keymap changes.
 */
@Composable
internal fun rememberOutlinerCommandMenus(): OutlinerCommandMenus {
	val clipboard = rememberCommandMenuFor(CLIPBOARD_ROWS)
	val folds = rememberCommandMenuFor(FOLD_ROWS)
	val adds = rememberCommandMenuFor(ADD_ROWS)
	val delete = rememberCommandMenuFor(DELETE_ROWS)

	return remember(clipboard, folds, adds, delete) { OutlinerCommandMenus(clipboard, folds, adds, delete) }
}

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
 * @param Selection            objects            Entities targeted by the menu.
 * @param String               areaId             The outliner's area, which the fold entries act in.
 * @param OutlinerLabels       labels             Pre-resolved outliner labels.
 * @param CommandRegistry      commands           Registry for Select Hierarchy.
 * @param OutlinerCommandMenus commandMenus       Builders of the entries read from the registry.
 * @param Boolean              inObjectMode       Whether Object mode is active (gates clipboard and deformer rows).
 * @param Function             onToggleVisibility Toggles visibility.
 * @param Function             onToggleSelectable Toggles selectability.
 * @param Function             onStartRename      Starts inline rename on the row.
 * @param Function             onDeleteHierarchy  Deletes the entities with everything under the parts among them.
 * @return List Menu entries.
 */
internal fun outlinerRowMenuItems(
	objects: Selection,
	areaId: String,
	labels: OutlinerLabels,
	commands: CommandRegistry,
	commandMenus: OutlinerCommandMenus,
	inObjectMode: Boolean,
	onToggleVisibility: () -> Unit,
	onToggleSelectable: () -> Unit,
	onStartRename: () -> Unit,
	onDeleteHierarchy: () -> Unit,
): List<MenuItem> =
	buildList {
		val clipboardRows = if (inObjectMode) commandMenus.clipboard(objects) else emptyList()

		if (clipboardRows.isNotEmpty()) {
			addAll(clipboardRows)
			add(MenuItem.Separator)
		}

		add(MenuItem.Action(labels.selectHierarchy, onSelect = { commands.invoke(SELECT_HIERARCHY_COMMAND, objects) }))
		addAll(commandMenus.folds(OutlinerFoldRequest(areaId, objects.targets.map { target -> outlinerNodeId(target) }.toSet())))
		add(MenuItem.Separator)
		add(MenuItem.Action(labels.visibility, onSelect = onToggleVisibility))

		add(MenuItem.Action(labels.selectable, onSelect = onToggleSelectable))
		add(MenuItem.Action(labels.rename, onSelect = onStartRename))

		if (inObjectMode) {
			add(MenuItem.Separator)
			addAll(commandMenus.adds(objects))
		}

		add(MenuItem.Separator)

		// Delete removes only the objects themselves (reparenting a part's children); Delete Hierarchy removes part subtrees.
		addAll(commandMenus.delete(objects))

		if (objects.targets.any { target -> target is SelectionTarget.Part }) {
			add(MenuItem.Action(labels.deleteHierarchy, onSelect = onDeleteHierarchy))
		}
	}