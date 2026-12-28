package org.umamo.ui.model.clipboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.edit.DocumentKey
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyCopy
import org.umamo.edit.clipboard.ObjectCopy

/**
 * Supplies the application's [EditorClipboard].  Defaults to a standalone one, so a shell hosted without the app still
 * copies and pastes.
 */
val LocalEditorClipboard = staticCompositionLocalOf { EditorClipboard() }

/**
 * What Copy keeps for Paste.  It holds one thing at a time: a new copy replaces the last, whatever kind either is.
 *
 * It belongs to the application and not to a document, so it outlasts the one it was filled from, and what it holds
 * must never lead back to a session.  It is apart from the operating system's clipboard, which is for text.
 *
 * @property ClipboardContent? content What was copied last, or null when nothing was.
 */
class EditorClipboard {
	var content: ClipboardContent? by mutableStateOf(null)
}

/** One kind of thing the clipboard can hold. */
sealed interface ClipboardContent {
	/** The document it was copied from. */
	val document: DocumentKey

	/**
	 * Copied parts, drawables, warps, and bones.
	 *
	 * @property ObjectCopy                            objects   The objects.
	 * @property DocumentKey                           document  The document they were copied from.
	 * @property Map<SelectionTarget, SelectionTarget> lastPaste What the last paste made of each, or empty before the
	 *   first.
	 */
	data class Objects(
		val objects: ObjectCopy,
		override val document: DocumentKey,
		val lastPaste: Map<SelectionTarget, SelectionTarget> = emptyMap(),
	) : ClipboardContent

	/**
	 * Copied keys of the keyform sheet.
	 *
	 * @property KeyCopy     keys     The keys.
	 * @property DocumentKey document The document they were copied from.
	 */
	data class Keys(
		val keys: KeyCopy,
		override val document: DocumentKey,
	) : ClipboardContent
}