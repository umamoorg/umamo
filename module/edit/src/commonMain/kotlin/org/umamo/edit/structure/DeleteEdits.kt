package org.umamo.edit.structure

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.Change
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.change.PartChange
import org.umamo.edit.property.rebound
import org.umamo.edit.property.withoutInfluencesOf
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.withDerivedRenderRoot

/*
 * Entity deletion over the org tree with reference scrubbing: drawables are removed outright,
 * deformers unwrap to their parent, and parts either cascade-delete or ungroup in place.
 */

/**
 * Returns a copy re-nested under [newParent] in the deformer hierarchy.
 *
 * @param DeformerId? newParent New parent deformer, or null for a root.
 * @return Deformer The re-nested copy.
 */
private fun Deformer.reparentedTo(newParent: DeformerId?): Deformer =
	when (this) {
		is Deformer.Warp -> copy(parent = newParent)
		is Deformer.Rotation -> copy(parent = newParent)
	}

/**
 * Returns a copy re-bound to organizational part [newPart] (or null to clear).
 *
 * @param PartId? newPart New owning part, or null.
 * @return Deformer The re-bound copy.
 */
private fun Deformer.reboundToPart(newPart: PartId?): Deformer =
	when (this) {
		is Deformer.Warp -> copy(partId = newPart)
		is Deformer.Rotation -> copy(partId = newPart)
	}

/**
 * Removes [ids] from drawables and scrubs mask, glue, and org-tree references.
 * Leaves textureSourceId intact so copies keep their atlas mapping; caller re-derives renderRoot.
 *
 * @param Set<DrawableId> ids Drawable ids to remove.
 * @return PuppetModel The updated model.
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
 * Removes [deleted] ids from each part's composite part-mask list.
 *
 * @param Set<PartId> deleted Deleted part ids.
 * @return List The updated part list.
 */
private fun List<Part>.withPartMasksRemoved(deleted: Set<PartId>): List<Part> =
	map { part ->
		val masks = part.composite.maskedByParts.filterNot { maskId -> maskId in deleted }
		if (masks.size == part.composite.maskedByParts.size) part else part.copy(composite = part.composite.copy(maskedByParts = masks))
	}

/**
 * Replaces references to [dissolved] in composite part masks with its direct children.
 *
 * @param Part dissolved The ungrouped part.
 * @return List The updated part list.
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
 * Deletes drawable [id], scrubs its references, and re-derives renderRoot.
 *
 * @param DrawableId id The drawable id.
 * @return PuppetModel The updated model, or [this] if absent.
 */
fun PuppetModel.withDrawableDeleted(id: DrawableId): PuppetModel {
	if (drawables.none { it.id == id }) {
		return this
	}

	return removingDrawables(setOf(id)).withDerivedRenderRoot()
}

/**
 * Unwraps deformer [id]: re-homes its child deformers and drawables to its parent and drops skin
 * influences targeting it.
 *
 * @param DeformerId id                       The deformer id.
 * @param Map        localPositionsByDrawable Replacement bases for re-homed drawables keeping their rest placement.
 * @return PuppetModel The updated model, or [this] if absent.
 */
fun PuppetModel.withDeformerDeleted(id: DeformerId, localPositionsByDrawable: Map<DrawableId, FloatArray>): PuppetModel {
	val deformer = deformers.firstOrNull { it.id == id } ?: return this
	val grandParent = deformer.parent
	val updatedDeformers =
		deformers.filter { it.id != id }
			.map { other -> if (other.parent == id) other.reparentedTo(grandParent) else other }
	val deleted = setOf(id)
	val updatedDrawables =
		drawables.map { drawable ->
			val unweighted = drawable.withoutInfluencesOf(deleted)

			// Rebound also drops any skin influence matching the new parent.
			if (drawable.parentDeformerId == id) unweighted.rebound(grandParent, localPositionsByDrawable[drawable.id]) else unweighted
		}

	return copy(deformers = updatedDeformers, drawables = updatedDrawables)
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
 * Deletes part [id] by either cascade-removing its subtree or ungrouping its children into its parent.
 *
 * @param PartId  id      The part id.
 * @param Boolean cascade True to delete the subtree, false to ungroup.
 * @return PuppetModel The updated model, or [this] if absent.
 */
fun PuppetModel.withPartDeleted(id: PartId, cascade: Boolean): PuppetModel {
	val part = parts.firstOrNull { it.id == id } ?: return this
	val partRef = OrgChild.Part(id)
	val grandParentId = parts.firstOrNull { partRef in it.children }?.id

	return if (cascade) {
		val subtree = partSubtreeIds(id)
		val doomedDrawables =
			parts.filter { it.id in subtree }
				.flatMap { it.children }
				.filterIsInstance<OrgChild.Drawable>()
				.map { it.id }
				.toSet()
		val remainingParts =
			parts.filterNot { it.id in subtree }
				.map { candidate -> if (partRef in candidate.children) candidate.copy(children = candidate.children - partRef) else candidate }
				.withPartMasksRemoved(subtree)
		val cleanedRoot = rootChildren.filter { it != partRef }
		// Clear organizational partId references pointing into the deleted subtree.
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
 * Deletes deformer [id] (unwrapping children to its parent) as one undo step.
 *
 * @param DeformerId id     The deformer id.
 * @param Function1  rehome Re-expresses re-homed children in place on the unwrapped model.
 */
fun EditorSession.deleteDeformer(id: DeformerId, rehome: (unwrapped: PuppetModel) -> PuppetModel) {
	val current = model.value
	val unwrapped = current.withDeformerDeleted(id, emptyMap())

	commitDeletion(DeformerChange.Delete(id), if (unwrapped === current) current else rehome(unwrapped))
}

/**
 * Deletes part [id] as one undo step.
 *
 * @param PartId  id      The part id.
 * @param Boolean cascade True to delete the subtree, false to ungroup.
 */
fun EditorSession.deletePart(id: PartId, cascade: Boolean) {
	commitDeletion(PartChange.Delete(id, cascade), model.value.withPartDeleted(id, cascade))
}

/**
 * Records a deletion as one undo step, pruning the object selection to surviving entities.
 *
 * @param Change      change  The edit descriptor.
 * @param PuppetModel deleted The model after deletion.
 * @return Boolean True if a step was recorded.
 */
fun EditorSession.commitDeletion(change: Change, deleted: PuppetModel): Boolean {
	if (deleted === model.value) {
		return false
	}

	commitStep(change, model = deleted, selection = selection.value.prunedTo(deleted))

	return true
}

/**
 * Deletes all drawables in [ids], scrubs references, and re-derives renderRoot once.
 *
 * @param Set<DrawableId> ids Drawable ids to delete.
 * @return PuppetModel The updated model, or [this] if none were present.
 */
fun PuppetModel.withDrawablesDeleted(ids: Set<DrawableId>): PuppetModel {
	if (drawables.none { drawable -> drawable.id in ids }) {
		return this
	}

	return removingDrawables(ids).withDerivedRenderRoot()
}

/**
 * Selected entities targeted by Object-mode Delete.
 *
 * @property List<DrawableId> drawableIds Selected drawables, in model order.
 * @property List<DeformerId> deformerIds Selected warps and bones, in model order.
 */
class DeletionTargets(val drawableIds: List<DrawableId>, val deformerIds: List<DeformerId>)

/**
 * Returns the selected drawables, warps, and bones in Object mode, or null if none apply.
 * Parts are excluded because they must be deleted with an explicit cascade/ungroup choice.
 *
 * @return DeletionTargets? The deletion targets, or null.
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