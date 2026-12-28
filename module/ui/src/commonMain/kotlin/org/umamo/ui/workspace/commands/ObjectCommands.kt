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
 * The commands acting on the object selection itself: the visibility toggle, Hide Unselected, Unhide All,
 * and the outliner's select-hierarchy.  All work off the selection rather than the pointer, so they need no
 * routing - a selection is already a statement about what is meant, wherever the pointer happens to sit.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param SelectionHandle?    selection     The object-selection handle, or null with no document.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun objectCommands(
	editorSession: EditorSession?,
	selection: SelectionHandle?,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
		CommandTable.Object,
		// Flips the selected objects' eyes as one undo step.
		// Suggested in Object mode alone: in Edit mode the key hides the very drawable being edited, which
		// runs but is not worth advertising beside the mesh tools.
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
		// Object mode only, so Shift+H and Alt+H stay free for hiding mesh elements in Edit mode.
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
		// Select Hierarchy: with an argument (what an outliner row's menu acts on) the subtrees of those objects
		// replace the selection; without one (the palette) the current selection expands in place.
		Command(
			"outliner.selectHierarchy",
			title = Res.string.cmd_outliner_select_hierarchy,
			availability = availability.hasDocument,
			keymapCategory = KeymapCategory.Select,
		) { argument ->
			editorSession?.setSelection(SelectionOps.selectHierarchy(selectionFor(argument, editorSession), editorSession.model.value))
		},
	)