package org.umamo.edit.change

import org.umamo.edit.EditorSession
import org.umamo.edit.History

/**
 * Declares how a [Change] participates in the undo stack while always emitting on the change bus.
 */
sealed interface Undoability {
	/** Pushes its own history step. */
	object Undoable : Undoability

	/**
	 * Pushes a step, merging consecutive changes that share [key] within one gesture.
	 * Currently reserved; no call site emits a [Coalescing] change.
	 *
	 * @property String key The coalescing identity; consecutive changes sharing it merge.
	 */
	data class Coalescing(val key: String) : Undoability

	/** Emits on the change bus without pushing a history step. */
	object Transient : Undoability
}

/**
 * Describes an edit emitted on the session's change bus.
 *
 * Undo uses immutable snapshots (see [History]), so a change records what happened and a stable
 * localization key for UI history labels.
 */
sealed interface Change {
	/** Whether this change is a history step, and how it coalesces. */
	val undoability: Undoability

	/** A stable key the UI maps to a localized history-panel / Edit-menu label. */
	val labelKey: String
}