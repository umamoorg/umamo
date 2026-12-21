package org.umamo.edit.change

import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId

/** Changes to an object's Parts-panel eye, for one object or for many at once. */
sealed interface VisibilityChange : Change {
	/**
	 * Toggles a part's eye.  Cascades at render time (hiding a part hides its subtree), but the stored change
	 * is just this one part's flag.
	 *
	 * @property PartId  id      The part whose visibility changed.
	 * @property Boolean visible The new visibility.
	 */
	data class Part(val id: PartId, val visible: Boolean) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.part"
	}

	/**
	 * Toggles a drawable's own eye.
	 *
	 * @property DrawableId id      The drawable whose visibility changed.
	 * @property Boolean    visible The new visibility.
	 */
	data class Drawable(val id: DrawableId, val visible: Boolean) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.drawable"
	}

	/**
	 * Toggles a deformer's own eye, which hides its overlay and nothing nested in it.
	 *
	 * @property DeformerId id      The deformer whose visibility changed.
	 * @property Boolean    visible The new visibility.
	 */
	data class Deformer(val id: DeformerId, val visible: Boolean) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.deformer"
	}

	/**
	 * Hides everything outside the selection, each unselected branch at its topmost part or drawable, and each
	 * unselected deformer still shown after that.
	 *
	 * @property List<SelectionTarget> hidden The parts, drawables, and deformers whose own eye turned off.
	 */
	data class HideUnselected(val hidden: List<SelectionTarget>) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.hideUnselected"
	}

	/**
	 * Turns on the eye of every part, drawable, and deformer that had it off.
	 *
	 * @property List<SelectionTarget> shown The parts, drawables, and deformers whose own eye turned on.
	 */
	data class UnhideAll(val shown: List<SelectionTarget>) : VisibilityChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.visibility.unhideAll"
	}
}