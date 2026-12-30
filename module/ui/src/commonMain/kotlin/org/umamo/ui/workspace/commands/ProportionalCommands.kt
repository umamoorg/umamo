package org.umamo.ui.workspace.commands

import org.jetbrains.compose.resources.StringResource
import org.umamo.edit.EditorSession
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.choiceKey
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandState
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.viewport.falloffLabelResource

/** The localized palette title for each proportional-editing falloff curve. */
private val FALLOFF_TITLES: Map<ProportionalFalloff, StringResource> =
	mapOf(
		ProportionalFalloff.Smooth to Res.string.cmd_mesh_proportional_falloff_smooth,
		ProportionalFalloff.Sphere to Res.string.cmd_mesh_proportional_falloff_sphere,
		ProportionalFalloff.Root to Res.string.cmd_mesh_proportional_falloff_root,
		ProportionalFalloff.InverseSquare to Res.string.cmd_mesh_proportional_falloff_inverse_square,
		ProportionalFalloff.Sharp to Res.string.cmd_mesh_proportional_falloff_sharp,
		ProportionalFalloff.Linear to Res.string.cmd_mesh_proportional_falloff_linear,
		ProportionalFalloff.Constant to Res.string.cmd_mesh_proportional_falloff_constant,
		ProportionalFalloff.Random to Res.string.cmd_mesh_proportional_falloff_random,
	)

/**
 * Returns the glyph for a proportional-editing falloff curve.
 *
 * @param ProportionalFalloff falloff The falloff curve.
 * @return UmamoIcon The curve's glyph.
 */
private fun falloffIcon(falloff: ProportionalFalloff): UmamoIcon =
	when (falloff) {
		ProportionalFalloff.Smooth -> LocalUmamoIcons.falloffSmooth
		ProportionalFalloff.Sphere -> LocalUmamoIcons.falloffSphere
		ProportionalFalloff.Root -> LocalUmamoIcons.falloffRoot
		ProportionalFalloff.InverseSquare -> LocalUmamoIcons.falloffInverseSquare
		ProportionalFalloff.Sharp -> LocalUmamoIcons.falloffSharp
		ProportionalFalloff.Linear -> LocalUmamoIcons.falloffLinear
		ProportionalFalloff.Constant -> LocalUmamoIcons.falloffConstant
		ProportionalFalloff.Random -> LocalUmamoIcons.falloffRandom
	}

/**
 * Payload for mesh.proportional.connectedToggle to set the flag silently from inside the open panel,
 * avoiding a near-cursor notice under the panel.
 *
 * @property Boolean connectedOnly Whether influence spreads only along mesh edges.
 */
internal class ProportionalConnectedRequest(val connectedOnly: Boolean)

/**
 * Builds the proportional-editing commands for the enable toggle, Connected Only toggle, and falloff curve selectors.
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun proportionalCommands(editorSession: EditorSession?, availability: SessionAvailability): List<Command> {
	// Driven by ProportionalFalloff.entries so adding a curve requires a title in FALLOFF_TITLES.
	val falloffs =
		ProportionalFalloff.entries.map { falloff ->
			Command(
				"mesh.proportional.falloff.${falloff.choiceKey}",
				title = FALLOFF_TITLES.getValue(falloff),
				availability = availability.editingMeshesOrLattices,
				group = CommandFamily.ProportionalFalloff,
				groupLabel = falloffLabelResource(falloff),
				icon = falloffIcon(falloff),
				state = CommandState { editorSession?.proportionalSettings?.value?.falloff == falloff },
			) { editorSession?.setProportionalFalloff(falloff) }
		}

	return commandTable(
		CommandTable.Proportional,
		// Reflects whether proportional editing is active on the header chip.
		Command(
			"mesh.proportional.toggle",
			title = Res.string.cmd_mesh_proportional_toggle,
			availability = availability.editingMeshesOrLattices,
			icon = LocalUmamoIcons.proportionalOn,
			state = CommandState { editorSession?.proportionalEdit?.value != null },
		) {
			editorSession?.toggleProportionalEdit()
		},
		Command(
			"mesh.proportional.connectedToggle",
			title = Res.string.cmd_mesh_proportional_connected,
			availability = availability.editingMeshesOrLattices,
		) { argument ->
			if (argument is ProportionalConnectedRequest) {
				editorSession?.setProportionalConnected(argument.connectedOnly)
			} else {
				editorSession?.toggleProportionalConnected()
			}
		},
		*falloffs.toTypedArray(),
	)
}