package org.umamo.edit.structure

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.deformerSelfAndDescendants

/*
 * What Set Parent and Clear Parent act on.  The re-parenting itself keeps each object where it rests, which needs the
 * evaluator :edit cannot see, so the caller lowers these onto the model.
 */

/**
 * The objects a Set Parent or a Clear Parent re-parents.
 *
 * @property DeformerId?      parentId    The deformer they go under, or null to clear their parent.
 * @property List<DrawableId> drawableIds The drawables that move, in model order.
 * @property List<DeformerId> deformerIds The warps and bones that move, in model order.
 * @property Int              heldBack    How many selected deformers stay where they are because the new parent sits inside them.
 */
class ParentingTargets(val parentId: DeformerId?, val drawableIds: List<DrawableId>, val deformerIds: List<DeformerId>, val heldBack: Int) {
	/** Every object that moves, as selection targets: the drawables, then the deformers. */
	val targets: List<SelectionTarget> get() = drawableIds.map { drawableId -> SelectionTarget.Drawable(drawableId) } + deformerIds.map { deformerId -> SelectionTarget.Deformer(deformerId) }
}

/**
 * What Set Parent would do: put every other selected drawable, warp, and bone directly under the active item, which
 * must be a warp or a bone.  An object already under it is left out.  A deformer the active one sits inside cannot go
 * under it and is held back; with only such deformers selected the targets move nothing and still say how many, so
 * the rigger is told why.
 *
 * @return ParentingTargets? The targets, or null outside Object mode, when the active item is no deformer, or when
 *   nothing else selected could go under it.
 */
fun EditorSession.setParentTargets(): ParentingTargets? {
	if (mode.value != EditorMode.Object) {
		return null
	}

	val current = model.value
	val chosen = selection.value
	val parentId = (chosen.active as? SelectionTarget.Deformer)?.id?.takeIf { activeId -> current.deformerById.containsKey(activeId) } ?: return null
	val drawableIds = current.drawables.filter { drawable -> SelectionTarget.Drawable(drawable.id) in chosen.targets && drawable.parentDeformerId != parentId }.map { drawable -> drawable.id }
	val candidates = current.deformers.filter { deformer -> deformer.id != parentId && SelectionTarget.Deformer(deformer.id) in chosen.targets && deformer.parent != parentId }
	val (around, movable) = candidates.partition { deformer -> parentId in current.deformerSelfAndDescendants(deformer.id) }

	if (drawableIds.isEmpty() && movable.isEmpty() && around.isEmpty()) {
		return null
	}

	return ParentingTargets(parentId, drawableIds, movable.map(Deformer::id), around.size)
}

/**
 * What Clear Parent would do: put every selected drawable, warp, and bone that has a parent deformer at the root.
 *
 * @return ParentingTargets? The targets, or null outside Object mode or when nothing selected has a parent deformer.
 */
fun EditorSession.clearParentTargets(): ParentingTargets? {
	if (mode.value != EditorMode.Object) {
		return null
	}

	val current = model.value
	val targets = selection.value.targets
	val drawableIds = current.drawables.filter { drawable -> SelectionTarget.Drawable(drawable.id) in targets && drawable.parentDeformerId != null }.map { drawable -> drawable.id }
	val deformerIds = current.deformers.filter { deformer -> SelectionTarget.Deformer(deformer.id) in targets && deformer.parent != null }.map { deformer -> deformer.id }

	return if (drawableIds.isEmpty() && deformerIds.isEmpty()) null else ParentingTargets(null, drawableIds, deformerIds, heldBack = 0)
}