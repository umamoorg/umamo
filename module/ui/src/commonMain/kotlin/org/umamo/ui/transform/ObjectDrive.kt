package org.umamo.ui.transform

import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.transform.ModalTransformCapture
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.edit.transform.gestureAffine
import org.umamo.render.eval.BonePose
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.boneId
import org.umamo.runtime.model.deformerId
import org.umamo.runtime.model.isIdentityAffine

/** Degrees in one radian: 180 over pi. */
private const val DEGREES_PER_RADIAN = 57.29578f

/*
 * The drive over whole objects.  In Object mode: the drawables through the mesh drive (each one's world shape
 * inverted onto its rest arrays), and each warp and each bone moved as a whole by the gesture's affine about its
 * pivot group - every form it carries, its art following.  While bones are posed: each bone's pivot at the pose,
 * found from where the gesture's affine puts its head.  Shared by the modal transform and the operation strip's
 * rerun, so the two land the same.  Pure over its request, so the drive worker can run it off the UI thread.
 */

/** What a drive's bone moves land as. */
internal enum class BoneLanding {
	/** A pivot at the pose, which a Pose-mode gesture holds unkeyed: the document is untouched. */
	Pose,

	/** The whole bone in the model, every pivot it carries, which an Object-mode gesture commits. */
	Object,
}

/**
 * One bone's share of a drive: the bone as the gesture found it, and the frame's move of it.
 *
 * @property BonePose   pose        The bone at the pose the gesture captured it at: the session's pose for a posed bone, the
 *                                  default pose for one moved as an object.
 * @property FloatArray affine      The frame's world affine about the bone's pivot group, which places its head.
 * @property Float      turnDegrees How far the frame turns the bone, counter-clockwise as the viewport shows it.
 * @property Float      scaleFactor What the frame multiplies the bone's scale by.
 */
internal class BoneMove(
	val pose: BonePose,
	val affine: FloatArray,
	val turnDegrees: Float,
	val scaleFactor: Float,
) {
	/** Whether the move leaves the bone as it is: no distance, no turn, and no scale. */
	val changesNothing: Boolean get() = turnDegrees == 0f && scaleFactor == 1f && isIdentityAffine(affine)
}

/**
 * One whole-object drive's request.
 *
 * @property MeshDriveRequest            mesh        The drawables' share, as the mesh drive takes it.
 * @property Map<DeformerId, FloatArray> warpAffines Each moving warp's world affine for this frame.
 * @property Map<DeformerId, BoneMove>   boneMoves   Each moving bone's move for this frame.
 * @property BoneLanding                 boneLanding What the bone moves land as.
 */
internal class ObjectDriveRequest(
	val mesh: MeshDriveRequest,
	val warpAffines: Map<DeformerId, FloatArray>,
	val boneMoves: Map<DeformerId, BoneMove>,
	val boneLanding: BoneLanding,
)

/**
 * One whole-object drive's result.
 *
 * @property MeshDriveResult                    mesh           The drawables' new rest shapes and the folded model.
 * @property Map<DeformerId, Deformer.Warp>     landedWarps    Each moving warp moved as a whole.
 * @property Map<DeformerId, WarpLatticeForm>   previews       Each moving warp's grid lattice at the defaults, what the
 *                                                             renderer's pose preview shows of it.
 * @property Map<DeformerId, RotationPivotForm> bonePivots     Each moving bone's pivot as this frame draws it, what the
 *                                                             renderer's pose preview shows of it: for a posed bone its pivot at the pose, which a confirm holds pending, and
 *                                                             for a bone moved as an object its pivot at the defaults.
 * @property Map<DeformerId, Float>             boneBaseAngles Each bone moved as an object's base angle as it lands, which the
 *                                                             renderer's pose preview shows beside its pivot ([bonePreviewOf]); empty when the bones are posed.
 * @property Map<DeformerId, Deformer.Rotation> landedBones    Each bone moved as a whole; empty when the bones are posed.
 */
internal class ObjectDriveResult(
	val mesh: MeshDriveResult,
	val landedWarps: Map<DeformerId, Deformer.Warp>,
	val previews: Map<DeformerId, WarpLatticeForm>,
	val bonePivots: Map<DeformerId, RotationPivotForm> = emptyMap(),
	val boneBaseAngles: Map<DeformerId, Float> = emptyMap(),
	val landedBones: Map<DeformerId, Deformer.Rotation> = emptyMap(),
) {
	/** The model the drive lands as: the drawables folded in, and the warps and bones swapped for their moved forms. */
	val landed: PuppetModel get() = mesh.folded.withDeformersReplaced(landedWarps + landedBones)
}

/**
 * Each warp entry's world affine under [parameters]: the operator about the entry's pivot group (its own centroid
 * for Individual Origins, the shared anchor otherwise).
 *
 * @param ModalTransformCapture      transform  The capture.
 * @param MeshOperatorKind           operator   The operator.
 * @param TransformGestureParameters parameters The numbers to apply.
 * @return Map<DeformerId, FloatArray> The warps' affines, in capture order.
 */
internal fun warpAffinesOf(transform: ModalTransformCapture, operator: MeshOperatorKind, parameters: TransformGestureParameters): Map<DeformerId, FloatArray> {
	val affines = LinkedHashMap<DeformerId, FloatArray>()

	for (entry in transform.entries) {
		val deformerId = entry.owner.deformerId ?: continue
		val group = entry.groups.firstOrNull() ?: continue
		affines[deformerId] = gestureAffine(operator, parameters, group)
	}

	return affines
}

