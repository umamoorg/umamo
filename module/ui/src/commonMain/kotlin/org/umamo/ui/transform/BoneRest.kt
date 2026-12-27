package org.umamo.ui.transform

import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.mesh.commitBoneRest
import org.umamo.edit.mesh.reportBoneChildrenMoved
import org.umamo.edit.property.withLength
import org.umamo.render.ChildrenRehomed
import org.umamo.render.RehomedChildren
import org.umamo.render.childrenRehomed
import org.umamo.runtime.keyform.withPivotsShifted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deformerChain

/** The components of a bone's two points: its head's x and z, then its tail's. */
private const val BONE_POINT_COMPONENTS = 4

/*
 * An Edit-mode edit of bones' rests, lowered onto the model.  Edit mode moves a bone's head and tail without moving
 * the art: the dragged world points become a shift of every pivot's origin, a turn of the base angle, and a length, so
 * each keyed motion stays what it was, and what is under the bone is re-expressed in the bone's new space so it rests
 * where it rested.  Lives in :ui because the landing and the keep-in-place both need :render's evaluator.
 */

/**
 * An edit of bones' rests lowered onto the model, with the children it could not keep in place.
 *
 * @property List<DeformerId> boneIds              The bones whose points moved.
 * @property PuppetModel      model                The model with every bone's rest edited and every child it could keep in place kept.
 * @property List<DrawableId> unconvertedDrawables The drawables left as they were, direct children and those with
 *   vertices weighted to an edited bone; their art moves.
 * @property List<DeformerId> unconvertedDeformers The direct child deformers left as they were.
 */
internal class BoneRestEdit(
	val boneIds: List<DeformerId>,
	val model: PuppetModel,
	val unconvertedDrawables: List<DrawableId>,
	val unconvertedDeformers: List<DeformerId>,
) {
	/** How many children the edit could not keep in place. */
	val unconvertedCount: Int get() = unconvertedDrawables.size + unconvertedDeformers.size
}

/**
 * Lowers dragged heads and tails onto [model]: each bone in [targetWorldById] ends resting from the given head to the
 * given tail ([org.umamo.render.eval.BonePose.restLandedAt]), with what is under it resting where it rested.  Bones
 * are taken parents first, one depth of the hierarchy at a time, each landed through its parent as that parent's own
 * edit left it, so nested edited bones each land where they were dragged.  A bone whose space did not change - its
 * tail pulled straight out or in, which is its length alone - leaves its children's numbers untouched.
 *
 * @param PuppetModel                 model           The model the points are dragged over.
 * @param Map<DeformerId, FloatArray> targetWorldById Each edited bone's new head, then tail, in world space,
 *   interleaved x, z.
 * @return BoneRestEdit The edited model and the children it could not keep in place.
 */
internal fun boneRestOf(model: PuppetModel, targetWorldById: Map<DeformerId, FloatArray>): BoneRestEdit {
	val unconvertedDrawables = ArrayList<DrawableId>()
	val unconvertedDeformers = ArrayList<DeformerId>()
	val levels = targetWorldById.keys.groupBy { boneId -> model.deformerChain(boneId).size }
	var current = model

	for (depth in levels.keys.sorted()) {
		// Bones of one depth are never each other's ancestors, so one bake serves the level: landing one cannot move
		// another of the same depth.
		val poses = captureBonePoses(current, levels.getValue(depth))

		for ((boneId, pose) in poses) {
			val bone = current.deformerById[boneId] as? Deformer.Rotation ?: continue
			val target = targetWorldById.getValue(boneId)

			if (target.size != BONE_POINT_COMPONENTS) {
				continue
			}

			val landing = pose.restLandedAt(target[0], target[1], target[2], target[3], bone.length) ?: continue
			val movesSpace = landing.originDeltaX != 0f || landing.originDeltaY != 0f || landing.baseAngleDelta != 0f

			if ((!movesSpace && landing.length == bone.length) || !landing.isFinite) {
				continue
			}

			val edited = bone.withPivotsShifted(landing.originDeltaX, landing.originDeltaY).copy(baseAngle = bone.baseAngle + landing.baseAngleDelta).withLength(landing.length)
			val kept = restLanded(current, edited, movesSpace)
			unconvertedDrawables.addAll(kept.unconvertedDrawables)
			unconvertedDeformers.addAll(kept.unconvertedDeformers)
			current = kept.model
		}
	}

	return BoneRestEdit(targetWorldById.keys.toList(), current, unconvertedDrawables, unconvertedDeformers)
}

