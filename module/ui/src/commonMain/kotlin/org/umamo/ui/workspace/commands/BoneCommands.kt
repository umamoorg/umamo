package org.umamo.ui.workspace.commands

import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.TopologyEdit
import org.umamo.edit.keyform.addBoneAngleParameters
import org.umamo.edit.keyform.angleParameterBones
import org.umamo.edit.structure.flipSelectedBoneNames
import org.umamo.edit.structure.selectedBones
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.ui.action.Command
import org.umamo.ui.action.CommandAvailability
import org.umamo.ui.action.CommandFamily
import org.umamo.ui.action.CommandHint
import org.umamo.ui.action.CommandTable
import org.umamo.ui.resources.*
import org.umamo.ui.transform.autoNameSelectedBoneSides
import org.umamo.ui.workspace.SpaceScope

/**
 * The bone commands: Add Angle Parameter, which gives each selected bone a parameter of its own that turns it, the
 * Bone Names family, which flips the left or right in each selected bone's name or names each for the side it rests
 * on, and the two that begin a drag of a bone's envelope in the viewport under the pointer.
 *
 * @param EditorSession?      editorSession The open document's session, or null (the command then no-ops).
 * @param CommandRouting      routing       Resolves which area the pointer means at dispatch time.
 * @param SessionAvailability availability  The shared document-scoped availability tiers.
 * @return List<Command> The commands to register.
 */
internal fun boneCommands(editorSession: EditorSession?, routing: CommandRouting, availability: SessionAvailability): List<Command> =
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
		Command(
			"bone.envelopeRadius",
			title = Res.string.cmd_bone_envelope_radius,
			availability = availability.editAllows(TopologyEdit.ScaleEnvelope),
			spaces = SpaceScope.Viewport2D,
			hint = CommandHint(Res.string.status_bind_envelope_radius),
		) {
			routing.viewportArea()?.let { areaId -> editorSession?.beginMeshOperator(MeshOperatorKind.EnvelopeRadius, areaId) }
		},
		Command(
			"bone.envelopeFalloff",
			title = Res.string.cmd_bone_envelope_falloff,
			availability = availability.editAllows(TopologyEdit.ScaleEnvelope),
			spaces = SpaceScope.Viewport2D,
			hint = CommandHint(Res.string.status_bind_envelope_falloff),
		) {
			routing.viewportArea()?.let { areaId -> editorSession?.beginMeshOperator(MeshOperatorKind.EnvelopeFalloff, areaId) }
		},
	)