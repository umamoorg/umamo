package org.umamo.ui.transform

import org.umamo.edit.ElementTopology
import org.umamo.edit.SelectionTarget
import org.umamo.edit.transform.ModalCaptureSource
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.BonePoseResolver
import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.keyform.withEveryPivotMapped
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.applyAffine

/** The one point a whole bone is captured as: its head. */
private val HEAD_ALONE = setOf(0)

/*
 * Whole bones as a transform's items, and a bone moved as an object lowered onto the model.
 *
 * A whole bone is captured as one point, its head, whichever mode moves it: the Median Point is then the median of
 * the heads, and Individual Origins turns each bone about its own.
 *
 * Object mode moves a bone the way it moves a warp: as one thing, at every pose.  Every pivot the bone carries has
 * its origin mapped through the same world transform, so the keyed motion goes with it; a turn goes on the base
 * angle, the one number every key shares; a scale multiplies every key's.  The art and the bones under it follow,
 * because they live in the bone's space.  Lives in :ui for the reason the warp's twin does (WarpObjectTransform.kt):
 * each origin maps through the bone's parent, which needs :render's evaluator.
 */

/**
 * Captures bones [boneIds] at [stage] in one bake of their deformer chains ([BonePoseResolver]), in the given order; a
 * bone the model does not hold, or the stage's pose does not draw, is left out.
 *
 * @param PuppetModel            model   The model.
 * @param Collection<DeformerId> boneIds The bones.
 * @param ElementEditStage       stage   Where to capture them.
 * @return Map<DeformerId, BonePose> Each captured bone.
 */
internal fun captureBonePoses(
	model: PuppetModel,
	boneIds: Collection<DeformerId>,
	stage: ElementEditStage = ElementEditStage.Rest,
): Map<DeformerId, BonePose> {
	if (boneIds.isEmpty()) {
		return emptyMap()
	}

	val resolver = BonePoseResolver(model, stage.pose, stage.formOverrides, boneIds)
	val poseById = LinkedHashMap<DeformerId, BonePose>(boneIds.size)

	for (boneId in boneIds) {
		resolver.bone(boneId)?.let { bone -> poseById[boneId] = bone }
	}

	return poseById
}

/**
 * Each captured bone as a whole-object transform's capture source: one point, its head.
 *
 * @param Map<DeformerId, BonePose> poseById The captured bones.
 * @return List<ModalCaptureSource> Their sources, in capture order.
 */
internal fun boneHeadSources(poseById: Map<DeformerId, BonePose>): List<ModalCaptureSource> =
	poseById.map { (boneId, bone) -> ModalCaptureSource(ElementOwner.Bone(boneId), floatArrayOf(bone.headWorldX, bone.headWorldZ), ElementTopology.unconnected(1), HEAD_ALONE) }

/**
 * The head of the bone [active] names, as [stage] draws it: what a whole-bone transform's Active Element pivot and a
 * Snap to Active read.  It is the active bone's head whether or not that bone moves on its own: one under a selected
 * bone follows it and is still the pivot.
 *
 * @param PuppetModel               model    The model.
 * @param ElementEditStage          stage    Where the gesture captures its bones.
 * @param SelectionTarget?          active   The object selection's active item.
 * @param Map<DeformerId, BonePose> captured The bones the gesture captured at [stage], which saves baking one again.
 * @return Pair<Float, Float>? The head, x and z, or null when nothing is active or the active item is no bone the
 *   stage draws.
 */
internal fun activeBoneHead(
	model: PuppetModel,
	stage: ElementEditStage,
	active: SelectionTarget?,
	captured: Map<DeformerId, BonePose>,
): Pair<Float, Float>? {
	val boneId = (active as? SelectionTarget.Deformer)?.id ?: return null
	val bone = captured[boneId] ?: captureBonePoses(model, listOf(boneId), stage)[boneId] ?: return null

	return bone.headWorldX to bone.headWorldZ
}

