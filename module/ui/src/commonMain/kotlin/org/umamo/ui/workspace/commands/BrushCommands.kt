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

/** The localized palette title for each of a brush's falloff curves. */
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
 * The commands that arm the brushes, put them down, and pick the armed one's falloff.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting      routing       Resolves which viewport the pointer means at dispatch time.
 * @param BrushSettingsStore  brushSettings The application's brush settings, for the brush used last and each brush's falloff.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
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
		*falloffs.toTypedArray(),
	)
}