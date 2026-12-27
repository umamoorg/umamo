package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Pose
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.MeshChange
import org.umamo.edit.editOwnerOf
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.commitObjectPositions
import org.umamo.edit.mesh.commitObjectTransform
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.transform.MeshTransforms
import org.umamo.edit.transform.allPointIndices
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.keyform.withEveryLatticeMapped
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.isIdentityAffine

/*
 * Whole warps moved as objects, lowered onto the model.  Object mode moves a warp the way it moves a drawable: as
 * one thing.  Every grid cell and every blend-shape form maps through the same world transform, so the keyed motion
 * goes with the warp, and the art inside it follows because its points live in the warp's lattice.  Lives in :ui
 * because each form maps through the warp's parent, which needs :render's evaluator.
 */

/**
 * Warp [warpId] moved as a whole by [worldAffine]: every point of every form it carries is taken through its parent
 * at rest into world space, moved, and brought back.  Under a root or rotation parent that is the affine itself in
 * the parent's space, so the keyed motion goes with it at every pose; under a warp parent it is a per-point inverse
 * through the parent's rest lattice.  An affine that changes nothing hands back the warp itself, so a gesture that
 * ends where it began rewrites no form.
 *
 * @param PuppetModel model       The model.
 * @param DeformerId  warpId      The warp.
 * @param FloatArray  worldAffine The 2x3 row-major world affine `[a, b, c, d, e, f]`, x right and z up.
 * @return Deformer.Warp? The moved warp, or null when the model holds no such warp or the rest pose does not draw it.
 */
internal fun landedWarp(model: PuppetModel, warpId: DeformerId, worldAffine: FloatArray): Deformer.Warp? {
	val warp = model.deformers.firstOrNull { deformer -> deformer.id == warpId } as? Deformer.Warp ?: return null
	val mapping = warpLatticeAt(model, emptyMap(), warpId)?.parentMapping ?: return null

	if (isIdentityAffine(worldAffine)) {
		return warp
	}

	return warp.withEveryLatticeMapped { points -> movedThroughParent(points, mapping, worldAffine) }
}

/**
 * This model with every warp in [worldAffineById] moved as a whole ([landedWarp]).  The warps must not nest - an
 * Object-mode transform moves only the outermost selected items - so each one maps through a parent that stays put.
 *
 * @param Map<DeformerId, FloatArray> worldAffineById Each moved warp's world affine.
 * @return PuppetModel The model with the warps moved; the same instance when none could be.
 */
internal fun PuppetModel.withWarpsTransformed(worldAffineById: Map<DeformerId, FloatArray>): PuppetModel {
	val landedById = worldAffineById.mapNotNull { (warpId, affine) -> landedWarp(this, warpId, affine)?.let { landed -> warpId to landed } }.toMap()

	return withDeformersReplaced(landedById)
}

/**
 * This model with each deformer in [landedById] swapped for its moved form.
 *
 * @param Map<DeformerId, Deformer> landedById The moved warps and bones.
 * @return PuppetModel The model; the same instance when there is nothing to swap, or every form is the deformer the
 *   model already holds.
 */
internal fun PuppetModel.withDeformersReplaced(landedById: Map<DeformerId, Deformer>): PuppetModel {
	if (landedById.none { (deformerId, landed) -> landed !== deformerById[deformerId] }) {
		return this
	}

	return copy(deformers = deformers.map { deformer -> landedById[deformer.id] ?: deformer })
}

/**
 * What a drag shows of a moved warp before it lands: its grid lattice at the default pose, in its parent's space and
 * with its depth - what the renderer's lattice override stands in for.  Read off the moved warp itself, so the preview
 * is exactly what the confirm commits, a default lying between two keys included.
 *
 * @param PuppetModel   model  The model the warp moves in.
 * @param Deformer.Warp landed The moved warp.
 * @return WarpLatticeForm? The lattice, or null when the rest pose does not draw it.
 */
internal fun warpPreviewOf(model: PuppetModel, landed: Deformer.Warp): WarpLatticeForm? =
	warpLatticeAt(model.withDeformersReplaced(mapOf(landed.id to landed)), emptyMap(), landed.id)?.let { lattice -> WarpLatticeForm(lattice.gridLocal, lattice.gridDepth) }

