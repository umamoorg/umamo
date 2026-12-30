package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.PieMenuKind
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandArgumentAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.transform.canCreateWarp
import org.umamo.ui.transform.createBoneAdjustable
import org.umamo.ui.transform.createWarpAdjustable

/**
 * Registers the Add family commands for creating deformers over the Object-mode selection, or over the objects a
 * command is run with (the Outliner's row menu).
 *
 * @param EditorSession?      editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting      routing       The hovered-area resolver, read at dispatch.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun addCommands(
	editorSession: EditorSession?,
	routing: CommandRouting,
	availability: SessionAvailability,
): List<Command> =
	commandTable(
		CommandTable.Add,
		Command(
			"object.add",
			title = Res.string.cmd_object_add,
			availability = availability.inObjectMode,
		) {
			editorSession?.openPieMenu(PieMenuKind.Add)
		},
		// Each creation is a model edit that needs no area to run; the area it takes is where its operation settings
		// strip shows, since the pie or the palette may have been opened over a panel.
		Command(
			"deformer.addBone",
			title = Res.string.cmd_deformer_add_bone,
			availability = availability.inObjectMode,
			group = CommandFamily.Add,
			groupLabel = Res.string.owner_kind_rotation_deformer,
			icon = LocalUmamoIcons.bone,
		) { argument ->
			editorSession?.let { session -> session.createBoneAdjustable(routing.operationStripArea(), selectionFor(argument, session)) }
			editorSession?.closePieMenu()
		},
		Command(
			"deformer.addWarp",
			title = Res.string.cmd_deformer_add_warp,
			availability = availability.inObjectMode,
			availableFor = CommandArgumentAvailability { argument -> editorSession?.let { session -> session.canCreateWarp(selectionFor(argument, session)) } == true },
			group = CommandFamily.Add,
			groupLabel = Res.string.owner_kind_warp_deformer,
			icon = LocalUmamoIcons.warpDeformer,
		) { argument ->
			editorSession?.let { session -> session.createWarpAdjustable(routing.operationStripArea(), selectionFor(argument, session)) }
			editorSession?.closePieMenu()
		},
	)