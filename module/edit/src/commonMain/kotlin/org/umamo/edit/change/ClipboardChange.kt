package org.umamo.edit.change

import org.umamo.edit.SelectionTarget

/** Changes made from the clipboard. */
sealed interface ClipboardChange : Change {
	/**
	 * Pastes copied objects (Object-mode Ctrl+V).
	 *
	 * @property List<SelectionTarget> targets The pasted objects, what a pasted part holds included.
	 */
	data class Paste(val targets: List<SelectionTarget>) : ClipboardChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.clipboard.paste"
	}
}