package org.umamo.runtime.eval

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.math.hypot
import kotlin.math.min

/*
 * A bone's length, and the tail it puts.  A bone is a rotation deformer: its head is the pivot its keyforms hold, and
 * its tail is its length along its own axis, in its own space.  The axis is the one the official editor draws a
 * rotation deformer's handle along, straight up the canvas at an angle of zero, which is where a skinned chain's next
 * joint sits (measured over the corpus by BoneHandleProbeTest).  Every reader of the axis goes through boneTailLocal,
 * so the convention has one home.
 */

/** The share of the canvas's shorter side a bone gets as its length when it has no one child bone to reach. */
const val DEFAULT_BONE_LENGTH_CANVAS_SHARE: Float = 0.1f

/**
 * Where a bone of [length] has its tail, in the bone's own space: straight along its axis from the pivot at the
 * origin.  That space's y grows down the canvas, so the axis is its negative y.
 *
 * @param Float length The bone's length.
 * @return FloatArray The tail as [x, y].
 */
fun boneTailLocal(length: Float): FloatArray = floatArrayOf(0f, -length)

/**
 * The length a bone gets when its source stored none: the distance to its child bone's pivot when it has exactly one
 * child bone, so a chain reads as a chain, and otherwise [DEFAULT_BONE_LENGTH_CANVAS_SHARE] of the canvas's shorter
 * side, so a lone bone shows on a canvas of any size.
 *
 * @param DeformerId boneId The bone.
 * @return Float The length, in the bone's own space.
 */
fun PuppetModel.defaultBoneLengthOf(boneId: DeformerId): Float = defaultBoneLength(childBoneReachOf(deformers.filter { deformer -> deformer.parent == boneId }, defaultValueLookup()))

/**
 * This model with every bone at the length [defaultBoneLengthOf] gives it: what an import from a source that stores
 * no bone length runs once, over the model it assembled.
 *
 * @return PuppetModel The model, or this one when it holds no bone.
 */
fun PuppetModel.withDefaultBoneLengths(): PuppetModel {
	if (deformers.none { deformer -> deformer is Deformer.Rotation }) {
		return this
	}

	val childrenByParent = deformers.groupBy { deformer -> deformer.parent }
	val defaultOf = defaultValueLookup()

	return copy(
		deformers =
			deformers.map { deformer ->
				when (deformer) {
					is Deformer.Rotation -> deformer.copy(length = defaultBoneLength(childBoneReachOf(childrenByParent[deformer.id].orEmpty(), defaultOf)))
					is Deformer.Warp -> deformer
				}
			},
	)
}

/**
 * How far a bone's one child bone sits from the bone's pivot at rest, in the bone's own space: the child's pivot is
 * stored in that space, so the distance is the length of its origin at the cell nearest the defaults.
 *
 * @param List<Deformer> children  The bone's child deformers.
 * @param Function       defaultOf The default value per parameter id.
 * @return Float? The distance, or null when the bone has no child bone, has several, or its one child bone is
 *   unkeyed or sits on the pivot.
 */
private fun childBoneReachOf(children: List<Deformer>, defaultOf: (ParameterId) -> Float): Float? {
	val childBone = children.filterIsInstance<Deformer.Rotation>().singleOrNull() ?: return null
	val restForm = childBone.geometryGrid?.let { grid -> referenceCellOf(grid, defaultOf) }?.form ?: return null

	return hypot(restForm.originX, restForm.originY).takeIf { reach -> reach > 0f }
}

/**
 * The no-length rule's answer: [childBoneReach] when the bone has one, else the canvas share.
 *
 * @param Float? childBoneReach The distance to the bone's one child bone, or null.
 * @return Float The length.
 */
private fun PuppetModel.defaultBoneLength(childBoneReach: Float?): Float = childBoneReach ?: (DEFAULT_BONE_LENGTH_CANVAS_SHARE * min(canvasWidth, canvasHeight))