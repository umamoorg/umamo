package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.change.MeshChange
import org.umamo.edit.mesh.commitObjectTransform
import org.umamo.edit.transform.MeshBounds
import org.umamo.edit.transform.boundsScaleFactors
import org.umamo.edit.transform.meshBounds
import org.umamo.render.eval.warpLatticeAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.scaleAboutAffine
import org.umamo.runtime.model.translationAffine

/*
 * The Properties Transform panel's rows for a warp, in the same world space the drawable rows use
 * (DrawableWorldTransform.kt has the why): the lattice's world box where the viewport shows it, and edits that move
 * the warp as a whole - every form it carries, its art following - exactly as an Object-mode G / S does.  Every
 * write is gated by writesWholeObjects: Object mode at the neutral pose, as the viewport's transform is, and no
 * unkeyed pose held above the warp.
 */

/**
 * Resolves the world bounds of warp [id]'s lattice where the viewport shows it - what the Transform rows show.
 *
 * @param PuppetModel    model The document model.
 * @param ShownPlacement shown Where the rig is shown: its pose, or the rest pose in Edit mode, with the forms shown
 *   in place of deformers' keys.
 * @param DeformerId     id    The warp to measure.
 * @param EditorMode     mode  The editor mode.
 * @return ItemWorldTransform? The bounds and their editability ([writesWholeObjects]), or null when the pose does not
 *   draw the warp.
 */
internal fun warpWorldTransform(model: PuppetModel, shown: ShownPlacement, id: DeformerId, mode: EditorMode): ItemWorldTransform? {
	val lattice = warpLatticeAt(model, shown.pose, id, shown.forms) ?: return null

	// A lattice the warp itself holds unkeyed does not stop a write, which moves its keys and gives the pose up as an
	// Object-mode gesture does; one held above it does.
	return ItemWorldTransform(meshBounds(lattice.world), editable = writesWholeObjects(model, shown, mode, model.deformerById[id]?.parent))
}

/**
 * One planned whole-warp move: the lattice it was planned against, the moved warp, and the model it lands.
 *
 * @property LatticeWorldGeometry lattice The warp's lattice at rest, as captured.
 * @property Deformer.Warp        landed  The warp moved.
 * @property PuppetModel          moved   The model with the warp moved.
 */
private class WarpTransformPlan(val lattice: LatticeWorldGeometry, val landed: Deformer.Warp, val moved: PuppetModel)

/**
 * What a scrub shows of [plan] before it lands: the moved warp's lattice at the default pose in place of its keys, as
 * the viewport's own gesture shows a moving warp.  So it shows over an unkeyed lattice the warp holds itself, which
 * the move gives up when it lands.
 *
 * @param PuppetModel       model The model the move was planned against.
 * @param WarpTransformPlan plan  The planned move.
 * @return DeformerFormOverrides? The lattice, for the warp alone, or null when the rest pose does not draw it.
 */
private fun scrubPreviewOf(model: PuppetModel, plan: WarpTransformPlan): DeformerFormOverrides? =
	warpPreviewOf(model, plan.landed)?.let { lattice -> DeformerFormOverrides(lattices = mapOf(plan.landed.id to lattice)) }

/**
 * Plans moving warp [id] by the world affine [affineFor] gives for its lattice's bounds, without writing anything.
 * Refuses where the rows may not write ([writesWholeObjects]), on a warp the rest pose does not draw, and when
 * [affineFor] has nothing to move.
 *
 * @param PuppetModel    model     The document model.
 * @param ShownPlacement shown     Where the rig is shown.
 * @param EditorMode     mode      The editor mode.
 * @param DeformerId     id        The warp.
 * @param Function       affineFor The world affine for the lattice's bounds, or null for no move.
 * @return WarpTransformPlan? The plan, or null when the edit is refused or a no-op.
 */
private fun planWarpTransform(model: PuppetModel, shown: ShownPlacement, mode: EditorMode, id: DeformerId, affineFor: (MeshBounds) -> FloatArray?): WarpTransformPlan? {
	if (!writesWholeObjects(model, shown, mode, model.deformerById[id]?.parent)) {
		return null
	}

	val lattice = captureLatticeWorld(model, id) ?: return null
	val affine = affineFor(meshBounds(lattice.world)) ?: return null
	val landed = landedWarp(model, id, affine) ?: return null
	val moved = model.withDeformersReplaced(mapOf(id to landed))

	return if (moved === model) null else WarpTransformPlan(lattice, landed, moved)
}

/**
 * The world affine that moves a box's center to ([centerX], [centerZ]), or null when it is there already.
 *
 * @param MeshBounds bounds  The box.
 * @param Float      centerX The world x the center should land on.
 * @param Float      centerZ The world z (up) the center should land on.
 * @return FloatArray? The translation.
 */