/**
 * [bone] moved as a whole by [move], which holds the bone as the default pose draws it.  The origin of every pivot it
 * carries is taken through its parent at rest into world space, moved by the move's affine, and brought back; the turn
 * is added to its base angle; and every pivot's scale is multiplied.
 *
 * At the root that moves the bone by the affine at every pose.  Under a bone it moves in its parent's frame: the
 * default pose draws it at the affine of where it was, and the parent's own keyed motion carries it as it carried it
 * before.  Under a warp each origin is a per-point inverse through the parent's rest lattice, and the base angle also
 * takes off whatever the warp itself turns the bone by at its new head, so the default pose draws the bone turned by
 * the move's turn and no more.
 *
 * A move that changes nothing hands back [bone] itself, so a gesture that ends where it began rewrites no key.  A turn
 * or a scale about the bone's own head leaves the head where it is, and with it every origin that draws the head
 * there: those keep their numbers, not the few float steps the affine rounds its own pivot by.
 *
 * @param Deformer.Rotation bone The bone.
 * @param BoneMove          move Its move, with the bone captured at the default pose.
 * @return Deformer.Rotation? The moved bone, or null when its parent cannot place its head where the move puts it.
 */
internal fun landedBone(bone: Deformer.Rotation, move: BoneMove): Deformer.Rotation? {
	if (move.changesNothing) {
		return bone
	}

	val rest = move.pose
	val head = applyAffine(floatArrayOf(rest.headWorldX, rest.headWorldZ), move.affine)
	val keepsHead = rest.keepsHeadAt(head[0], head[1])
	// What the turn adds to the stored angle at the default pose, the parent's own turn at the new head taken off.  It
	// is one number for every key, so it goes on the base angle and the keyed angles stay as they are.
	val turned = rest.posedAt(head[0], head[1], move.turnDegrees, 1f) ?: return null
	val mapped =
		bone.withEveryPivotMapped { pivot ->
			val origin = floatArrayOf(pivot.originX, pivot.originY)
			val landed = if (keepsHead && rest.drawsHeadFrom(origin)) origin else movedThroughParent(origin, rest.parentMapping, move.affine)
			RotationPivotForm(landed[0], landed[1], pivot.angle, pivot.scale * move.scaleFactor)
		}

	return mapped.copy(baseAngle = bone.baseAngle + (turned.angle - rest.gridPivot.angle))
}

/**
 * Whether a pivot at [origin], in the bone's parent's space, draws the head where this pose has it.
 *
 * @param FloatArray origin The origin's x and y.
 * @return Boolean True when the parent maps the origin onto the head.
 */
private fun BonePose.drawsHeadFrom(origin: FloatArray): Boolean {
	val world = parentMapping.localToWorld(origin)

	return keepsHeadAt(world[0], world[1])
}

/**
 * This model with every bone in [moveById] moved as a whole ([landedBone]).  Each one maps through its parent as the
 * model has it, so a bone here must not sit under a bone or a warp that moves too: an Object-mode transform moves
 * only the outermost selected items.  A turn of every bone about its own head is the one move that may nest, since it
 * leaves each bone's default-pose head where its parent has it and so reads nothing its parent's own turn changes.
 *
 * @param Map<DeformerId, BoneMove> moveById Each moved bone's move, with the bone captured at the default pose.
 * @return PuppetModel The model with the bones moved; the same instance when none could be.
 */
internal fun PuppetModel.withBonesTransformed(moveById: Map<DeformerId, BoneMove>): PuppetModel {
	val landedById = LinkedHashMap<DeformerId, Deformer.Rotation>(moveById.size)

	for ((boneId, move) in moveById) {
		val bone = deformerById[boneId] as? Deformer.Rotation ?: continue
		landedBone(bone, move)?.let { landed -> landedById[boneId] = landed }
	}

	return withDeformersReplaced(landedById)
}

/**
 * What a drag shows of a moved bone before it lands: its grid pivot at the default pose and its base angle, both read
 * off the moved bone itself.  So the preview is exactly what the confirm commits, a default lying between two keys
 * included, and it draws the same over the model the commit replaces as over the one it lands: the renderer can take
 * the committed model a frame before the preview clears.
 *
 * @param Function          defaultValueOf Each parameter's value at the default pose.
 * @param Deformer.Rotation landed         The moved bone.
 * @return DeformerFormOverrides? The bone's pivot and base angle, or null when the default pose does not draw it.
 */
internal fun bonePreviewOf(defaultValueOf: (ParameterId) -> Float, landed: Deformer.Rotation): DeformerFormOverrides? {
	val pivot = rotationFormAt(landed.geometryGrid, defaultValueOf) ?: return null

	return DeformerFormOverrides(pivots = mapOf(landed.id to pivot), baseAngles = mapOf(landed.id to landed.baseAngle))
}