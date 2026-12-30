package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionOps
import org.umamo.edit.structure.hideUnselected
import org.umamo.edit.structure.toggleVisibility
import org.umamo.edit.structure.unhideAll
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentAvailability
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandTable
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.resources.*
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.SpaceScope
import org.umamo.ui.workspace.spaces.outliner.OUTLINER_ROOT_ID
import org.umamo.ui.workspace.spaces.outliner.OutlinerFoldHub
import org.umamo.ui.workspace.spaces.outliner.OutlinerFoldRequest
import org.umamo.ui.workspace.spaces.outliner.outlinerNodeId

/**
 * Builds commands acting on the object selection: visibility toggle, Hide Unselected, Unhide All,
 * and the Outliner's select, expand, and collapse hierarchy.
 *
 * @param EditorSession?      editorSession Open document's session, or null.
 * @param SelectionHandle?    selection     Object-selection handle, or null.
 * @param CommandRouting      routing       The hovered-area resolver, read at dispatch.
 * @param OutlinerFoldHub     outlinerFolds The open outliners' folds, by area.
 * @param SessionAvailability availability  Shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun objectCommands(
	editorSession: EditorSession?,
	selection: SelectionHandle?,
	routing: CommandRouting,
	outlinerFolds: OutlinerFoldHub,
	availability: SessionAvailability,
): List<Command> {
	/**
	 * A command that opens or closes whole hierarchies of an outliner: the rows it is run with, else the selected rows
	 * of the hovered one, or all of it with nothing selected.
	 *
	 * @param String         id    The command's id.
	 * @param StringResource title The command's title.
	 * @param Boolean        open  Whether it opens them.
	 * @return Command The command.
	 */
	fun fold(id: String, title: StringResource, open: Boolean): Command =
		Command(
			id,
			title = title,
			availability = availability.hasDocument,
			availableFor =
				CommandArgumentAvailability { argument ->
					val request = argument as? OutlinerFoldRequest
					request == null || outlinerFolds.forArea(request.areaId)?.canFold(request.nodeIds) == true
				},
			spaces = SpaceScope.of(SpaceKind.Outliner),
			keymapCategory = KeymapCategory.View,
		) { argument ->
			val request =
				argument as? OutlinerFoldRequest ?: routing.areaOf(SpaceKind.Outliner)?.let { areaId ->
					val selected = editorSession?.selection?.value?.targets.orEmpty().map { target -> outlinerNodeId(target) }.toSet()

					OutlinerFoldRequest(areaId, selected.ifEmpty { setOf(OUTLINER_ROOT_ID) })
				}

			if (request != null) {
				outlinerFolds.forArea(request.areaId)?.fold(request.nodeIds, open)
			}
		}

	return commandTable(
		CommandTable.Object,
		// Suggested in Object mode only; in Edit mode it would hide the active mesh.
		Command(
			"object.toggleVisibility",
			title = Res.string.cmd_toggle_visibility,
			availability = availability.hasDocument,
			hint = CommandHint(Res.string.status_bind_visibility, suggestedWhen = availability.inObjectMode),
		) {
			val current = selection?.selection
			val active = current?.active

			if (editorSession != null && active != null && !current.isEmpty) {
				editorSession.toggleVisibility(active, current.targets)
			}
		},
		// Restricted to Object mode so Shift+H and Alt+H remain free for element hiding in Edit mode.
		Command(
			"object.hideUnselected",
			title = Res.string.cmd_hide_unselected,
			availability = availability.inObjectMode,
		) {
			editorSession?.hideUnselected()
		},
		Command(
			"object.unhideAll",
			title = Res.string.cmd_unhide_all,
			availability = availability.inObjectMode,
		) {
			editorSession?.unhideAll()
		},
		// Uses the provided selection argument (Outliner context menu) or expands the current selection.
		Command(
			"outliner.selectHierarchy",
			title = Res.string.cmd_outliner_select_hierarchy,
			availability = availability.hasDocument,
			keymapCategory = KeymapCategory.Select,
		) { argument ->
			editorSession?.setSelection(SelectionOps.selectHierarchy(selectionFor(argument, editorSession), editorSession.model.value))
		},
		fold("outliner.expandHierarchy", Res.string.cmd_outliner_expand_hierarchy, open = true),
		fold("outliner.collapseHierarchy", Res.string.cmd_outliner_collapse_hierarchy, open = false),
	)
}