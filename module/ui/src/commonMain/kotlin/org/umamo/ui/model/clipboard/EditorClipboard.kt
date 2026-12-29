package org.umamo.ui.model.clipboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.edit.DocumentKey
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyCopy
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.VertexCopy
import org.umamo.render.SourceArtRasters

/**
 * Supplies the application's [EditorClipboard].  Defaults to a standalone one, so a shell hosted without the app still
 * copies and pastes.
 */
val LocalEditorClipboard = staticCompositionLocalOf { EditorClipboard() }

/**
 * What Copy keeps for Paste.  It holds one thing at a time: a new copy replaces the last, whatever kind either is.
 *
 * It belongs to the application and not to a document, so it outlasts the one it was filled from, and what it holds
 * must never lead back to a session.  It may lead to the document's art, but only until the document closes
 * ([releaseDocument]).  It is apart from the operating system's clipboard, which is for text.
 *
 * @property ClipboardContent? content What was copied last, or null when nothing was.
 */
class EditorClipboard {
	var content: ClipboardContent? by mutableStateOf(null)

	/**
	 * Changes what is kept along with [objects], unless something else has been copied since.
	 *
	 * @param ObjectCopy objects The copied objects.
	 * @param Function   change  Given what is held with them now, what to hold.
	 */
	fun update(objects: ObjectCopy, change: (ClipboardContent.Objects) -> ClipboardContent.Objects) {
		(content as? ClipboardContent.Objects)?.takeIf { held -> held.objects === objects }?.let { held -> content = change(held) }
	}
}

/** One kind of thing the clipboard can hold. */
sealed interface ClipboardContent {
	/** The document it was copied from. */
	val document: DocumentKey

	/**
	 * Copied parts, drawables, warps, and bones.
	 *
	 * @property ObjectCopy       objects   The objects.
	 * @property DocumentKey      document  The document they were copied from.
	 * @property SourceArtRasters art       The pixels of the tiles they are drawn from.
	 * @property LastPaste?       lastPaste The last paste of them, or null before the first.
	 */
	data class Objects(
		val objects: ObjectCopy,
		override val document: DocumentKey,
		val art: SourceArtRasters,
		val lastPaste: LastPaste? = null,
	) : ClipboardContent {
		/**
		 * What the last paste made of each copied object, for a paste into [into].
		 *
		 * @param DocumentKey into The document being pasted into.
		 * @return Map<SelectionTarget, SelectionTarget> The pasted objects by what each was copied from, or empty when the
		 *   last paste was into another document or there was none.
		 */
		fun lastPastedIn(into: DocumentKey): Map<SelectionTarget, SelectionTarget> = lastPaste?.takeIf { paste -> paste.document === into }?.copies.orEmpty()
	}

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

	/**
	 * Copied vertices of a mesh, and the faces among them.
	 *
	 * @property VertexCopy  vertices The vertices.
	 * @property DocumentKey document The document they were copied from.
	 */
	data class Vertices(
		val vertices: VertexCopy,
		override val document: DocumentKey,
	) : ClipboardContent
}

/**
 * What one paste made.  Its ids mean nothing outside the document it was made in.
 *
 * @property DocumentKey                           document The document it was made in.
 * @property Map<SelectionTarget, SelectionTarget> copies   The pasted objects by what each was copied from.
 */
data class LastPaste(
	val document: DocumentKey,
	val copies: Map<SelectionTarget, SelectionTarget>,
)