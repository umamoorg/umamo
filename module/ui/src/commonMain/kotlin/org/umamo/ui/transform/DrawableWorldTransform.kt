package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.change.MeshChange
import org.umamo.edit.editsElements
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.commitObjectPositions
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.transform.MeshBounds
import org.umamo.edit.transform.isPoseNeutral
import org.umamo.edit.transform.meshBounds
import org.umamo.edit.transform.movedToBoundsCenter
import org.umamo.edit.transform.resizedAboutBoundsCenter
import org.umamo.render.eval.drawableLocalPosed
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.carryingDeformers

/*
 * Properties Transform panel coordinate space.
 *
 * Rest arrays are not the on-screen shape: the displayed shape blends keyform deltas in local space and
 * maps through the parent deformer chain into world space.  The panel therefore works in world space
 * (zero at the canvas top-left; origin conversion happens at the UI boundary via
 * OriginRelativeCoordinates.kt) and reuses the gizmo's capture/invert round trip.  Because
 * worldToLocalLinearized is exact only at the neutral pose, writes are gated by writesWholeObjects.
 *
 * Lives in :ui because world space requires :render's deform eval, which sibling module :edit cannot see.
 */

/**
 * World-space bounds for an item's Transform rows and whether the rows may write it.
 *
 * @property MeshBounds bounds   The axis-aligned world bounds (x horizontal, y up = panel Z).
 * @property Boolean    editable Whether the rows may write it ([writesWholeObjects]).
 */
internal class ItemWorldTransform(val bounds: MeshBounds, val editable: Boolean)

/**
 * Returns whether the Transform rows may write an item under [parentId]: requires Object mode, neutral pose,
 * and no unkeyed pose held over the item.
 *
 * @param PuppetModel    model    The document model.
 * @param ShownPlacement shown    Where the rig is shown.
 * @param EditorMode     mode     The editor mode.
 * @param DeformerId?    parentId The item's parent deformer, or null if none.
 * @return Boolean True when the rows may write.
 */
internal fun writesWholeObjects(model: PuppetModel, shown: ShownPlacement, mode: EditorMode, parentId: DeformerId?): Boolean = writesWholeObjects(model, shown, mode, listOfNotNull(parentId))

/**
 * Returns whether the Transform rows may write an item carried by [carriers] (for example, a skinned drawable's
 * parent and influence deformers).
 *
 * @param PuppetModel      model    The document model.
 * @param ShownPlacement   shown    Where the rig is shown.
 * @param EditorMode       mode     The editor mode.
 * @param List<DeformerId> carriers The deformers carrying the item.
 * @return Boolean True when the rows may write.
 */
internal fun writesWholeObjects(model: PuppetModel, shown: ShownPlacement, mode: EditorMode, carriers: List<DeformerId>): Boolean =
	!mode.editsElements && isPoseNeutral(model, shown.pose) && carriers.none { deformerId -> shown.posesUnder(model, deformerId) }

/**
 * Resolves the displayed world bounds of drawable [id] and whether the Transform rows may write them.
 *
 * @param PuppetModel    model The document model.
 * @param ShownPlacement shown Where the rig is shown.
 * @param DrawableId     id    The drawable to measure.
 * @param EditorMode     mode  The editor mode.
 * @return ItemWorldTransform? The bounds and editability, or null when the drawable has no mesh.
 */
internal fun drawableWorldTransform(model: PuppetModel, shown: ShownPlacement, id: DrawableId, mode: EditorMode): ItemWorldTransform? {
	val drawable = model.drawables.firstOrNull { candidate -> candidate.id == id }
	val base = drawable?.mesh?.localPositions ?: return null
	val pose = shown.pose

	if (base.size < 2) {
		return null
	}

	// A drawable a running Object-mode gesture moves is where the gesture has it, which the model does not say yet.
	shown.drawableWorld[id]?.let { world -> return ItemWorldTransform(meshBounds(world), editable = writesWholeObjects(model, shown, mode, drawable.carryingDeformers())) }

	val captured = captureDrawableWorld(model, pose, id, shown.forms)

	if (captured == null) {
		// No world mapping (hidden ancestor or skin influence).  Fall back to the read-only posed local shape.
		val displayed = drawableLocalPosed(model, pose, id) ?: base
		// Negate local y to match world Z-up sign so Position Z does not flip when an ancestor is hidden.
		val local = meshBounds(displayed)

		return ItemWorldTransform(
			MeshBounds(local.centerX, -local.centerY, local.width, local.height),
			editable = false,
		)
	}

	return ItemWorldTransform(meshBounds(captured.world), editable = writesWholeObjects(model, shown, mode, drawable.carryingDeformers()))
}

/**
 * One planned world transform: the frozen geometry it was planned against and the rest arrays it lands.
 *
 * @property DrawableWorldGeometry geometry The drawable's world geometry at the shown pose, as captured.
 * @property MeshRestPositions     rest     The rest arrays that put the drawable where the transform says.
 */
internal class WorldTransformPlan(val geometry: DrawableWorldGeometry, val rest: MeshRestPositions)

/**
 * Plans [transformWorld] on drawable [id]'s world geometry where [shown] has it: the rest arrays that would put
 * the drawable where the transform says, without writing anything.
 *
 * @param PuppetModel    model          The document model to plan against.
 * @param ShownPlacement shown          Where the rig is shown, which the drawable is measured at.
 * @param EditorMode     mode           The editor mode.
 * @param DrawableId     id             The drawable to transform.
 * @param Function       transformWorld Moves world positions as the drawable's world bounds say; returning the same instance means no-op.
 * @return WorldTransformPlan? The plan, or null when the edit is refused or a no-op.
 */