/**
 * Each bone entry's move under [parameters]: the operator about the entry's pivot group (the bone's own head for
 * Individual Origins, the shared anchor otherwise), with the turn and the scale the operator gives a bone itself.
 * A bone's scale is one number, so a Scale multiplies it by [TransformGestureParameters.uniformFactor].  The same for
 * a posed bone and for one moved as an object; what differs is how the move lands ([BoneLanding]).
 *
 * @param ModalTransformCapture      transform  The capture.
 * @param MeshOperatorKind           operator   The operator.
 * @param TransformGestureParameters parameters The numbers to apply.
 * @param Map<DeformerId, BonePose>  poseById   Each captured bone as the gesture found it.
 * @return Map<DeformerId, BoneMove> The bones' moves, in capture order.
 */
internal fun boneMovesOf(
	transform: ModalTransformCapture,
	operator: MeshOperatorKind,
	parameters: TransformGestureParameters,
	poseById: Map<DeformerId, BonePose>,
): Map<DeformerId, BoneMove> {
	val moves = LinkedHashMap<DeformerId, BoneMove>()
	val scaleFactor = if (operator == MeshOperatorKind.Scale) parameters.uniformFactor else 1f

	for (entry in transform.entries) {
		val boneId = entry.owner.boneId ?: continue
		val pose = poseById[boneId] ?: continue
		val group = entry.groups.firstOrNull() ?: continue
		val turnDegrees = if (operator == MeshOperatorKind.Rotate) parameters.rotationRadians * DEGREES_PER_RADIAN else 0f
		moves[boneId] = BoneMove(pose, gestureAffine(operator, parameters, group), turnDegrees, scaleFactor)
	}

	return moves
}

/**
 * The drive, the drawables one after another, then the warps, then the bones: what a confirm settles with and what
 * a strip rerun lands.
 *
 * @param ObjectDriveRequest request The request.
 * @return ObjectDriveResult The result.
 */
internal fun computeObjectDrive(request: ObjectDriveRequest): ObjectDriveResult = withDeformers(request, computeMeshDrive(request.mesh))

/**
 * The warps and the bones of [request] moved, beside the drawables' result ([withWarps], then the bones as the
 * request lands them).
 *
 * @param ObjectDriveRequest request The request.
 * @param MeshDriveResult    mesh    The drawables' result.
 * @return ObjectDriveResult The whole result.
 */
internal fun withDeformers(request: ObjectDriveRequest, mesh: MeshDriveResult): ObjectDriveResult {
	val moved = withWarps(request, mesh)

	if (request.boneMoves.isEmpty()) {
		return moved
	}

	val bonePivots = LinkedHashMap<DeformerId, RotationPivotForm>(request.boneMoves.size)
	val boneBaseAngles = LinkedHashMap<DeformerId, Float>()
	val landedBones = LinkedHashMap<DeformerId, Deformer.Rotation>()

	when (request.boneLanding) {
		BoneLanding.Pose -> {
			for ((boneId, move) in request.boneMoves) {
				val head = applyAffine(floatArrayOf(move.pose.headWorldX, move.pose.headWorldZ), move.affine)
				move.pose.posedAt(head[0], head[1], move.turnDegrees, move.scaleFactor)?.let { pivot -> bonePivots[boneId] = pivot }
			}
		}

		BoneLanding.Object -> {
			val base = request.mesh.baseModel
			val defaultValueOf = base.poseValueLookup(emptyMap())

			for ((boneId, move) in request.boneMoves) {
				val bone = base.deformerById[boneId] as? Deformer.Rotation ?: continue
				val landed = landedBone(bone, move) ?: continue
				landedBones[boneId] = landed

				bonePreviewOf(defaultValueOf, landed)?.let { preview ->
					bonePivots.putAll(preview.pivots)
					boneBaseAngles.putAll(preview.baseAngles)
				}
			}
		}
	}

	return ObjectDriveResult(moved.mesh, moved.landedWarps, moved.previews, bonePivots, boneBaseAngles, landedBones)
}

/**
 * Moves each warp of [request] as a whole over its base model, beside the drawables' result.
 *
 * @param ObjectDriveRequest request The request.
 * @param MeshDriveResult    mesh    The drawables' result.
 * @return ObjectDriveResult The whole result.
 */
private fun withWarps(request: ObjectDriveRequest, mesh: MeshDriveResult): ObjectDriveResult {
	if (request.warpAffines.isEmpty()) {
		return ObjectDriveResult(mesh, emptyMap(), emptyMap())
	}

	val base = request.mesh.baseModel
	val landedWarps = LinkedHashMap<DeformerId, Deformer.Warp>(request.warpAffines.size)
	val previews = LinkedHashMap<DeformerId, WarpLatticeForm>(request.warpAffines.size)

	for ((warpId, affine) in request.warpAffines) {
		val landed = landedWarp(base, warpId, affine) ?: continue
		landedWarps[warpId] = landed
		warpPreviewOf(base, landed)?.let { preview -> previews[warpId] = preview }
	}

	return ObjectDriveResult(mesh, landedWarps, previews)
}