/**
 * [points] in a parent's space, moved by [worldAffine] in world space and brought back through [mapping]: how a
 * whole warp's lattice points and a whole bone's pivot origins move.
 *
 * @param FloatArray         points      Interleaved x, y points in the parent's space.
 * @param ParentSpaceMapping mapping     Between the parent's space and world space at rest.
 * @param FloatArray         worldAffine The world affine.
 * @return FloatArray The moved points in the parent's space (a new array).
 */
internal fun movedThroughParent(points: FloatArray, mapping: ParentSpaceMapping, worldAffine: FloatArray): FloatArray {
	val world = mapping.localToWorld(points)

	return mapping.worldToLocalLinearized(applyAffine(world, worldAffine), points, allPointIndices(points))
}

/**
 * The centroid of [active]'s own geometry: what an Object-mode transform's Active Element pivot and a Snap to Active
 * read.  It is the active item's centroid whether or not that item moves on its own: one inside a selected warp
 * follows the warp and is still the pivot.
 *
 * @param PuppetModel              model    The model.
 * @param Pose                     pose     The pose a drawable is captured at.
 * @param ElementEditStage         stage    Where a lattice is captured, and whose forms a drawable is captured under.
 * @param SelectionTarget?         active   The object selection's active item.
 * @param List<OwnerWorldGeometry> captured The drawables and lattices the caller captured, which saves capturing one
 *   again.
 * @return Pair<Float, Float>? The centroid, x and z, or null when nothing is active or the active item has no mesh or
 *   lattice to read: a part, a bone, or an item the pose hides.
 */
internal fun activeObjectCentroid(
	model: PuppetModel,
	pose: Pose,
	stage: ElementEditStage,
	active: SelectionTarget?,
	captured: List<OwnerWorldGeometry>,
): Pair<Float, Float>? {
	val activeOwner = model.editOwnerOf(active) ?: return null
	val geometry =
		captured.firstOrNull { geometry -> geometry.owner == activeOwner }
			?: when (active) {
				is SelectionTarget.Drawable -> captureDrawableWorlds(model, pose, listOf(active.id), stage.formOverrides).firstOrNull()
				is SelectionTarget.Deformer -> captureLatticeWorld(model, active.id, stage)
				is SelectionTarget.Part, null -> null
			}
			?: return null

	return MeshTransforms.medianPivot(geometry.world, geometry.allIndices)
}

/**
 * Commits an Object-mode move as one undo step: each drawable's new rest shape, each warp moved whole by its world
 * affine ([withWarpsTransformed]), and each bone moved whole by its move ([withBonesTransformed]), their art following.
 * What a confirmed G / R / S and a selection snap land through.
 *
 * @param List<DrawableId>                   drawableIds    The drawables the move named.
 * @param Map<DrawableId, MeshRestPositions> restByDrawable Their new rest shapes.
 * @param Map<DeformerId, FloatArray>        warpAffines    Each moved warp's world affine.
 * @param Map<DeformerId, BoneMove>          boneMoves      Each moved bone's move, with the bone captured at the default pose.
 * @param MeshOperatorKind                   kind           The operator the move ran as.
 */
internal fun EditorSession.commitObjectMove(
	drawableIds: List<DrawableId>,
	restByDrawable: Map<DrawableId, MeshRestPositions>,
	warpAffines: Map<DeformerId, FloatArray>,
	boneMoves: Map<DeformerId, BoneMove>,
	kind: MeshOperatorKind,
) {
	if (warpAffines.isNotEmpty() || boneMoves.isNotEmpty()) {
		val landed = model.value.withMeshPositions(restByDrawable).withWarpsTransformed(warpAffines).withBonesTransformed(boneMoves)
		commitObjectTransform(MeshChange.TransformObjects(drawableIds, kind, (warpAffines.keys + boneMoves.keys).toList()), landed)
	} else if (restByDrawable.isNotEmpty()) {
		commitObjectPositions(MeshChange.TransformObjects(drawableIds, kind), restByDrawable)
	}
}