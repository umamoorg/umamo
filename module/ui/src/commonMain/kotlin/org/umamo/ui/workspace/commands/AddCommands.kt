package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.PieMenuKind
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.transform.canCreateWarp
import org.umamo.ui.transform.createBoneAdjustable
import org.umamo.ui.transform.createWarpAdjustable

/**
 * The Add family, Object mode's way to make a deformer over the selection: Add opens its pie, Create Bone makes a bone
 * that carries the selection from where it rests, and Create Warp Deformer wraps the selection in a new warp.
 *
 * @param EditorSession? editorSession The open document's session, or null (every command then no-ops).
 * @param CommandRouting routing The hovered-area resolver, read at dispatch.
 * @param SessionAvailability availability The shared document-scoped availability tiers.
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
			"deformer.createBone",
			title = Res.string.cmd_deformer_create_bone,
			availability = availability.inObjectMode,
			group = CommandFamily.Add,
			groupLabel = Res.string.owner_kind_rotation_deformer,
			icon = LocalUmamoIcons.bone,
		) {
			editorSession?.createBoneAdjustable(routing.operationStripArea())
			editorSession?.closePieMenu()
		},
		Command(
			"deformer.createWarp",
			title = Res.string.cmd_deformer_create_warp,
			availability = CommandAvailability { editorSession?.canCreateWarp() == true },
			group = CommandFamily.Add,
			groupLabel = Res.string.owner_kind_warp_deformer,
			icon = LocalUmamoIcons.warpDeformer,
		) {
			editorSession?.createWarpAdjustable(routing.operationStripArea())
			editorSession?.closePieMenu()
		},
	)