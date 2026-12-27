package org.umamo.edit.keyform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.parameter.freshParameterId
import org.umamo.edit.parameter.withParameterCreated
import org.umamo.runtime.keyform.withAxisSeeded
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm

/*
 * A bone's angle parameter: a parameter made for one bone, whose slider turns it.  The parameter runs the same number
 * of degrees to either side of 0, and the bone is keyed at its two ends and its default with its stored angle offset
 * by the key's own value, so the parameter reads in degrees, a positive value raises the angle the bone's Angle row
 * shows, and its default is the bone as it was.  The Cubism Editor keys the parameter it makes with a bone the other
 * way, a positive value lowering the stored angle (docs/format/CMO3.md, Parameters); either direction is the same
 * shape in the file.
 */

/** How many degrees a bone's angle parameter turns the bone to either side of its default. */
const val BONE_ANGLE_PARAMETER_REACH = 45f

/** What the id of a bone's angle parameter starts with, before the bone's own id. */
private const val BONE_ANGLE_PARAMETER_ID_BASE = "ParamAngle"

/**
 * This model with an angle parameter made for bone [boneId] and the bone keyed on it: a new parameter named after the
 * bone, running [BONE_ANGLE_PARAMETER_REACH] degrees to either side of 0 and listed last in the parameter tree, and a
 * new axis on the bone's pivot grid keyed at the parameter's minimum, default, and maximum.  Every key the bone
 * already has is kept at the default, and turned by the key's value at the two ends, so the stored angle rises with
 * the parameter and the bone rests as it did.
 *
 * @param DeformerId       boneId  The bone.
 * @param Set<ParameterId> claimed Ids no parameter holds now that are still spoken for, which the new id passes over.
 * @return Pair<PuppetModel, ParameterId>? The edited model and the new parameter's id, or null when the model holds
 *   no such bone, the bone has no pivot grid, or its grid is sparse and takes no new axis.
 */
fun PuppetModel.withBoneAngleParameter(boneId: DeformerId, claimed: Set<ParameterId> = emptySet()): Pair<PuppetModel, ParameterId>? {
	val bone = deformerById[boneId] as? Deformer.Rotation ?: return null
	val grid = bone.geometryGrid ?: return null
	// The bone's id gives its letters and digits alone, so a copy's number joins on with no "_" (ParamAngleBone001).
	val parameterId = freshParameterId(claimed, BONE_ANGLE_PARAMETER_ID_BASE + boneId.raw.filter { character -> character.isLetterOrDigit() })
	val withParameter = withParameterCreated(parameterId, bone.name, reach = BONE_ANGLE_PARAMETER_REACH, atEnd = true)
	val parameter = withParameter.parameters.last()
	val seeded = grid.withAxisSeeded(parameter, grid.cells.first().form) ?: return null
	val angleAxis = seeded.axes.lastIndex
	val keys = seeded.axes[angleAxis].keys
	val keyed =
		KeyformGrid(
			seeded.axes,
			seeded.cells.map { cell ->
				val key = keys[cell.coordinate[angleAxis]]

				if (key == parameter.default) {
					cell
				} else {
					KeyformCell(cell.coordinate, RotationPivotForm(cell.form.originX, cell.form.originY, cell.form.angle + key, cell.form.scale))
				}
			},
		)

	return withParameter.copy(deformers = withParameter.deformers.map { deformer -> if (deformer.id == boneId) bone.copy(geometryGrid = keyed) else deformer }) to parameterId
}

/**
 * Gives each bone of [boneIds] an angle parameter ([withBoneAngleParameter]) as one undo step, in the order given.  A
 * bone that cannot take one - the model holds no such bone, or it has no pivot grid - is skipped, with a notice near
 * the cursor saying how many were, and with none that can nothing is recorded.
 *
 * @param List<DeformerId> boneIds The bones.
 * @return List<ParameterId> The new parameters' ids, in the order of the bones that took one.
 */
fun EditorSession.addBoneAngleParameters(boneIds: List<DeformerId>): List<ParameterId> {
	// An id that holds a control pick or a controller slot is spoken for, as it is for a parameter created from the
	// Parameters area.
	val claimed = claimedParameterIds
	var edited = model.value
	val created = ArrayList<ParameterId>()
	val keyedBones = ArrayList<DeformerId>()

	for (boneId in boneIds) {
		val (withParameter, parameterId) = edited.withBoneAngleParameter(boneId, claimed) ?: continue
		edited = withParameter
		created.add(parameterId)
		keyedBones.add(boneId)
	}

	if (created.size < boneIds.size) {
		emitNotice("notice.bone.angleParameterSkipped", NoticePlacement.NearCursor, arguments = listOf((boneIds.size - created.size).toString()))
	}

	if (created.isEmpty()) {
		return emptyList()
	}

	mutate(ParameterChange.CreateBoneAngles(created, keyedBones)) { edited }

	return created
}

/**
 * The selected bones Add Angle Parameter acts on, in model order: none outside Object mode, where the new keys would
 * replace the grid an unkeyed pose is held over.
 *
 * @return List<DeformerId> The bones.
 */
fun EditorSession.angleParameterBones(): List<DeformerId> {
	if (mode.value != EditorMode.Object) {
		return emptyList()
	}

	val targets = selection.value.targets

	return model.value.deformers.filter { deformer -> deformer is Deformer.Rotation && SelectionTarget.Deformer(deformer.id) in targets }.map { deformer -> deformer.id }
}