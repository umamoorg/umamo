package org.umamo.edit.structure

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel

/*
 * Outliner drop resolution over the org tree (parts and drawables) and deformer armature.
 * Shared by both drop indicators and dispatch; tree mutations live in StructureEdits.kt.
 */

/**
 * A resolved outliner drop action and whether the UI should expand the target row afterwards.
 */
sealed interface OutlinerDrop {
	/** True when the UI should expand the drop-target row after applying the move. */
	val expandTarget: Boolean

	/** Re-home a deformer in the armature's nesting hierarchy. */
	data class MoveDeformer(
		val id: DeformerId,
		val newParentId: DeformerId?,
		val beforeId: DeformerId?,
		override val expandTarget: Boolean,
	) : OutlinerDrop

	/** Re-home an org child (a part or drawable) in the organizational tree. */
	data class MoveOrgChild(
		val child: OrgChild,
		val newParentId: PartId?,
		val before: OrgChild?,
		override val expandTarget: Boolean,
	) : OutlinerDrop
}

/**
 * Returns the drop band for dragging [dragged] onto [target] at row fraction [fraction], or null if disallowed.
 * Used by both drop indicators and dispatch.
 *
 * @param SelectionTarget dragged  The entity being dragged.
 * @param SelectionTarget target   The entity under the pointer.
 * @param Float           fraction The pointer's 0..1 position down the target row.
 * @return RowDropBand? The resolved band, or null when the drop is not allowed.
 */
fun outlinerDropBandFor(dragged: SelectionTarget, target: SelectionTarget, fraction: Float): RowDropBand? {
	// Deformers reorder only within the armature; org children (parts / drawables) only within the org tree,
	// so a cross-domain drop is never valid.
	if ((dragged is SelectionTarget.Deformer) != (target is SelectionTarget.Deformer)) {
		return null
	}

	return when (target) {
		// A part (and a deformer, which also nests) gets a wider middle "into" band; before / after reorder.
		is SelectionTarget.Part, is SelectionTarget.Deformer -> {
			when {
				fraction < 0.33f -> RowDropBand.Before
				fraction > 0.66f -> RowDropBand.After
				else -> RowDropBand.Into
			}
		}

		// A drawable has no children, so drops next to it reorder siblings (including cross-kind interleaving allowed by Cubism).
		is SelectionTarget.Drawable -> {
			if (fraction >= 0.5f) RowDropBand.After else RowDropBand.Before
		}
	}
}

/**
 * This selection target as an [OrgChild] (a part or drawable), or null for a deformer (not in the org tree).
 *
 * @return OrgChild? The org-tree child, or null.
 */
fun SelectionTarget.asOrgChild(): OrgChild? =
	when (this) {
		is SelectionTarget.Part -> OrgChild.Part(id)
		is SelectionTarget.Drawable -> OrgChild.Drawable(id)
		is SelectionTarget.Deformer -> null
	}

/**
 * The org child [child]'s sibling list - its owning part's children, or the root level when it is top-level.
 *
 * @param OrgChild child The org child to look up.
 * @return List<OrgChild> The list that holds it.
 */
private fun PuppetModel.orgSiblingsOf(child: OrgChild): List<OrgChild> {
	val parent = parts.firstOrNull { child in it.children }

	return parent?.children ?: rootChildren
}

/**
 * The id of the part owning [child], or null when it is at the top level.
 *
 * @param OrgChild child The org child to look up.
 * @return PartId? The owning part's id, or null at the top level.
 */
private fun PuppetModel.orgParentOf(child: OrgChild): PartId? =
	parts.firstOrNull { child in it.children }?.id

/**
 * The org child after [child] among its siblings once [moving] is lifted out, or null when [child] is then
 * last (append).  The move detaches [moving] before it inserts, so an anchor on [moving] itself would
 * not be found and would append.
 *
 * @param OrgChild child  The child to look after.
 * @param OrgChild moving The child being moved, which is left out.
 * @return OrgChild? The next sibling, or null when there is none.
 */
