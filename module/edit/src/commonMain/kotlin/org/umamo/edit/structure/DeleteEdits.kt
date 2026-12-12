package org.umamo.edit.structure

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.Change
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.change.PartChange
import org.umamo.edit.property.rebound
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.withDerivedRenderRoot

/*
 * Entity deletion over the org tree.  Removing a drawable, a deformer, or a part scrubs every dangling
 * reference so no later code dereferences a deleted id.  Deleting an art mesh is the only inherently
 * destructive case; deleting a deformer "unwraps" it (its sub-deformers and bound meshes re-home to its
 * parent); deleting a part is either a cascade (the part and its whole subtree) or an ungroup (the folder
 * only, contents spliced up into its parent).  Org-tree edits re-derive the render order.
 */

/**
 * A copy of this deformer re-nested under [newParent] in the transform hierarchy (used to re-home orphans).
 *
 * @param DeformerId? newParent The new parent deformer, or null for a root.
 * @return Deformer The re-nested copy.
 */
private fun Deformer.reparentedTo(newParent: DeformerId?): Deformer =
	when (this) {
		is Deformer.Warp -> copy(parent = newParent)
		is Deformer.Rotation -> copy(parent = newParent)
	}

/**
 * A copy of this deformer re-bound to the organizational part [newPart] (or null to clear a dangling ref).
 *
 * @param PartId? newPart The part to bind to, or null to clear the binding.
 * @return Deformer The re-bound copy.
 */
private fun Deformer.reboundToPart(newPart: PartId?): Deformer =
	when (this) {
		is Deformer.Warp -> copy(partId = newPart)
		is Deformer.Rotation -> copy(partId = newPart)
	}

/**
 * Returns a copy of [this] with every drawable in [ids] removed and every reference to them scrubbed.  A
 * drawable's `textureSourceId` is left alone: it keys the atlas page mapping rather than naming a live
 * drawable, so a copy keeps its art when its source goes.  The render order is NOT re-derived here - the
 * caller does that once it has finished its structural changes.
 *
 * @param Set<DrawableId> ids The drawables to delete.
 * @return PuppetModel The model with those drawables and their references gone.
 */
internal fun PuppetModel.removingDrawables(ids: Set<DrawableId>): PuppetModel {
	if (ids.isEmpty()) {
		return this
	}

	val remaining =
		drawables.filterNot { drawable -> drawable.id in ids }
			.map { drawable ->
				val cleanedMasks = drawable.maskedBy.filterNot { maskId -> maskId in ids }
				if (cleanedMasks.size != drawable.maskedBy.size) drawable.copy(maskedBy = cleanedMasks) else drawable
			}
	val cleanedGlues = glues.filterNot { glue -> glue.meshA in ids || glue.meshB in ids }
	val cleanedRoot = rootChildren.filterNot { child -> child is OrgChild.Drawable && child.id in ids }
	val cleanedParts =
		parts.map { part ->
			val kids = part.children.filterNot { child -> child is OrgChild.Drawable && child.id in ids }
			val masks = part.composite.maskedBy.filterNot { maskId -> maskId in ids }

			if (kids.size == part.children.size && masks.size == part.composite.maskedBy.size) {
				part
			} else {
				part.copy(children = kids, composite = part.composite.copy(maskedBy = masks))
			}
		}

	return copy(drawables = remaining, glues = cleanedGlues, rootChildren = cleanedRoot, parts = cleanedParts)
}

/**
 * These parts with every id in [deleted] taken out of their composites' part masks.
 *
 * @param Set<PartId> deleted The parts being deleted.
 * @return List The parts, each the same instance when it named none of them.
 */
private fun List<Part>.withPartMasksRemoved(deleted: Set<PartId>): List<Part> =
	map { part ->
		val masks = part.composite.maskedByParts.filterNot { maskId -> maskId in deleted }
		if (masks.size == part.composite.maskedByParts.size) part else part.copy(composite = part.composite.copy(maskedByParts = masks))
	}

/**
 * These parts with the dissolved part [dissolved] replaced, in every composite that masks by it, by its own
 * direct children - child parts as part masks, child drawables as drawable masks - so ungrouping a folder
 * keeps the coverage it gave.  A part never takes itself as a mask, and a mask already present is not added
 * twice.
 *
 * @param Part dissolved The part an ungroup dissolves.
 * @return List The parts, each the same instance when it did not mask by [dissolved].
 */