private fun planWorldTransform(
	model: PuppetModel,
	shown: ShownPlacement,
	mode: EditorMode,
	id: DrawableId,
	transformWorld: (FloatArray, MeshBounds) -> FloatArray,
): WorldTransformPlan? {
	val carriers = model.drawables.firstOrNull { candidate -> candidate.id == id }?.carryingDeformers().orEmpty()

	// Same guard as beginObjectOperator: inverting a deformed capture would corrupt the rest mesh.
	if (!writesWholeObjects(model, shown, mode, carriers)) {
		return null
	}

	val captured = captureDrawableWorld(model, shown.pose, id) ?: return null
	// Measured once, so the default form takes the drawable's own move and not one worked out from its own bounds.
	val bounds = meshBounds(captured.world)
	val targetWorld = transformWorld(captured.world, bounds)

	if (targetWorld === captured.world) {
		return null
	}

	return WorldTransformPlan(captured, captured.movedObjectToRest(targetWorld) { world -> transformWorld(world, bounds) })
}

/**
 * Applies [transformWorld] to drawable [id] and commits it as one undo step.
 *
 * @param DrawableId id             The drawable to transform.
 * @param MeshChange change         The history descriptor.
 * @param Function   transformWorld Moves world positions from the drawable's bounds; returning the input means no-op.
 * @return DrawableWorldGeometry? The captured geometry for strip replay, or null when refused or a no-op.
 */
private fun EditorSession.commitWorldTransform(
	id: DrawableId,
	change: MeshChange,
	transformWorld: (FloatArray, MeshBounds) -> FloatArray,
): DrawableWorldGeometry? {
	val plan = planWorldTransform(model.value, shownPlacement(), mode.value, id, transformWorld) ?: return null
	commitObjectPositions(change, mapOf(id to plan.rest))

	return plan.geometry
}

/**
 * Returns the unrecorded model produced by [transformWorld] for a scrub preview.
 *
 * @param DrawableId id             The drawable to transform.
 * @param Function   transformWorld Moves world positions from the drawable's bounds; returning the input means no-op.
 * @return PuppetModel? The previewed model, or null when the commit would record nothing.
 */
private fun EditorSession.previewWorldTransform(id: DrawableId, transformWorld: (FloatArray, MeshBounds) -> FloatArray): PuppetModel? {
	val currentModel = model.value
	val plan = planWorldTransform(currentModel, shownPlacement(), mode.value, id, transformWorld) ?: return null

	// The fold hands back the same instance when every array came out unchanged, which the commit records
	// as nothing - so neither is there anything to preview.
	return currentModel.withMeshPositions(id, plan.rest).takeIf { previewed -> previewed !== currentModel }
}

/**
 * Moves drawable [id] so its world bounds center lands on ([centerX], [centerZ]) as one undo step.
 *
 * @param DrawableId id      The drawable to move.
 * @param Float      centerX Target world x.
 * @param Float      centerZ Target world z (up).
 * @return DrawableWorldGeometry? The captured geometry, or null when refused or a no-op.
 */
internal fun EditorSession.setDrawableWorldCenter(id: DrawableId, centerX: Float, centerZ: Float): DrawableWorldGeometry? =
	commitWorldTransform(id, MeshChange.TransformObjects(listOf(id), MeshOperatorKind.Grab)) { world, bounds ->
		movedToBoundsCenter(world, centerX, centerZ, bounds)
	}

/**
 * Returns the unrecorded model for [setDrawableWorldCenter] as a scrub preview.
 *
 * @param DrawableId id      The drawable to move.
 * @param Float      centerX Target world x.
 * @param Float      centerZ Target world z (up).
 * @return PuppetModel? The previewed model, or null when the move would record nothing.
 */
internal fun EditorSession.previewDrawableWorldCenter(id: DrawableId, centerX: Float, centerZ: Float): PuppetModel? =
	previewWorldTransform(id) { world, bounds -> movedToBoundsCenter(world, centerX, centerZ, bounds) }

/**
 * Scales drawable [id] about its world bounds center to extents ([width], [height]) as one undo step.
 *
 * @param DrawableId id     The drawable to resize.
 * @param Float      width  Target world x extent.
 * @param Float      height Target world Z extent.
 * @return DrawableWorldGeometry? The captured geometry, or null when refused or a no-op.
 */
internal fun EditorSession.setDrawableWorldSize(id: DrawableId, width: Float, height: Float): DrawableWorldGeometry? =
	// Scale, though no modal operator ran: the kind names what the transform WAS, not how it was driven.
	commitWorldTransform(id, MeshChange.TransformObjects(listOf(id), MeshOperatorKind.Scale)) { world, bounds ->
		resizedAboutBoundsCenter(world, width, height, bounds)
	}

/**
 * Returns the unrecorded model for [setDrawableWorldSize] as a scrub preview.
 *
 * @param DrawableId id     The drawable to resize.
 * @param Float      width  Target world x extent.
 * @param Float      height Target world Z extent.
 * @return PuppetModel? The previewed model, or null when the resize would record nothing.
 */
internal fun EditorSession.previewDrawableWorldSize(id: DrawableId, width: Float, height: Float): PuppetModel? =
	previewWorldTransform(id) { world, bounds -> resizedAboutBoundsCenter(world, width, height, bounds) }