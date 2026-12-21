package org.umamo.edit.change

import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId

/** Changes that bind a relation of many objects at once. */
sealed interface RelationChange : Change {
	/**
	 * Gives several objects the binding one of them holds - its parent part, its parent deformer, or one of its
	 * clip masks - as one step.
	 *
	 * @property List<SelectionTarget> targets The objects that took the binding.
	 */
	data class CopyToSelected(val targets: List<SelectionTarget>) : RelationChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.relation.copyToSelected"
	}

	/**
	 * Puts several objects under one parent deformer (Set Parent), or under none (Clear Parent), as one step, each
	 * resting where it rested.
	 *
	 * @property DeformerId?           parentId The deformer they went under, or null when their parent was cleared.
	 * @property List<SelectionTarget> targets  The objects that were re-parented.
	 */
	data class SetParent(val parentId: DeformerId?, val targets: List<SelectionTarget>) : RelationChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (parentId == null) "change.relation.clearParent" else "change.relation.setParent"
	}
}