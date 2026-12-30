package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorMode
import org.umamo.edit.SelectionOps
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandState
import org.umamo.ui.action.CommandTable
import org.umamo.ui.action.KeymapCategory
import org.umamo.ui.model.EditorModeHandle
import org.umamo.ui.model.SelectionHandle
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons

/**
 * Selection-clear and editor-mode commands.
 *
 * Kept separate from session-scoped tables because these close over [selection] and [editorMode] handles.
 *
 * @param SelectionHandle?  selection  The selection handle, or null with no document.
 * @param EditorModeHandle? editorMode The mode handle, or null with no document.
 * @return List<Command> The commands to register.
 */
internal fun modeCommands(selection: SelectionHandle?, editorMode: EditorModeHandle?): List<Command> {
	// Selection and mode commands need an open document (its selection / mode holders exist).
	val hasSelection = CommandAvailability { selection != null }
	val hasMode = CommandAvailability { editorMode != null }
	// Suggest the Edit-mode hint only outside Edit mode; Pose mode omits a status hint because the status
	// bar does not distinguish a viewport from a UV editor.
	val outsideEditMode = CommandAvailability { editorMode != null && editorMode.mode != EditorMode.Edit }

	/**
	 * Returns whether [mode] is active, defaulting to Object mode when no document is open.
	 *
	 * @param EditorMode mode The mode to report on.
	 * @return CommandState The state of the command that sets [mode].
	 */
	fun modeState(mode: EditorMode): CommandState = CommandState { (editorMode?.mode ?: EditorMode.Object) == mode }

	return commandTable(
		CommandTable.Mode,
		Command(
			"select.clear",
			title = Res.string.cmd_select_clear,
			availability = hasSelection,
			keymapCategory = KeymapCategory.Select,
		) {
			selection?.set(SelectionOps.clear())
		},
		Command(
			"mode.toggleEdit",
			title = Res.string.cmd_mode_toggle_edit,
			availability = hasMode,
			hint = CommandHint(Res.string.status_bind_edit_mode, suggestedWhen = outsideEditMode),
		) {
			editorMode?.toggleEdit()
		},
		Command(
			"mode.togglePose",
			title = Res.string.cmd_mode_toggle_pose,
			availability = hasMode,
		) {
			editorMode?.togglePose()
		},
		// Explicit mode setters for the viewport header dropdown and palette; setMode no-ops when unchanged.
		Command(
			"mode.object",
			title = Res.string.cmd_mode_object,
			availability = hasMode,
			group = CommandFamily.EditorMode,
			icon = LocalUmamoIcons.editorModeObject,
			state = modeState(EditorMode.Object),
		) {
			editorMode?.set(EditorMode.Object)
		},
		Command(
			"mode.edit",
			title = Res.string.cmd_mode_edit,
			availability = hasMode,
			group = CommandFamily.EditorMode,
			icon = LocalUmamoIcons.editorModeEdit,
			state = modeState(EditorMode.Edit),
		) {
			editorMode?.set(EditorMode.Edit)
		},
		Command(
			"mode.pose",
			title = Res.string.cmd_mode_pose,
			availability = hasMode,
			group = CommandFamily.EditorMode,
			icon = LocalUmamoIcons.editorModePose,
			state = modeState(EditorMode.Pose),
		) {
			editorMode?.set(EditorMode.Pose)
		},
	)
}