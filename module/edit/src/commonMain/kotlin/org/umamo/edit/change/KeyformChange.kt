package org.umamo.edit.change

import org.umamo.runtime.model.FormChannel

/**
 * A keyform authoring edit: binding a channel to a parameter, capturing a key, or removing one.
 */
sealed interface KeyformChange : Change {
	/**
	 * The channel edited, or null for geometry.  Kept nullable because geometry is a separate typed field
	 * on each owner so scalar tracks never reach the delta-texture builder.
	 */
	val channel: FormChannel?

	/**
	 * Captures a key at the current pose, binding the channel to the parameter if unkeyed.
	 *
	 * @property FormChannel? channel The channel keyed, or null for geometry.
	 */
	data class InsertKey(override val channel: FormChannel?) : KeyformChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.insert"
	}

	/**
	 * Moves a key to a new position on its parameter.
	 *
	 * @property FormChannel? channel The channel the key belongs to, or null for geometry.
	 */
	data class MoveKey(override val channel: FormChannel?) : KeyformChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.move"
	}

	/**
	 * Deletes a key, unbinding the channel if it was the last key on the axis.
	 *
	 * @property FormChannel? channel The channel the key came off, or null for geometry.
	 */
	data class DeleteKey(override val channel: FormChannel?) : KeyformChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.keyform.delete"
	}
}