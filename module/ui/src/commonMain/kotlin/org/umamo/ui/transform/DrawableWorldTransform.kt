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
 * The Properties Transform panel's coordinate space.
 *
 * Neither of a drawable's rest arrays is the geometry on screen.  The displayed shape is
 * `localPositions + Σ wᵢ·Δᵢ` from the keyform grid, then mapped through the parent deformer chain into
 * world space; for a drawable parented to a deformer the base is in the deformer's space - a corpus model has
 * an art mesh whose base is 1.9 units wide while the drawable itself is 183.8 wide - and the canvas mesh
 * (Drawable.mesh.positions) is only the editable mesh as it was last laid out, which a deformer edit leaves
 * behind.  Reading either directly shows numbers that are not the shape on screen; writing the canvas mesh
 * moves nothing the viewport draws, and writing the base turns a small typed nudge into a huge transform.
 *
 * So the panel works in WORLD space, the same space the viewport and the object gizmo use, and reuses the
 * gizmo's round trip: capture world, transform world, invert to local, difference back onto the base, and
 * move the canvas mesh by the same world movement.  The inverse (worldToLocalLinearized) is exact only at
 * the neutral pose, which is why every write here is gated by writesWholeObjects - Object mode at the
 * neutral pose, as EditorSession.beginObjectOperator gates, and no unkeyed pose held over the item - and the
 * panel disables its fields rather than writing geometry it cannot invert.  The rows measure where the
 * viewport shows the rig (ShownPlacement), so in Edit mode, which shows the rig at rest, they measure the
 * rest shape the viewport draws, whatever pose Object mode left; only Object mode writes.
 *
 * Everything here stays in world space, whose zero is the canvas's top-left corner.  The rigger reads
 * positions from the world axes instead, so the Position rows convert at the display boundary through the
 * :runtime helpers (OriginRelativeCoordinates.kt) and hand this file world coordinates.
 *
 * WHY THIS EDITS FROM :ui.  Editing logic over EditorSession belongs in :edit; this file is the standing
 * exception, and the reason is the module graph, not convenience.  World space is produced by :render's
 * deform eval (drawableLocalPosed below), and :edit and :render are SIBLINGS over :runtime - :edit cannot
 * see :render, so an edit expressed in world space cannot live there.  :ui depends on both, so it is the
 * lowest module that can hold this.  Do not read it as licence to put other session edits here: anything
 * that does not need :render belongs in :edit (KeyformAimEdits.kt is the reference split: it needs no
 * :render, so it lives there).
 */

/**
 * The world-space box backing one item's Transform rows - a drawable's art or a warp's lattice - and whether the rows
 * may write it.
 *
 * @property MeshBounds bounds   The item's axis-aligned world bounds (x horizontal, y up = the panel's Z), which the
 *                               panel shows relative to the world origin.
 * @property Boolean    editable Whether the rows may write it ([writesWholeObjects]).
 */
internal class ItemWorldTransform(val bounds: MeshBounds, val editable: Boolean)

/**
 * Whether the Transform rows may write an item shown at [shown] in [mode]: only in a mode that works on whole objects
 * (Object mode - Edit mode shapes an item's interior and Pose mode poses it), only at the neutral pose, where the
 * deformer-chain inverse a write goes through is exact, and only while no unkeyed pose holds over the item
 * ([ShownPlacement.posesUnder]), which poses it as a parameter would.  The one gate every row write and its preview
 * read.
 *
 * @param PuppetModel    model    The document model.
 * @param ShownPlacement shown    Where the rig is shown.
 * @param EditorMode     mode     The editor mode.
 * @param DeformerId?    parentId The deformer the item sits under, or null for an item under none.
 * @return Boolean True when the rows may write.
 */
internal fun writesWholeObjects(model: PuppetModel, shown: ShownPlacement, mode: EditorMode, parentId: DeformerId?): Boolean = writesWholeObjects(model, shown, mode, listOfNotNull(parentId))

/**
 * [writesWholeObjects] for an item that sits under several deformers at once: a skinned drawable, which its parent
 * and every deformer its vertices are weighted to carry, so a pose held over any of them poses it.
 *
 * @param PuppetModel      model    The document model.
 * @param ShownPlacement   shown    Where the rig is shown.
 * @param EditorMode       mode     The editor mode.
 * @param List<DeformerId> carriers The deformers the item sits under.
 * @return Boolean True when the rows may write.
 */
internal fun writesWholeObjects(model: PuppetModel, shown: ShownPlacement, mode: EditorMode, carriers: List<DeformerId>): Boolean =
	!mode.editsElements && isPoseNeutral(model, shown.pose) && carriers.none { deformerId -> shown.posesUnder(model, deformerId) }

