package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.structure.commitBoneNames
import org.umamo.edit.structure.selectedBones
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.BonePoseResolver
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.Side
import org.umamo.runtime.model.originRelativeX
import org.umamo.runtime.model.sidedName
import kotlin.math.abs

/*
 * Naming bones for the side they rest on.  The side is read at the default pose, off the world's X = 0 line, with
 * +X the character's own left.
 */

/** How far from the X = 0 line, in world units, a point still counts as on it. */
internal const val SIDE_LINE_TOLERANCE = 0.5f

/**
 * The side of the X = 0 line a bone rests on: its head's, or its tail's when its head is on the line.
 *
 * @param PuppetModel model The model, for its world origin.
 * @param BonePose    bone  The bone at the default pose.
 * @return Side? The side, or null for a bone that rests on the line.
 */
internal fun boneSideOf(model: PuppetModel, bone: BonePose): Side? = sideOfX(model.originRelativeX(bone.headWorldX)) ?: sideOfX(model.originRelativeX(bone.tailWorldX))

/**
 * Which side of the X = 0 line an x is on.
 *
 * @param Float x The x, measured from the world origin.
 * @return Side? Left for +X, right for -X, or null within [SIDE_LINE_TOLERANCE] of the line.
 */
private fun sideOfX(x: Float): Side? =
	when {
		abs(x) <= SIDE_LINE_TOLERANCE -> null
		x > 0f -> Side.Left
		else -> Side.Right
	}

/**
 * Renames each selected bone for the side it rests on as one undo step ([sidedName]): a name that marks the other
 * side is flipped, and a name that marks none has ".L" or ".R" added.  A bone that rests on the line, or that the
 * default pose does not draw, keeps its name.  When no name changes, nothing is recorded and a notice near the cursor
 * says so.
 *
 * @return Boolean True when a step was recorded.
 */
internal fun EditorSession.autoNameSelectedBoneSides(): Boolean {
	val current = model.value
	val bones = selectedBones()
	val rest = BonePoseResolver(current, emptyMap(), boneIds = bones.map { bone -> bone.id })
	val names = bones.mapNotNull { bone -> rest.bone(bone.id)?.let { pose -> boneSideOf(current, pose) }?.let { side -> bone.id to sidedName(bone.name, side) } }.toMap()
	val recorded = commitBoneNames(names) { ids -> DeformerChange.AutoNameBoneSides(ids) }

	if (!recorded) {
		emitNotice("notice.bone.sidesAlreadyNamed", NoticePlacement.NearCursor)
	}

	return recorded
}