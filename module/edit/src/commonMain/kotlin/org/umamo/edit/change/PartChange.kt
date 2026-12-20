package org.umamo.edit.change

import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId

/** Changes to a part (the organizational tree node). */
sealed interface PartChange : Change {
	/**
	 * Renames a part.
	 *
	 * @property PartId id The renamed part.
	 * @property String to The new name.
	 */
	data class Rename(val id: PartId, val to: String) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.rename"
	}

	/**
	 * Toggles whether a part is viewport-selectable.
	 *
	 * @property PartId  id         The part whose selectability changed.
	 * @property Boolean selectable The new selectable state.
	 */
	data class SetSelectable(val id: PartId, val selectable: Boolean) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.selectable"
	}

	/**
	 * Moves a part within the hierarchy (reparent and / or reorder among siblings).
	 *
	 * @property PartId  id         The moved part.
	 * @property PartId? toParentId The destination parent, or null for the top level.
	 * @property PartId? beforeId   The sibling it was inserted before, or null when appended.
	 */
	data class Move(val id: PartId, val toParentId: PartId?, val beforeId: PartId?) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.move"
	}

	/**
	 * Deletes a part.  A cascade removes the whole subtree (the part, descendant parts, and their drawables);
	 * an ungroup removes only the folder and re-homes its contents up one level.
	 *
	 * @property PartId  id      The deleted part.
	 * @property Boolean cascade True for a subtree delete, false for an ungroup.
	 */
	data class Delete(val id: PartId, val cascade: Boolean) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.delete"
	}

	/**
	 * Toggles a part's guide-image (sketch) flag - an editor-only reference overlay, excluded from
	 * runtime (MOC3) export.
	 *
	 * @property PartId  id     The part whose sketch flag changed.
	 * @property Boolean sketch The new sketch state.
	 */
	data class SetSketch(val id: PartId, val sketch: Boolean) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.sketch"
	}

	/**
	 * Sets a part's own draw order (the sort key for its slot when it is grouped or isolated).
	 *
	 * @property PartId id    The part whose draw order changed.
	 * @property Int    order The new draw order.
	 */
	data class SetDrawOrder(val id: PartId, val order: Int) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.drawOrder"
	}

	/**
	 * Sets a part's rendering group mode (PassThrough / Grouped / Isolated), carrying the whole mode
	 * value - an Isolated switch brings its full composite, so one change covers a mode swap and any
	 * composite sub-field edit alike.
	 *
	 * @property PartId        id   The part whose group mode changed.
	 * @property PartGroupMode mode The new group mode.
	 */
	data class SetGroupMode(val id: PartId, val mode: PartGroupMode) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.groupMode"
	}

	/**
	 * Sets a part's compositing settings (opacity / blend / alpha / mask), stored latently regardless of
	 * group mode - so an isolated part's composite survives leaving and re-entering Isolated.  Applied only
	 * while the part is Isolated.
	 *
	 * @property PartId        id        The part whose composite changed.
	 * @property PartComposite composite The new composite settings.
	 */
	data class SetComposite(val id: PartId, val composite: PartComposite) : PartChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.part.composite"
	}
}