package org.umamo.ui.transform

import org.umamo.render.eval.BonePose
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PuppetModel
import kotlin.math.hypot

/*
 * Bones to bind a real rig's art to, for the tests that bind a corpus model: The ones whose heads stand nearest to it.
 */

/**
 * A model's bones as the default pose draws them.
 *
 * @param PuppetModel model The model.
 * @return Map The bones' poses by id.
 */
internal fun bonesOf(model: PuppetModel): Map<DeformerId, BonePose> = captureBonePoses(model, model.deformers.filterIsInstance<Deformer.Rotation>().map { bone -> bone.id })

/**
 * The bones nearest to the middle of a drawable at the default pose, which has to draw it.
 *
 * @param PuppetModel model     The model.
 * @param Drawable    drawable  The drawable.
 * @param Map         bones     The model's bones ([bonesOf]).
 * @param Int         boneCount How many to take.
 * @return List<DeformerId> The bones, nearest first.
 */
internal fun nearestBones(model: PuppetModel, drawable: Drawable, bones: Map<DeformerId, BonePose>, boneCount: Int): List<DeformerId> {
	val rest = captureDrawableWorlds(model, emptyMap(), listOf(drawable.id)).single().world
	val centerX = rest.filterIndexed { componentIndex, _ -> componentIndex % 2 == 0 }.average()
	val centerZ = rest.filterIndexed { componentIndex, _ -> componentIndex % 2 == 1 }.average()

	return bones.entries.sortedBy { (_, pose) -> hypot(pose.headWorldX - centerX, pose.headWorldZ - centerZ) }.take(boneCount).map { (boneId, _) -> boneId }
}