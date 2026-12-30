package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandSection
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.workspace.operationstrip.OperationStripState

/**
 * Document-scoped undo, redo, and Adjust Last Operation commands.
 *
 * @param EditorSession?      editorSession  The open document's session, or null (the commands then no-op).
 * @param SessionAvailability availability   The shared document-scoped availability tiers.
 * @param OperationStripState operationStrip The window's strip state the adjust command opens.
 * @return List<Command> The commands to register.
 */
internal fun historyCommands(
	editorSession: EditorSession?,
	availability: SessionAvailability,
	operationStrip: OperationStripState,
): List<Command> =
	commandTable(
		CommandTable.History,
		Command(
			"edit.undo",
			title = Res.string.cmd_undo,
			availability = availability.canUndo,
			group = CommandSection.EditHistory,
			groupLabel = Res.string.menu_undo,
		) {
			editorSession?.undo()
		},
		Command(
			"edit.redo",
			title = Res.string.cmd_redo,
			availability = availability.canRedo,
			group = CommandSection.EditHistory,
			groupLabel = Res.string.menu_redo,
		) {
			editorSession?.redo()
		},
		Command(
			"edit.adjustLastOperation",
			title = Res.string.cmd_adjust_last_operation,
			availability = availability.hasAdjustableOperation,
		) {
			operationStrip.expanded = !operationStrip.expanded
		},
	)