private fun List<Part>.withPartMaskUngrouped(dissolved: Part): List<Part> =
	map { part ->
		if (dissolved.id !in part.composite.maskedByParts) {
			return@map part
		}

		val childParts = dissolved.children.filterIsInstance<OrgChild.Part>().map { child -> child.id }.filter { childId -> childId != part.id }
		val childDrawables = dissolved.children.filterIsInstance<OrgChild.Drawable>().map { child -> child.id }
		val partMasks = (part.composite.maskedByParts.flatMap { maskId -> if (maskId == dissolved.id) childParts else listOf(maskId) }).distinct()
		val drawableMasks = (part.composite.maskedBy + childDrawables).distinct()
		part.copy(composite = part.composite.copy(maskedByParts = partMasks, maskedBy = drawableMasks))
	}

/**
 * Returns a copy of [this] with the single drawable [id] deleted (mask / glue / tree references scrubbed,
 * render order re-derived).  A no-op (no such drawable) returns the same instance.
 *
 * @param DrawableId id The drawable to delete.
 * @return PuppetModel The model without that drawable, or [this] if it was absent.
 */
fun PuppetModel.withDrawableDeleted(id: DrawableId): PuppetModel {
	if (drawables.none { it.id == id }) {
		return this
	}

	return removingDrawables(setOf(id)).withDerivedRenderRoot()
}

/**
 * Returns a copy of [this] with the deformer [id] deleted by unwrapping it: Its child deformers and the
 * drawables it deformed re-home to its own parent (null = an armature root), so removing a transform
 * wrapper never deletes art.  The org tree is untouched, so the render order is unchanged.
 *
 * @param DeformerId id                      The deformer to delete.
 * @param Map        localPositionsByDrawable The bases of the re-homed drawables that keep their place.
 * @return PuppetModel The model without that deformer, or [this] if it was absent.
 */
fun PuppetModel.withDeformerDeleted(id: DeformerId, localPositionsByDrawable: Map<DrawableId, FloatArray>): PuppetModel {
	val deformer = deformers.firstOrNull { it.id == id } ?: return this
	val grandParent = deformer.parent
	val updatedDeformers =
		deformers.filter { it.id != id }
			.map { other -> if (other.parent == id) other.reparentedTo(grandParent) else other }
	val deletedAlone = setOf(id)
	val deletedAndNewParent = setOfNotNull(id, grandParent)
	val updatedDrawables =
		drawables.map { drawable ->
			if (drawable.parentDeformerId == id) {
				drawable.rebound(grandParent, localPositionsByDrawable[drawable.id]).withoutInfluencesOf(deletedAndNewParent)
			} else {
				drawable.withoutInfluencesOf(deletedAlone)
			}
		}

	return copy(deformers = updatedDeformers, drawables = updatedDrawables)
}

/**
 * This drawable with its skin's influences of the given deformers dropped: Their weight goes back to the parent,
 * and a skin left with no influence goes with them.
 *
 * @param Set<DeformerId> deformerIds The deformers whose influences are dropped.
 * @return Drawable The drawable, or this instance when its skin names none of them.
 */
private fun Drawable.withoutInfluencesOf(deformerIds: Set<DeformerId>): Drawable {
	val binding = skin ?: return this
	val kept = binding.influences.filterNot { influence -> influence.deformerId in deformerIds }

	if (kept.size == binding.influences.size) {
		return this
	}

	return copy(skin = if (kept.isEmpty()) null else SkinBinding(kept))
}

/**
 * The set of part ids in [id]'s org-tree subtree (the part itself plus every descendant part).
 *
 * @param PartId id The part at the top of the subtree.
 * @return Set<PartId> That part's id and every descendant part's.
 */
private fun PuppetModel.partSubtreeIds(id: PartId): Set<PartId> {
	val partById = parts.associateBy { it.id }
	val subtree = LinkedHashSet<PartId>()
	val stack = ArrayDeque<PartId>()
	stack.add(id)

	while (stack.isNotEmpty()) {
		val next = stack.removeLast()

		if (!subtree.add(next)) {
			continue
		}

		partById[next]?.children?.forEach { child ->
			if (child is OrgChild.Part) {
				stack.add(child.id)
			}
		}
	}

	return subtree
}