private fun centeringAffine(bounds: MeshBounds, centerX: Float, centerZ: Float): FloatArray? {
	val deltaX = centerX - bounds.centerX
	val deltaZ = centerZ - bounds.centerY

	return if (deltaX == 0f && deltaZ == 0f) null else translationAffine(deltaX, deltaZ)
}

/**
 * The world affine that scales a box about its center to ([width], [height]), or null when it is that size
 * already.  A degenerate axis has no extent to scale and keeps a factor of 1.
 *
 * @param MeshBounds bounds The box.
 * @param Float      width  The target world x extent.
 * @param Float      height The target world z extent.
 * @return FloatArray? The scale about the box's center.
 */
private fun resizingAffine(bounds: MeshBounds, width: Float, height: Float): FloatArray? {
	val (factorX, factorZ) = boundsScaleFactors(bounds, width, height)

	if (factorX == 1f && factorZ == 1f) {
		return null
	}

	return scaleAboutAffine(bounds.centerX, bounds.centerY, factorX, factorZ)
}

/**
 * Moves warp [id] as a whole so its lattice's world bounds center lands on ([centerX], [centerZ]) - the Transform
 * panel's Position row - as one undo step.  Both are WORLD coordinates: the row converts its origin-relative value
 * to world before calling this.
 *
 * @param DeformerId id      The warp to move.
 * @param Float      centerX The world x its bounds center should land on.
 * @param Float      centerZ The world z (up) its bounds center should land on.
 * @return LatticeWorldGeometry? The lattice the move was planned against, or null when it was refused.
 */
internal fun EditorSession.setWarpWorldCenter(id: DeformerId, centerX: Float, centerZ: Float): LatticeWorldGeometry? {
	val plan = planWarpTransform(model.value, shownPlacement(), mode.value, id) { bounds -> centeringAffine(bounds, centerX, centerZ) } ?: return null
	commitObjectTransform(MeshChange.TransformObjects(emptyList(), MeshOperatorKind.Grab, listOf(id)), plan.moved)

	return plan.lattice
}

/**
 * What [setWarpWorldCenter] would show for the same arguments, unrecorded - the Position row's scrub preview
 * ([scrubPreviewOf]).
 *
 * @param DeformerId id      The warp to move.
 * @param Float      centerX The world x its bounds center should land on.
 * @param Float      centerZ The world z (up) its bounds center should land on.
 * @return DeformerFormOverrides? The moved warp's lattice, or null when the move would record nothing.
 */
internal fun EditorSession.previewWarpWorldCenter(id: DeformerId, centerX: Float, centerZ: Float): DeformerFormOverrides? {
	val current = model.value

	return planWarpTransform(current, shownPlacement(), mode.value, id) { bounds -> centeringAffine(bounds, centerX, centerZ) }?.let { plan -> scrubPreviewOf(current, plan) }
}

/**
 * Scales warp [id] as a whole about its lattice's world bounds center so the extents become ([width], [height]) -
 * the Transform panel's Size row - as one undo step.  The bounds center is the pivot, so resizing leaves the
 * Position row's numbers unchanged.
 *
 * @param DeformerId id     The warp to resize.
 * @param Float      width  The target world x extent.
 * @param Float      height The target world z extent.
 * @return LatticeWorldGeometry? The lattice the resize was planned against, or null when it was refused.
 */
internal fun EditorSession.setWarpWorldSize(id: DeformerId, width: Float, height: Float): LatticeWorldGeometry? {
	val plan = planWarpTransform(model.value, shownPlacement(), mode.value, id) { bounds -> resizingAffine(bounds, width, height) } ?: return null
	// Scale, though no modal operator ran: the kind names what the transform WAS, not how it was driven.
	commitObjectTransform(MeshChange.TransformObjects(emptyList(), MeshOperatorKind.Scale, listOf(id)), plan.moved)

	return plan.lattice
}

/**
 * What [setWarpWorldSize] would show for the same arguments, unrecorded - the Size row's scrub preview
 * ([scrubPreviewOf]).
 *
 * @param DeformerId id     The warp to resize.
 * @param Float      width  The target world x extent.
 * @param Float      height The target world z extent.
 * @return DeformerFormOverrides? The resized warp's lattice, or null when the resize would record nothing.
 */
internal fun EditorSession.previewWarpWorldSize(id: DeformerId, width: Float, height: Float): DeformerFormOverrides? {
	val current = model.value

	return planWarpTransform(current, shownPlacement(), mode.value, id) { bounds -> resizingAffine(bounds, width, height) }?.let { plan -> scrubPreviewOf(current, plan) }
}