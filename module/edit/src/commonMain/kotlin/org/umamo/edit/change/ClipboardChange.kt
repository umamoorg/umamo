package org.umamo.edit.change

import org.umamo.edit.SelectionTarget

/** Changes made from the clipboard. */
sealed interface ClipboardChange : Change {
	/**
	 * Cuts the selected objects (Object-mode Ctrl+X).
	 *
	 * @property List<SelectionTarget> targets The cut objects, including contents of cut parts.
	 */
	data class Cut(val targets: List<SelectionTarget>) : ClipboardChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.clipboard.cut"
	}

	/**
	 * Pastes copied objects (Object-mode Ctrl+V).
	 *
	 * @property List<SelectionTarget> targets The pasted objects, including contents of pasted parts.
	 */
	data class Paste(val targets: List<SelectionTarget>) : ClipboardChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.clipboard.paste"
	}

	/**
	 * Cuts the selected keys (the keyform sheet's Ctrl+X).
	 *
	 * @property Int count How many keys were cut.
	 */
	data class CutKeys(val count: Int) : ClipboardChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.clipboard.cutKeys"
	}

	/**
	 * Pastes copied keys.
	 *
	 * @property Int count Number of keys pasted before any operation-strip adjustment.
	 */
	data class PasteKeys(val count: Int) : ClipboardChange {
		override val undoability: Undoability = Undoability.Undoable
		override val labelKey: String = "change.clipboard.pasteKeys"
	}
}