/**
 * Returns a copy of [this] with the part [id] deleted: a [cascade] removes the whole subtree and every
 * drawable under it, while an ungroup (cascade false) dissolves only the folder, splicing its children into
 * its parent in place so nothing is destroyed.
 *
 * @param PartId id The part to delete.
 * @param Boolean cascade True to delete the subtree, false to ungroup (keep contents, splice them up).
 * @return PuppetModel The model with the part deleted, or [this] if it was absent.
 */
fun PuppetModel.withPartDeleted(id: PartId, cascade: Boolean): PuppetModel {
	val part = parts.firstOrNull { it.id == id } ?: return this
	val partRef = OrgChild.Part(id)
	// The deleted part's parent (where ungrouped contents land / dangling deformer bindings fall back to).
	val grandParentId = parts.firstOrNull { partRef in it.children }?.id

	return if (cascade) {
		val subtree = partSubtreeIds(id)
		val doomedDrawables =
			parts.filter { it.id in subtree }
				.flatMap { it.children }
				.filterIsInstance<OrgChild.Drawable>()
				.map { it.id }
				.toSet()
		// Drop the subtree parts; detach the part ref from wherever it sits (root or its parent).
		val remainingParts =
			parts.filterNot { it.id in subtree }
				.map { candidate -> if (partRef in candidate.children) candidate.copy(children = candidate.children - partRef) else candidate }
				.withPartMasksRemoved(subtree)
		val cleanedRoot = rootChildren.filter { it != partRef }
		// A deformer's organizational partId may point into the deleted subtree; clear it so nothing dangles.
		val cleanedDeformers =
			deformers.map { deformer ->
				if (deformer.partId != null && deformer.partId in subtree) deformer.reboundToPart(null) else deformer
			}
		copy(parts = remainingParts, rootChildren = cleanedRoot, deformers = cleanedDeformers)
			.removingDrawables(doomedDrawables)
			.copy(rootPartId = if (rootPartId != null && rootPartId in subtree) null else rootPartId)
			.withDerivedRenderRoot()
	} else {
		/**
		 * Ungroups: replaces the part's reference with the part's own children, in place, wherever it sits.
		 *
		 * @param List<OrgChild> children The child list to rewrite.
		 * @return List<OrgChild> The rewritten list.
		 */
		fun splice(children: List<OrgChild>): List<OrgChild> = children.flatMap { if (it == partRef) part.children else listOf(it) }
		val cleanedRoot = splice(rootChildren)
		val remainingParts = parts.filterNot { it.id == id }.map { it.copy(children = splice(it.children)) }.withPartMaskUngrouped(part)
		val cleanedDeformers = deformers.map { deformer -> if (deformer.partId == id) deformer.reboundToPart(grandParentId) else deformer }
		copy(
			parts = remainingParts,
			rootChildren = cleanedRoot,
			deformers = cleanedDeformers,
			rootPartId = if (rootPartId == id) grandParentId else rootPartId,
		).withDerivedRenderRoot()
	}
}

/**
 * Deletes the drawable [id] as one undo step.  A no-op records nothing.
 *
 * @param DrawableId id The drawable to delete.
 */
fun EditorSession.deleteDrawable(id: DrawableId) {
	commitDeletion(DrawableChange.Delete(id), model.value.withDrawableDeleted(id))
}

/**
 * Deletes the deformer [id] (unwrapping it - children re-home to its parent) as one undo step.
 *
 * Keeping the re-homed children where they rest needs the evaluator, which :edit cannot see, so the caller hands
 * [rehome], which takes the unwrapped model - every child re-pointed to the parent, its numbers untouched - and
 * answers it with the children re-expressed.
 *
 * @param DeformerId id     The deformer to delete.
 * @param Function1  rehome The unwrapped model with its re-homed children kept in place.
 */
fun EditorSession.deleteDeformer(id: DeformerId, rehome: (unwrapped: PuppetModel) -> PuppetModel) {
	val current = model.value
	val unwrapped = current.withDeformerDeleted(id, emptyMap())

	commitDeletion(DeformerChange.Delete(id), if (unwrapped === current) current else rehome(unwrapped))
}

