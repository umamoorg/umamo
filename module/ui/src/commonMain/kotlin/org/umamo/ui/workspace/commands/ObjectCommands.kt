package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionOps
import org.umamo.edit.structure.hideUnselected
import org.umamo.edit.structure.toggleVisibility
import org.umamo.edit.structure.unhideAll
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandTable
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.resources.*

/**
 * Builds commands acting on the object selection: visibility toggle, Hide Unselected, Unhide All,
 * and Outliner select-hierarchy.
 *
 * @param EditorSession?      editorSession Open document's session, or null.
 * @param SelectionHandle?    selection     Object-selection handle, or null.
 * @param SessionAvailability availability  Shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun objectCommands(
	editorSession: EditorSession?,
	selection: SelectionHandle?,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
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
	)