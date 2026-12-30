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

/** The Delete row that deletes the selection, with the chord that does the same. */
private val DELETE_ROWS = listOf(CommandMenuRow.Single("object.delete"))

/**
 * The parts of a row's menu that are read from the command registry, each built as the menu opens for the argument its
 * commands are to run with.
 *
 * @property Function clipboard Builds Cut, Copy, and Paste.
 * @property Function folds     Builds Expand Hierarchy and Collapse Hierarchy.
 * @property Function adds      Builds Add Bone and Add Warp Deformer.
 * @property Function delete    Builds the Delete that acts on the selection.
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
 * An entry shows its command's shortcut only where the shortcut would do what the entry does: a chord acts on the
 * selection, and the menu may be open on a row outside it.
 *
 * @param Selection            objects            Entities targeted by the menu.
 * @param Selection            selection          The session's selection, which a chord would act on.
 * @param String               areaId             The outliner's area, which the fold entries act in.
 * @param OutlinerLabels       labels             Pre-resolved outliner labels.
 * @param CommandRegistry      commands           Registry for Select Hierarchy.
 * @param OutlinerCommandMenus commandMenus       Builders of the entries read from the registry.
 * @param Boolean              inObjectMode       Whether Object mode is active (gates clipboard and deformer rows).
 * @param Function             onToggleVisibility Toggles visibility.
 * @param Function             onToggleSelectable Toggles selectability.
 * @param Function             onStartRename      Starts inline rename on the row.
 * @param Function             onRequestDelete    Requests deletion (`true` deletes part subtrees).
 * @return List Menu entries.
 */
internal fun outlinerRowMenuItems(
	objects: Selection,
	selection: Selection,
	areaId: String,
	labels: OutlinerLabels,
	commands: CommandRegistry,
	commandMenus: OutlinerCommandMenus,
	inObjectMode: Boolean,
	onToggleVisibility: () -> Unit,
	onToggleSelectable: () -> Unit,
	onStartRename: () -> Unit,
	onRequestDelete: (cascade: Boolean) -> Unit,
): List<MenuItem> =
	buildList {
		// Run with no argument, a command acts on the selection and its entry shows its chord.
		val argument = objects.takeUnless { it == selection }
		val holdsPart = objects.targets.any { target -> target is SelectionTarget.Part }
		val clipboardRows = if (inObjectMode) commandMenus.clipboard(argument) else emptyList()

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
			addAll(commandMenus.adds(argument))
		}

		add(MenuItem.Separator)

		// Delete removes only the selected items (reparenting a part's children); Delete Hierarchy removes part subtrees.
		// The object.delete command leaves parts alone, so it stands in for the entry only when there are none.  Which
		// object is active makes no difference to a delete.
		if (inObjectMode && !holdsPart && objects.targets == selection.targets) {
			addAll(commandMenus.delete(null))
		} else {
			add(MenuItem.Action(labels.delete, onSelect = { onRequestDelete(false) }))
		}

		if (holdsPart) {
			add(MenuItem.Action(labels.deleteHierarchy, onSelect = { onRequestDelete(true) }))
		}
	}