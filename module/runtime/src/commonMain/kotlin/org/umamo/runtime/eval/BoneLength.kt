package org.umamo.runtime.eval

import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/*
 * A bone's length, and the tail it puts.  A bone is a rotation deformer: its head is the pivot its keyforms hold, and
 * its tail is its length along its own axis, in its own space.  The axis is the one the official editor draws a
 * rotation deformer's handle along, straight up the canvas at an angle of zero, which is where a skinned chain's next
 * joint sits (measured over the corpus by BoneHandleProbeTest).  Every reader of the axis goes through boneTailLocal,
 * so the convention has one home.
 *
 * The length is in the bone's own space, so the canvas shows it times the scale the bone stands at.  A length measured
 * on the canvas, as the official editor's handle is, becomes a bone's own through the scale it stands at with every
 * parameter at its default, and goes back the same way.
 */

/** The share of the canvas's shorter side a bone gets as its length when it has no one child bone to reach. */
const val DEFAULT_BONE_LENGTH_CANVAS_SHARE: Float = 0.1f

/** The rest scale under which a bone shows no length on the canvas to measure by, and its length is left as it is. */
private const val SMALLEST_MEASURED_REST_SCALE: Double = 1e-6

/**
 * Where a bone of [length] has its tail, in the bone's own space: straight along its axis from the pivot at the
 * origin.  That space's y grows down the canvas, so the axis is its negative y.
 *
 * @param Float length The bone's length.
 * @return FloatArray The tail as [x, y].
 */
fun boneTailLocal(length: Float): FloatArray = floatArrayOf(0f, -length)

/**
 * How long a bone shows on the canvas at rest when nothing gives it a length and it has no one child bone to reach:
 * [DEFAULT_BONE_LENGTH_CANVAS_SHARE] of the canvas's shorter side, so a lone bone shows on a canvas of any size.
 *
 * @return Float The length on the canvas; zero for a canvas with no size.
 */
fun PuppetModel.loneBoneLengthOnCanvas(): Float = DEFAULT_BONE_LENGTH_CANVAS_SHARE * min(canvasWidth, canvasHeight)

/**
 * This model with every bone at the length it gets when its source stored none: the distance to its child bone's pivot
 * when it has exactly one child bone, so a chain reads as a chain, and otherwise [loneBoneLengthOnCanvas].  An import
 * from a source that stores no bone length runs it once, over the model it assembled.
 *
 * @return PuppetModel The model, or this one when it holds no bone.
 */
fun PuppetModel.withDefaultBoneLengths(): PuppetModel {
	val childrenByParent = deformers.groupBy { deformer -> deformer.parent }
	val defaultOf = defaultValueLookup()
	val loneLength = loneBoneLengthOnCanvas()

	return withEachBoneLength { bone, restScale -> childBoneReachOf(childrenByParent[bone.id].orEmpty(), defaultOf) ?: (loneLength / restScale).toFloat() }
}

/**
 * This model with every bone's length, held so far as the length the canvas shows at rest, turned into the bone's own
 * space: what an import from a source that stores a handle's length on the canvas runs once, over the model it
 * assembled.  [boneLengthsOnCanvas] is the way back.
 *
 * @return PuppetModel The model, or this one when it holds no bone.
 */
fun PuppetModel.withBoneLengthsFromCanvas(): PuppetModel = withEachBoneLength { bone, restScale -> (bone.length / restScale).toFloat() }

/**
 * How long each bone shows on the canvas at rest: its length times the scale it stands at there.
 *
 * @return Map<DeformerId, Float> The length on the canvas, by bone.
 */
fun PuppetModel.boneLengthsOnCanvas(): Map<DeformerId, Float> {
	val restScaleOf = boneRestScaleLookup()

	return deformers.filterIsInstance<Deformer.Rotation>().associate { bone -> bone.id to (bone.length * restScaleOf(bone.id)).toFloat() }
}

/**
 * This model with every bone's length replaced.
 *
 * @param Function lengthOf The new length of a bone, given the bone and the scale it stands at on the canvas at rest.
 * @return PuppetModel The model, or this one when it holds no bone.
 */
private fun PuppetModel.withEachBoneLength(lengthOf: (Deformer.Rotation, Double) -> Float): PuppetModel {
	if (deformers.none { deformer -> deformer is Deformer.Rotation }) {
		return this
	}

	val restScaleOf = boneRestScaleLookup()

	return copy(
		deformers =
			deformers.map { deformer ->
				when (deformer) {
					is Deformer.Rotation -> deformer.copy(length = lengthOf(deformer, restScaleOf(deformer.id)))
					is Deformer.Warp -> deformer
				}
			},
	)
}

/**
 * The scale each bone stands at on the canvas with every parameter at its default: the scale its keyforms blend to
 * there, times that of every bone above it.  A warp passes on the scale it stands under and adds none of its own.
 *
 * It is never zero, so it can be divided by: a bone at no scale to speak of ([SMALLEST_MEASURED_REST_SCALE]) counts as
 * one at 1, as does one the defaults do not draw.
 *
 * @return Function The scale by bone, always above zero.
 * @note A blend shape that adds to the scale at its parameter's default is not counted.
 */
private fun PuppetModel.boneRestScaleLookup(): (DeformerId) -> Double {
	val defaultOf = defaultValueLookup()
	val ownScaleById =
		deformers.filterIsInstance<Deformer.Rotation>().associate { bone -> bone.id to (rotationFormAt(bone.geometryGrid, defaultOf)?.scale ?: 1f).toDouble() }

	return { boneId ->
		val restScale = deformerChain(boneId).fold(1.0) { product, deformer -> product * (ownScaleById[deformer.id] ?: 1.0) }

		// A negative scale turns the bone around its head and leaves its length what the scale's size makes it.
		abs(restScale).takeIf { size -> size >= SMALLEST_MEASURED_REST_SCALE && size.isFinite() } ?: 1.0
	}
}

/**
 * How far a bone's one child bone sits from the bone's pivot at rest, in the bone's own space: the child's pivot is
 * stored in that space, so the distance is the length of its origin at the cell nearest the defaults.
 *
 * @param List<Deformer> children  The bone's child deformers.
 * @param Function       defaultOf The default value per parameter id.
 * @return Float? The distance, or null when the bone has no child bone, has several, or its one child bone is
 *                unkeyed or sits on the pivot.
 */
private fun childBoneReachOf(children: List<Deformer>, defaultOf: (ParameterId) -> Float): Float? {
	val childBone = children.filterIsInstance<Deformer.Rotation>().singleOrNull() ?: return null
	val restForm = childBone.geometryGrid?.let { grid -> referenceCellOf(grid, defaultOf) }?.form ?: return null

	return hypot(restForm.originX, restForm.originY).takeIf { reach -> reach > 0f }
}