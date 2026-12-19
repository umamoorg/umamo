package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.keyform.addBoneAngleParameters
import org.umamo.edit.keyform.angleParameterBones
import org.umamo.edit.structure.flipSelectedBoneNames
import org.umamo.edit.structure.selectedBones
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.autoNameSelectedBoneSides

/**
 * The bone commands: Add Angle Parameter, which gives each selected bone a parameter of its own that turns it, and the
 * Bone Names family, which flips the left or right in each selected bone's name or names each for the side it rests
 * on.
 *
 * @param EditorSession? editorSession The open document's session, or null (the command then no-ops).
 * @return List<Command> The commands to register.
 */
internal fun boneCommands(editorSession: EditorSession?): List<Command> =
	commandTable(
		CommandTable.Bone,
		Command(
			"bone.addAngleParameter",
			title = Res.string.cmd_bone_add_angle_parameter,
			availability = CommandAvailability { editorSession?.angleParameterBones()?.isNotEmpty() == true },
		) {
			editorSession?.let { session -> session.addBoneAngleParameters(session.angleParameterBones()) }
		},
		// A rename is the model's alone, so both run in any mode on whichever bones the object selection holds.
		Command(
			"bone.flipNames",
			title = Res.string.cmd_bone_flip_names,
			availability = CommandAvailability { editorSession?.selectedBones()?.isNotEmpty() == true },
			group = CommandFamily.BoneNames,
			groupLabel = Res.string.cmd_bone_flip_names_row,
		) {
			editorSession?.flipSelectedBoneNames()
		},
		Command(
			"bone.autoNameSides",
			title = Res.string.cmd_bone_auto_name_sides,
			availability = CommandAvailability { editorSession?.selectedBones()?.isNotEmpty() == true },
			group = CommandFamily.BoneNames,
			groupLabel = Res.string.cmd_bone_auto_name_sides_row,
		) {
			editorSession?.autoNameSelectedBoneSides()
		},
	)