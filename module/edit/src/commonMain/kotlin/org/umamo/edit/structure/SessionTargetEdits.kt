package org.umamo.edit.structure

import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.DrawableChange
import org.umamo.edit.change.PartChange
import org.umamo.edit.change.VisibilityChange
import org.umamo.edit.subtreeTargets

/*
 * Target-aware convenience edits on an EditorSession, each one undo step: an entity (part/drawable/deformer) is
 * renamed, or toggled with others following it - the rest of a selection, or its outliner subtree (a Blender-style
 * Shift+Click on an outliner restriction icon).  These dispatch the right Change + transform per target kind so call
 * sites (the outliner's per-row eye and inline rename) stay a thin one-liner.  Hide Unselected and Unhide All act on
 * the whole document.
 */

/**
 * Toggles the visibility of [target] and gives the rest of [targets] the state it gets, so that a mixed set ends up
 * alike, as one undo step.
 *
 * @param SelectionTarget      target  The entity whose eyeball to flip.
 * @param Set<SelectionTarget> targets Everything that is to end up as [target] does.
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
 * Toggles the viewport selectability of [target] and gives the rest of [targets] the state it gets, so that a mixed set
 * ends up alike, as one undo step.
 *
 * @param SelectionTarget      target  The entity whose selectability to flip.
 * @param Set<SelectionTarget> targets Everything that is to end up as [target] does.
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
 * Toggles viewport selectability for [target] and its whole outliner subtree as one undo step (a Blender-style
 * Shift+Click).
 *
 * @param SelectionTarget target The clicked subtree root.
 */
fun EditorSession.toggleSelectableSubtree(target: SelectionTarget) {
	toggleSelectable(target, model.value.subtreeTargets(target).toSet())
}

/**
 * Toggles visibility for [target] and its whole outliner subtree as one undo step, like the selectable variant: a
 * part's sub-parts and drawables, or a deformer's nested deformers.
 *
 * @param SelectionTarget target The clicked subtree root.
 */
fun EditorSession.toggleVisibilitySubtree(target: SelectionTarget) {
	toggleVisibility(target, model.value.subtreeTargets(target).toSet())
}

/**
 * Hides everything outside the current selection as one undo step, each unselected branch at its topmost part
 * or drawable and each unselected deformer left shown (see unselectedBranches).  An empty selection, or one that
 * no longer resolves, records nothing.
 */
fun EditorSession.hideUnselected() {
	val branches = model.value.unselectedBranches(selection.value.targets)

	if (branches.isEmpty()) {
		return
	}

	mutate(VisibilityChange.HideUnselected(branches)) { model -> model.withSelectionVisibility(branches.toSet(), false) }
}

/**
 * Turns on every part's, drawable's, and deformer's eye as one undo step, leaving the selection alone.  Nothing
 * hidden records nothing.
 */
fun EditorSession.unhideAll() {
	val hidden = model.value.hiddenTargets()

	if (hidden.isEmpty()) {
		return
	}

	mutate(VisibilityChange.UnhideAll(hidden)) { model -> model.withSelectionVisibility(hidden.toSet(), true) }
}