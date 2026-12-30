package org.umamo.ui.workspace.commands

import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*

/**
 * Commands that generate meshes from art (Generate Mesh from Art, Generate Quad Mesh).  Nullable handlers
 * are resolved at dispatch time behind the availability gate.
 *
 * @param SessionAvailability availability The shared document-scoped availability tiers.
 * @param CommandRouting      routing      The hovered-area resolver, read at dispatch.
 * @param Function?           generate     Runs Generate Mesh from Art over the given strip area, or null when the shell has none to offer.
 * @param Function?           generateQuad Runs Generate Quad Mesh over the given strip area, or null when the shell has none to offer.
 * @return List<Command> The commands to register.
 */
internal fun meshGenerationCommands(
	availability: SessionAvailability,
	routing: CommandRouting,
	generate: ((String?) -> Unit)?,
	generateQuad: ((String?) -> Unit)?,
): List<Command> =
	commandTable(
		CommandTable.MeshGeneration,
		Command(
			"mesh.generateFromArt",
			title = Res.string.cmd_mesh_generate_from_art,
			availability = availability.canGenerateMeshFromArt,
		) {
			generate?.invoke(routing.operationStripArea())
		},
		Command(
			"mesh.generateQuad",
			title = Res.string.cmd_mesh_generate_quad,
			availability = availability.canGenerateMeshFromArt,
		) {
			generateQuad?.invoke(routing.operationStripArea())
		},
	)