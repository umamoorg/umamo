package org.umamo.ui.workspace.commands

import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.PieMenuKind
import org.umamo.edit.transform.toggleBrush
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandState
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.workspace.SpaceScope

/**
 * The commands that arm the brushes and put them down.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting      routing       Resolves which viewport the pointer means at dispatch time.
 * @param BrushSettingsStore  brushSettings The application's brush settings, for the brush used last.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun brushCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
	brushSettings: BrushSettingsStore,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
		CommandTable.Brush,
		Command(
			"brush.last",
			title = Res.string.cmd_brush_last,
			availability = availability.takesBrush,
			spaces = SpaceScope.Viewport2D,
			// Pose mode over a lattice already fills the status bar.
			hint = CommandHint(Res.string.status_bind_brush, suggestedWhen = availability.inEditMode),
		) {
			routing.viewportArea()?.let { areaId ->
				editorSession?.toggleBrush(editorSession.armedBrush.value?.brush ?: brushSettings.lastBrush, areaId)
			}
		},
		Command(
			"brush.pie",
			title = Res.string.cmd_brush_pie,
			availability = availability.takesBrush,
			spaces = SpaceScope.Viewport2D,
		) {
			// A brush is armed in the viewport under the pointer, so the pie opens only where its choices can be.
			if (routing.viewportArea() != null) {
				editorSession?.openPieMenu(PieMenuKind.Brush)
			}
		},
		// The toolbar's brush buttons and the pie's choices: each is lit while it is armed, and puts the brush down when
		// run again where it is armed.
		Command(
			"brush.grab",
			title = Res.string.cmd_brush_grab,
			availability = availability.takesBrush,
			spaces = SpaceScope.Viewport2D,
			group = CommandFamily.Brush,
			icon = LocalUmamoIcons.toolGrabBrush,
			state = CommandState { editorSession?.armedBrush?.value?.brush == BrushKind.Grab },
		) {
			routing.viewportArea()?.let { areaId -> editorSession?.toggleBrush(BrushKind.Grab, areaId) }
		},
	)