/**
 * Deletes the part [id] as one undo step: a cascade (subtree) when [cascade], else an ungroup (contents spliced up).
 *
 * @param PartId id The part to delete.
 * @param Boolean cascade True to delete the subtree, false to ungroup.
 */
fun EditorSession.deletePart(id: PartId, cascade: Boolean) {
	commitDeletion(PartChange.Delete(id, cascade), model.value.withPartDeleted(id, cascade))
}

/**
 * Records a deletion as one undo step, with the object selection kept to what the model still holds
 * ([Selection.prunedTo]), so nothing deleted stays selected.  A model that deleted nothing records nothing.
 *
 * @param Change change The edit descriptor.
 * @param PuppetModel deleted The model after the deletion.
 * @return Boolean True when a step was recorded.
 */
private fun EditorSession.commitDeletion(change: Change, deleted: PuppetModel): Boolean {
	if (deleted === model.value) {
		return false
	}

	commitStep(change, model = deleted, selection = selection.value.prunedTo(deleted))

	return true
}

/**
 * Returns a copy of [this] with every drawable in [ids] deleted (mask / glue / tree references scrubbed, render
 * order re-derived once).  With none of them present it returns the same instance.
 *
 * @param Set<DrawableId> ids The drawables to delete.
 * @return PuppetModel The model without those drawables, or [this] if it held none of them.
 */
fun PuppetModel.withDrawablesDeleted(ids: Set<DrawableId>): PuppetModel {
	if (drawables.none { drawable -> drawable.id in ids }) {
		return this
	}

	return removingDrawables(ids).withDerivedRenderRoot()
}

/**
 * What Object mode's Delete acts on.
 *
 * @property List<DrawableId> drawableIds The selected drawables, in model order.
 * @property List<DeformerId> deformerIds The selected warps and bones, in model order.
 */
class DeletionTargets(val drawableIds: List<DrawableId>, val deformerIds: List<DeformerId>)

/**
 * What Delete would delete: the selected drawables, warps, and bones, in Object mode.  A selected part is left
 * alone, as Duplicate leaves it: a part is deleted from its Outliner row, which says whether its contents go with it.
 *
 * @return DeletionTargets? The targets, or null outside Object mode or with nothing of those kinds selected.
 */
fun EditorSession.deletionTargets(): DeletionTargets? {
	if (mode.value != EditorMode.Object) {
		return null
	}

	val current = model.value
	val targets = selection.value.targets
	val drawableIds = current.drawables.filter { drawable -> SelectionTarget.Drawable(drawable.id) in targets }.map { drawable -> drawable.id }
	val deformerIds = current.deformers.filter { deformer -> SelectionTarget.Deformer(deformer.id) in targets }.map { deformer -> deformer.id }

	return if (drawableIds.isEmpty() && deformerIds.isEmpty()) null else DeletionTargets(drawableIds, deformerIds)
}

/**
 * Commits a deletion of several objects as ONE undo step, with what was deleted gone from the selection.  Keeping
 * what the deleted deformers carried where it rests needs the evaluator, which :edit cannot see, so the caller
 * computes the model and this records it.
 *
 * @param DrawableChange.DeleteObjects change The edit descriptor.
 * @param PuppetModel deleted The model with the objects deleted and what they carried kept in place.
 * @return Boolean True when a step was recorded.
 */
fun EditorSession.commitObjectDelete(change: DrawableChange.DeleteObjects, deleted: PuppetModel): Boolean = commitDeletion(change, deleted)

/**
 * Deletes the entity named by [target] as one undo step.  [cascade] applies only to a part (a drawable or a
 * deformer ignores it - a deformer always unwraps).
 *
 * @param SelectionTarget target  The entity to delete.
 * @param Boolean         cascade For a part, true to delete the subtree, false to ungroup; ignored otherwise.
 * @param Function1       rehome  For a deformer, the unwrapped model with its re-homed children kept in place (see
 *                                [deleteDeformer]); ignored otherwise.
 */
fun EditorSession.deleteTarget(target: SelectionTarget, cascade: Boolean, rehome: (unwrapped: PuppetModel) -> PuppetModel) {
	when (target) {
		is SelectionTarget.Part -> deletePart(target.id, cascade)
		is SelectionTarget.Drawable -> deleteDrawable(target.id)
		is SelectionTarget.Deformer -> deleteDeformer(target.id, rehome)
	}
}