package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.keyform.addBoneAngleParameters
import org.umamo.edit.keyform.angleParameterBones
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*

/**
 * The bone commands: Add Angle Parameter, which gives each selected bone a parameter of its own that turns it.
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
	)