/**
 * Resolves the world bounds of drawable [id] where the viewport shows it - what the Transform rows show - and
 * whether the rows may write them.
 *
 * @param PuppetModel    model The document model.
 * @param ShownPlacement shown Where the rig is shown: its pose, or the rest pose in Edit mode, with the forms shown
 *                             in place of deformers' keys.
 * @param DrawableId     id    The drawable to measure.
 * @param EditorMode     mode  The editor mode.
 * @return ItemWorldTransform? The bounds and their editability, or null when the drawable has no mesh.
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
		// No world mapping (a hidden ancestor, or a hidden deformer a skin weights to).  The posed local shape is
		// still worth showing, so resolve it directly rather than going through the capture, which requires one.
		val displayed = drawableLocalPosed(model, pose, id) ?: base
		// The center's y is negated first: localToWorld flips y (world Z grows upward), so reporting local y
		// raw would make the Position Z row jump sign purely because an ancestor was toggled invisible.
		// Extents are unsigned and carry over as-is.  Not editable: without a mapping there is nothing to
		// invert through.  For a root drawable local space IS canvas space, so this is its true world center
		// and the row's origin conversion reads it correctly.  Under a deformer it is the deformer's local
		// space, which no origin conversion can make meaningful; the row is read-only there, so it is shown
		// as it is.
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

	// The same guard beginObjectOperator applies: writing a deformed capture back through the warp inverse
	// corrupts the rest mesh, so the panel refuses rather than corrupting it.  Past the gate no held form sits
	// over the drawable, so the capture reads the keys alone.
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
 * Applies [transformWorld] to drawable [id]'s world geometry at the shown pose and commits the result as
 * one undo step.  A refused or no-op plan (see [planWorldTransform]) records nothing.
 *
 * @param DrawableId id             The drawable to transform.
 * @param MeshChange change         The history descriptor for the edit.
 * @param Function   transformWorld Moves world positions as the drawable's world bounds say; returning the same instance means no-op.
 * @return DrawableWorldGeometry? The frozen geometry the commit was planned against - what an operation
 *                                strip registration reruns through - or null when the plan was refused.  A caller registering on it
 *                                still checks that the session's model changed: the fold can land every array where it was.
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
 * The model [commitWorldTransform] would record for the same [transformWorld], built without recording
 * it - a field scrub's preview frame, so what the viewport shows mid-drag is exactly what the release
 * commits.
 *
 * @param DrawableId id             The drawable to transform.
 * @param Function   transformWorld Moves world positions as the drawable's world bounds say; returning the same instance means no-op.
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
 * Moves drawable [id] so its world bounds center lands on ([centerX], [centerZ]) - the Transform panel's
 * Position row - as one undo step.  [centerZ] grows upward, like the panel's Z.  Both are WORLD
 * coordinates: the row converts its origin-relative value to world before calling this.
 *
 * @param DrawableId id      The drawable to move.
 * @param Float      centerX The world x its bounds center should land on.
 * @param Float      centerZ The world z (up) its bounds center should land on.
 * @return DrawableWorldGeometry? The geometry the move was planned against, or null when it was refused.
 */
internal fun EditorSession.setDrawableWorldCenter(id: DrawableId, centerX: Float, centerZ: Float): DrawableWorldGeometry? =
	commitWorldTransform(id, MeshChange.TransformObjects(listOf(id), MeshOperatorKind.Grab)) { world, bounds ->
		movedToBoundsCenter(world, centerX, centerZ, bounds)
	}

/**
 * The model [setDrawableWorldCenter] would record for the same arguments, unrecorded - the Position row's
 * scrub preview.
 *
 * @param DrawableId id      The drawable to move.
 * @param Float      centerX The world x its bounds center should land on.
 * @param Float      centerZ The world z (up) its bounds center should land on.
 * @return PuppetModel? The previewed model, or null when the move would record nothing.
 */
internal fun EditorSession.previewDrawableWorldCenter(id: DrawableId, centerX: Float, centerZ: Float): PuppetModel? =
	previewWorldTransform(id) { world, bounds -> movedToBoundsCenter(world, centerX, centerZ, bounds) }

/**
 * Scales drawable [id] about its world bounds center so its world extents become ([width], [height]) - the
 * Transform panel's Size row - as one undo step.  The bounds center is the pivot, so resizing leaves the
 * Position row's numbers unchanged.
 *
 * @param DrawableId id     The drawable to resize.
 * @param Float      width  The target world x extent.
 * @param Float      height The target world Z (vertical) extent.
 * @return DrawableWorldGeometry? The geometry the resize was planned against, or null when it was refused.
 */
internal fun EditorSession.setDrawableWorldSize(id: DrawableId, width: Float, height: Float): DrawableWorldGeometry? =
	// Scale, though no modal operator ran: the kind names what the transform WAS, not how it was driven.
	commitWorldTransform(id, MeshChange.TransformObjects(listOf(id), MeshOperatorKind.Scale)) { world, bounds ->
		resizedAboutBoundsCenter(world, width, height, bounds)
	}

/**
 * The model [setDrawableWorldSize] would record for the same arguments, unrecorded - the Size row's scrub
 * preview.
 *
 * @param DrawableId id     The drawable to resize.
 * @param Float      width  The target world x extent.
 * @param Float      height The target world Z (vertical) extent.
 * @return PuppetModel? The previewed model, or null when the resize would record nothing.
 */
internal fun EditorSession.previewDrawableWorldSize(id: DrawableId, width: Float, height: Float): PuppetModel? =
	previewWorldTransform(id) { world, bounds -> resizedAboutBoundsCenter(world, width, height, bounds) }