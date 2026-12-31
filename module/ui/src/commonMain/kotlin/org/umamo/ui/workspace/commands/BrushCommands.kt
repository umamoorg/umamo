package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.PieMenuKind
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.transform.toggleBrush
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandState
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.falloffIcon
import org.umamo.ui.viewport.falloffLabelResource
import org.umamo.ui.workspace.SpaceScope

/** Localized palette titles for each brush falloff curve. */
private val BRUSH_FALLOFF_TITLES: Map<ProportionalFalloff, StringResource> =
	mapOf(
		ProportionalFalloff.Smooth to Res.string.cmd_brush_falloff_smooth,
		ProportionalFalloff.Sphere to Res.string.cmd_brush_falloff_sphere,
		ProportionalFalloff.Root to Res.string.cmd_brush_falloff_root,
		ProportionalFalloff.InverseSquare to Res.string.cmd_brush_falloff_inverse_square,
		ProportionalFalloff.Sharp to Res.string.cmd_brush_falloff_sharp,
		ProportionalFalloff.Linear to Res.string.cmd_brush_falloff_linear,
		ProportionalFalloff.Constant to Res.string.cmd_brush_falloff_constant,
		ProportionalFalloff.Random to Res.string.cmd_brush_falloff_random,
	)

/**
 * Registers commands for toggling brushes and choosing the armed brush's falloff curve.
 *
 * @param EditorSession?      editorSession Open document's session, or null (commands then no-op).
 * @param CommandRouting      routing       Resolves the target viewport at dispatch time.
 * @param BrushSettingsStore  brushSettings Application brush settings for the last-used brush and per-brush falloff.
 * @param SessionAvailability availability  Shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun brushCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
	brushSettings: BrushSettingsStore,
	availability: SessionAvailability,
): List<Command> {
	val falloffs =
		ProportionalFalloff.entries.map { falloff ->
			Command(
				"brush.falloff.${falloff.choiceKey}",
				title = BRUSH_FALLOFF_TITLES.getValue(falloff),
				availability = availability.brushArmed,
				spaces = SpaceScope.Viewport2D,
				group = CommandFamily.BrushFalloff,
				groupLabel = falloffLabelResource(falloff),
				icon = falloffIcon(falloff),
				state = CommandState { editorSession?.armedBrush?.value?.let { armed -> brushSettings[armed.brush].falloff } == falloff },
			) {
				editorSession?.armedBrush?.value?.let { armed -> brushSettings.update(armed.brush) { settings -> settings.copy(falloff = falloff) } }
			}
		}

	return commandTable(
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
			// A brush arms in the hovered viewport, so open the pie menu only when a viewport is under the pointer.
			if (routing.viewportArea() != null) {
				editorSession?.openPieMenu(PieMenuKind.Brush)
			}
		},
		// Shared by the toolbar buttons and pie menu: highlighted while armed, and disarms when run again in the
		// same viewport.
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
		*falloffs.toTypedArray(),
	)
}