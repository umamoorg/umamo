package org.umamo.ui.workspace.commands

import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.transform.toggleBrush
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandState
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.workspace.SpaceScope

/**
 * The commands that arm the brushes and put them down.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting      routing       Resolves which viewport the pointer means at dispatch time.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun brushCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
		CommandTable.Brush,
		Command(
			"brush.grab",
			title = Res.string.cmd_brush_grab,
			availability = availability.takesBrush,
			spaces = SpaceScope.Viewport2D,
			state = CommandState { editorSession?.armedBrush?.value?.brush == BrushKind.Grab },
		) {
			routing.viewportArea()?.let { areaId -> editorSession?.toggleBrush(BrushKind.Grab, areaId) }
		},
	)