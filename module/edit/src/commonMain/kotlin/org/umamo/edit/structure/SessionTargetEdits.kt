package org.umamo.edit.structure

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.change.PartChange
import org.umamo.edit.change.VisibilityChange
import org.umamo.edit.subtreeTargets

/*
 * Target-aware EditorSession wrappers for renaming, toggling visibility/selectability across
 * selections or subtrees, hiding unselected branches, and unhiding all entities.
 */

/**
 * Flips visibility of [target] and applies the resulting state to all of [targets] as one undo step.
 *
 * @param SelectionTarget      target  The primary target whose visibility flips.
 * @param Set<SelectionTarget> targets All targets receiving the new state.
 */
fun EditorSession.toggleVisibility(target: SelectionTarget, targets: Set<SelectionTarget> = setOf(target)) {
	val newVisible = !model.value.visibilityOf(target)
	val change =
		when (target) {
			is SelectionTarget.Part -> VisibilityChange.Part(target.id, newVisible)
			is SelectionTarget.Drawable -> VisibilityChange.Drawable(target.id, newVisible)
			is SelectionTarget.Deformer -> VisibilityChange.Deformer(target.id, newVisible)
		}
	mutate(change) { model -> model.withSelectionVisibility(targets, newVisible) }
}

/**
 * Renames one [target] to [newName] as a single undo step, dispatching the per-kind change and transform.
 * A blank name (after trimming) is ignored, so an empty commit keeps the old name.
 *
 * @param SelectionTarget target  The entity to rename.
 * @param String          newName The requested new name.
 */
fun EditorSession.rename(target: SelectionTarget, newName: String) {
	val trimmed = newName.trim()

	if (trimmed.isEmpty()) {
		return
	}

	when (target) {
		is SelectionTarget.Part -> mutate(PartChange.Rename(target.id, trimmed)) { model -> model.withPartName(target.id, trimmed) }
		is SelectionTarget.Drawable -> mutate(DrawableChange.Rename(target.id, trimmed)) { model -> model.withDrawableName(target.id, trimmed) }
		is SelectionTarget.Deformer -> mutate(DeformerChange.Rename(target.id, trimmed)) { model -> model.withDeformerName(target.id, trimmed) }
	}
}

/**
 * Flips viewport selectability of [target] and applies the resulting state to all of [targets] as one undo step.
 *
 * @param SelectionTarget      target  The primary target whose selectability flips.
 * @param Set<SelectionTarget> targets All targets receiving the new state.
 */
fun EditorSession.toggleSelectable(target: SelectionTarget, targets: Set<SelectionTarget> = setOf(target)) {
	val newSelectable = !model.value.selectableOf(target)
	val change =
		when (target) {
			is SelectionTarget.Part -> PartChange.SetSelectable(target.id, newSelectable)
			is SelectionTarget.Drawable -> DrawableChange.SetSelectable(target.id, newSelectable)
			is SelectionTarget.Deformer -> DeformerChange.SetSelectable(target.id, newSelectable)
		}
	mutate(change) { model -> model.withSelectionSelectable(targets, newSelectable) }
}

/**
 * Toggles viewport selectability for [target] and its outliner subtree as one undo step.
 *
 * @param SelectionTarget target The subtree root.
 */
fun EditorSession.toggleSelectableSubtree(target: SelectionTarget) {
	toggleSelectable(target, model.value.subtreeTargets(target).toSet())
}

/**
 * Toggles visibility for [target] and its outliner subtree as one undo step.
 *
 * @param SelectionTarget target The subtree root.
 */
fun EditorSession.toggleVisibilitySubtree(target: SelectionTarget) {
	toggleVisibility(target, model.value.subtreeTargets(target).toSet())
}

/**
 * Hides unselected branches (via [unselectedBranches]) as one undo step.
 * No-op when the selection is empty or resolves to nothing.
 */
fun EditorSession.hideUnselected() {
	val branches = model.value.unselectedBranches(selection.value.targets)

	if (branches.isEmpty()) {
		return
	}

	mutate(VisibilityChange.HideUnselected(branches)) { model -> model.withSelectionVisibility(branches.toSet(), false) }
}

/**
 * Shows every hidden part, drawable, and deformer as one undo step without changing selection.
 */
fun EditorSession.unhideAll() {
	val hidden = model.value.hiddenTargets()

	if (hidden.isEmpty()) {
		return
	}

	mutate(VisibilityChange.UnhideAll(hidden)) { model -> model.withSelectionVisibility(hidden.toSet(), true) }
}