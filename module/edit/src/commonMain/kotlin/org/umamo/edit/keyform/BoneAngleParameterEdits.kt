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
 * Helpers for creating a bone's angle parameter, spanning [-BONE_ANGLE_PARAMETER_REACH, +BONE_ANGLE_PARAMETER_REACH]
 * degrees around the bone's rest angle.  The Cubism Editor keys its generated bone parameter in the opposite sign
 * (docs/format/CMO3.md, Parameters); both directions produce the same file structure.
 */

/** How many degrees a bone's angle parameter turns the bone to either side of its default. */
const val BONE_ANGLE_PARAMETER_REACH = 45f

/** What the id of a bone's angle parameter starts with, before the bone's own id. */
private const val BONE_ANGLE_PARAMETER_ID_BASE = "ParamAngle"

/**
 * Adds a symmetric angle parameter for bone [boneId] and keys the bone's pivot grid at its min, default, and max.
 *
 * @param DeformerId       boneId  The target rotation deformer (bone).
 * @param Set<ParameterId> claimed Reserved parameter ids to skip when generating the new id.
 * @return Pair<PuppetModel, ParameterId>? The updated model and new parameter id, or null if the bone is missing,
 *                                         lacks a pivot grid, or has a sparse grid that rejects a new axis.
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
 * Adds angle parameters to [boneIds] as one undo step, emitting a notice if any bone is skipped.
 *
 * @param List<DeformerId> boneIds The bones to key.
 * @return List<ParameterId> The created parameter ids, in order.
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
 * Returns the selected bones eligible for Add Angle Parameter, in model order (empty outside Object mode, where
 * keying would overwrite an unkeyed pose grid).
 *
 * @return List<DeformerId> The eligible bone ids.
 */
fun EditorSession.angleParameterBones(): List<DeformerId> {
	if (mode.value != EditorMode.Object) {
		return emptyList()
	}

	val targets = selection.value.targets

	return model.value.deformers.filter { deformer -> deformer is Deformer.Rotation && SelectionTarget.Deformer(deformer.id) in targets }.map { deformer -> deformer.id }
}