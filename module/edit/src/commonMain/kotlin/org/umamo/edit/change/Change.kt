package org.umamo.edit.change

import org.umamo.edit.EditorSession
import org.umamo.edit.History

/**
 * How a [Change] participates in undo.  Reconciles the two channels a mutation feeds: the change-event
 * bus (everything emits) and the undo stack (only a subset are steps).  A change declares one of these,
 * so the [EditorSession] knows whether to push a history step without the call site hardcoding it.
 */
sealed interface Undoability {
	/** Pushes its own history step.  The common case (rename, reparent, visibility, a selection gesture). */
	object Undoable : Undoability

	/**
	 * Pushes a step, but a run that shares [key] within one gesture merges into a single step (a slider
	 * scrub, a continuous brush drag).  Reserved for gestures like these; no call site produces a
	 * [Coalescing] change yet.
	 *
	 * @property String key The coalescing identity; consecutive changes sharing it merge.
	 */
	data class Coalescing(val key: String) : Undoability

	/** Emits on the change bus but is never a history step (a tool/brush switch, a live preview frame). */
	object Transient : Undoability
}

/**
 * A described edit.  Carries the description of what changed — not how to undo it — because undo is by
 * immutable snapshot, not by inverse op (see [History]).  Every mutation emits a [Change] on the
 * session's change bus; the [undoability] decides whether it also becomes a history step, and [labelKey]
 * is a stable key the UI resolves to a localized history-panel label (kept here as a string so :edit
 * stays free of Compose resources).
 */
sealed interface Change {
	/** Whether this change is a history step, and how it coalesces. */
	val undoability: Undoability

	/** A stable key the UI maps to a localized history-panel / Edit-menu label. */
	val labelKey: String
}