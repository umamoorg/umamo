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
import org.umamo.ui.theme.UmamoIcon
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
 * @param CommandRouting      routing       Resolves the target viewport or UV editor at dispatch time.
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
				spaces = SpaceScope.WorkSurfaces,
				group = CommandFamily.BrushFalloff,
				groupLabel = falloffLabelResource(falloff),
				icon = falloffIcon(falloff),
				state = CommandState { editorSession?.armedBrush?.value?.let { armed -> brushSettings[armed.brush].falloff } == falloff },
			) {
				editorSession?.armedBrush?.value?.let { armed -> brushSettings.update(armed.brush) { settings -> settings.copy(falloff = falloff) } }
			}
		}

	/**
	 * Arms [brush] on [target], or disarms it if already armed there.
	 *
	 * @param BrushKind        brush  The brush.
	 * @param TransformTarget? target The viewport or UV editor, or null, which does nothing.
	 */
	fun toggle(brush: BrushKind, target: TransformTarget?) {
		if (target != null) {
			editorSession?.toggleBrush(brush, target.areaId, editsUvs = target is TransformTarget.Uv)
		}
	}

	/**
	 * Builds the command that arms [brush], shared by its toolbar button and the pie menu.  It is highlighted while the
	 * brush is armed, and disarms it when run again in the same area.
	 *
	 * @param String         commandId The command id.
	 * @param BrushKind      brush     The brush.
	 * @param StringResource title     The brush's name.
	 * @param UmamoIcon      icon      The brush's icon.
	 * @return Command The command.
	 */
	fun armingCommand(commandId: String, brush: BrushKind, title: StringResource, icon: UmamoIcon): Command =
		Command(
			commandId,
			title = title,
			availability = availability.takesBrush,
			availableFor = availability.brushesWorkThere,
			spaces = SpaceScope.WorkSurfaces,
			group = CommandFamily.Brush,
			icon = icon,
			stateFor = { argument -> editorSession?.armedBrush?.value?.let { armed -> armed.brush == brush && isActiveFor(argument, armed.areaId) } == true },
		) { argument ->
			toggle(brush, routing.aimedAt(argument).transformTarget())
		}

	return commandTable(
		CommandTable.Brush,
		Command(
			"brush.last",
			title = Res.string.cmd_brush_last,
			availability = availability.takesBrush,
			spaces = SpaceScope.WorkSurfaces,
			// Pose mode over a lattice already fills the status bar, and a lattice has no UVs to brush in a UV editor.
			hint =
				CommandHint(
					Res.string.status_bind_brush,
					suggestedWhen = availability.inEditMode,
					suggestedOver = { if (availability.takesUvBrush.isAvailable()) SpaceScope.WorkSurfaces else SpaceScope.Viewport2D },
				),
		) {
			toggle(editorSession?.armedBrush?.value?.brush ?: brushSettings.lastBrush, routing.transformTarget())
		},
		Command(
			"brush.pie",
			title = Res.string.cmd_brush_pie,
			availability = availability.takesBrush,
			spaces = SpaceScope.WorkSurfaces,
		) {
			// A brush arms in the hovered area, so open the pie menu only where one of its brushes would arm.
			val opens =
				when (routing.transformTarget()) {
					is TransformTarget.Viewport -> true
					is TransformTarget.Uv -> availability.takesUvBrush.isAvailable()
					null -> false
				}

			if (opens) {
				editorSession?.openPieMenu(PieMenuKind.Brush)
			}
		},
		armingCommand("brush.grab", BrushKind.Grab, Res.string.cmd_brush_grab, LocalUmamoIcons.toolGrabBrush),
		armingCommand("brush.push", BrushKind.Push, Res.string.cmd_brush_push, LocalUmamoIcons.toolPushBrush),
		armingCommand("brush.relax", BrushKind.Relax, Res.string.cmd_brush_relax, LocalUmamoIcons.toolRelaxBrush),
		armingCommand("brush.pinch", BrushKind.Pinch, Res.string.cmd_brush_pinch, LocalUmamoIcons.toolPinchBrush),
		*falloffs.toTypedArray(),
	)
}