package org.umamo.edit.change

import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId

/** Changes that bind a relation of many objects at once. */
sealed interface RelationChange : Change {
	/**
	 * Copies one object's binding (parent part, parent deformer, or clip mask) onto several objects.
	 *
	 * @property List<SelectionTarget> targets The objects that took the binding.
	 */
	data class CopyToSelected(val targets: List<SelectionTarget>) : RelationChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.relation.copyToSelected"
	}

	/**
	 * Reparents several objects under [parentId] (or clears their parent when null), preserving rest positions.
	 *
	 * @property DeformerId?           parentId The deformer they went under, or null when their parent was cleared.
	 * @property List<SelectionTarget> targets  The objects that were re-parented.
	 */
	data class SetParent(val parentId: DeformerId?, val targets: List<SelectionTarget>) : RelationChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = if (parentId == null) "change.relation.clearParent" else "change.relation.setParent"
	}
}