private fun PuppetModel.orgSiblingAfter(child: OrgChild, moving: OrgChild): OrgChild? {
	val siblings = orgSiblingsOf(child) - moving

	return siblings.getOrNull(siblings.indexOf(child) + 1)
}

/**
 * The deformer [id]'s parent in the nesting hierarchy, or null when it is an armature root.
 *
 * @param DeformerId id The deformer to look up.
 * @return DeformerId? The parent's id, or null for a root.
 */
private fun PuppetModel.deformerParentOf(id: DeformerId): DeformerId? =
	deformers.firstOrNull { it.id == id }?.parent

/**
 * The deformer after [id] among its same-parent siblings (list order) once [moving] is lifted out, or null when last.
 *
 * @param DeformerId id     The deformer to look after.
 * @param DeformerId moving The deformer being moved, which is left out.
 * @return DeformerId? The next sibling's id, or null when there is none.
 */
private fun PuppetModel.deformerSiblingAfter(id: DeformerId, moving: DeformerId): DeformerId? {
	val parent = deformerParentOf(id)
	val siblings = deformers.filter { it.parent == parent && it.id != moving }.map { it.id }

	return siblings.getOrNull(siblings.indexOf(id) + 1)
}

/**
 * Resolves dropping [dragged] onto [target] at [fraction] into a concrete move using [outlinerDropBandFor].
 *
 * @param SelectionTarget dragged  The entity being dragged.
 * @param SelectionTarget target   The entity under the pointer.
 * @param Float           fraction The pointer's 0..1 position down the target row.
 * @return OutlinerDrop? The move to dispatch, or null when the drop does nothing.
 */
fun PuppetModel.resolveOutlinerDrop(dragged: SelectionTarget, target: SelectionTarget, fraction: Float): OutlinerDrop? {
	val band = outlinerDropBandFor(dragged, target, fraction) ?: return null

	// Deformers move within the armature only.
	if (dragged is SelectionTarget.Deformer && target is SelectionTarget.Deformer) {
		return when (band) {
			RowDropBand.Before -> {
				OutlinerDrop.MoveDeformer(dragged.id, deformerParentOf(target.id), beforeId = target.id, expandTarget = false)
			}

			RowDropBand.After -> {
				OutlinerDrop.MoveDeformer(dragged.id, deformerParentOf(target.id), beforeId = deformerSiblingAfter(target.id, dragged.id), expandTarget = false)
			}

			RowDropBand.Into -> {
				OutlinerDrop.MoveDeformer(dragged.id, target.id, beforeId = null, expandTarget = true)
			}
		}
	}

	// Org children (parts / drawables): one move covers reparent, reorder, and cross-kind interleave.
	val draggedChild = dragged.asOrgChild() ?: return null
	val targetChild = target.asOrgChild() ?: return null

	return when (band) {
		RowDropBand.Before -> {
			OutlinerDrop.MoveOrgChild(draggedChild, orgParentOf(targetChild), before = targetChild, expandTarget = false)
		}

		RowDropBand.After -> {
			OutlinerDrop.MoveOrgChild(draggedChild, orgParentOf(targetChild), before = orgSiblingAfter(targetChild, draggedChild), expandTarget = false)
		}

		RowDropBand.Into -> {
			if (target is SelectionTarget.Part) {
				OutlinerDrop.MoveOrgChild(draggedChild, target.id, before = null, expandTarget = true)
			} else {
				// Unreachable given outlinerDropBandFor never emits Into for drawables.
				null
			}
		}
	}
}

/**
 * Applies a resolved outliner drop as one undo step, dispatching to the matching structure edit.
 *
 * @param OutlinerDrop drop The resolved move.
 */
fun EditorSession.applyOutlinerDrop(drop: OutlinerDrop) {
	when (drop) {
		is OutlinerDrop.MoveDeformer -> moveDeformer(drop.id, drop.newParentId, drop.beforeId)
		is OutlinerDrop.MoveOrgChild -> moveOrgChild(drop.child, drop.newParentId, drop.before)
	}
}