/**
 * Lowers a rest given as the bone's own numbers onto [model]: bone [boneId] becomes what [edited] makes of it, with
 * what is under it resting where it rested.  What a typed rest value lands as, where a drag of the head or the tail
 * lands through [boneRestOf]: the same keep-in-place, with the number exactly as typed.
 *
 * @param PuppetModel model      The model.
 * @param DeformerId  boneId     The bone.
 * @param Boolean     movesSpace Whether the edit moves the space the bone gives what is under it: true for its base angle
 *   or its origin, false for its length alone, which rewrites no child.
 * @param Function    edited     The bone with its rest edited.
 * @return BoneRestEdit The edited model and the children it could not keep in place; the model itself when the
 *   model holds no such bone or the edit changes nothing.
 */
internal fun boneRestWith(model: PuppetModel, boneId: DeformerId, movesSpace: Boolean, edited: (Deformer.Rotation) -> Deformer.Rotation): BoneRestEdit {
	val bone = model.deformerById[boneId] as? Deformer.Rotation ?: return BoneRestEdit(listOf(boneId), model, emptyList(), emptyList())
	val changed = edited(bone)

	if (changed == bone) {
		return BoneRestEdit(listOf(boneId), model, emptyList(), emptyList())
	}

	val kept = restLanded(model, changed, movesSpace)

	return BoneRestEdit(listOf(boneId), kept.model, kept.unconvertedDrawables, kept.unconvertedDeformers)
}

/**
 * [model] with [edited] in place of the bone it holds by that id, and, when the edit moves the bone's space, what
 * rests in that space - what is directly under the bone, and the vertices a skin weights to it - re-expressed so it
 * rests where it rested.
 *
 * @param PuppetModel       model      The model.
 * @param Deformer.Rotation edited     The bone with its rest edited.
 * @param Boolean           movesSpace Whether the edit moves the space the bone gives what is under it.
 * @return ChildrenRehomed The model, and the children that could not be kept in place.
 */
private fun restLanded(model: PuppetModel, edited: Deformer.Rotation, movesSpace: Boolean): ChildrenRehomed {
	val landed = model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == edited.id) edited else deformer })

	if (!movesSpace) {
		return ChildrenRehomed(landed, emptyList(), emptyList())
	}

	return childrenRehomed(model, landed, RehomedChildren.directlyUnder(landed, edited.id))
}

/**
 * Commits [edit] as one undo step labeled by [kind], with the children it moved reported.
 *
 * @param BoneRestEdit    edit The edit.
 * @param ElementEditKind kind What the edit did to the points.
 * @return Boolean True when a step was recorded; an edit that changes nothing records none, and so has no step for
 *   the operation strip to amend.
 */
internal fun EditorSession.commitBoneRestEdit(edit: BoneRestEdit, kind: ElementEditKind): Boolean {
	val before = model.value
	commitBoneRest(DeformerChange.ReshapeBone(edit.boneIds, kind), edit.model, edit.unconvertedCount)

	return model.value !== before
}

/**
 * Lands an operation strip adjustment of a bone edit over its own step: the edited model replaces the step's, with
 * the children it moved reported.
 *
 * @param AdjustableOperation record The record the rerun was given.
 * @param BoneRestEdit        edit   The recomputed edit.
 * @return Boolean True when the step was replaced.
 */
internal fun EditorSession.amendBoneRestEdit(record: AdjustableOperation, edit: BoneRestEdit): Boolean =
	amendLastCommit(record, edit.model).also { amended ->
		if (amended) {
			reportBoneChildrenMoved(edit.unconvertedCount)
		}
	}