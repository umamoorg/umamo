package org.umamo.ui.model.clipboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.umamo.edit.DocumentKey
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyCopy
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.VertexCopy
import org.umamo.edit.clipboard.holdsOnlyBones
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
 * @property ClipboardSharing? sharing Passes copies between the running editors, or null for one that keeps its copies to
 *   itself.
 * @property ClipboardContent? content What was copied last, or null when nothing was.
 */
class EditorClipboard internal constructor(internal val sharing: ClipboardSharing? = null) {
	var content: ClipboardContent? by mutableStateOf(null)

	/**
	 * Keeps what was just copied, in place of what was kept before, for the other running editors too.
	 *
	 * @param ClipboardContent copied What was copied.
	 */
	fun hold(copied: ClipboardContent) {
		content = copied
		sharing?.share(copied)
	}

	/** Takes over what another editor copied, if that is newer than what is kept.  Its contents are read when they are pasted. */
	internal suspend fun lookForNewerCopy() {
		when (val found = sharing?.newerCopy()) {
			is FoundCopy.Readable -> {
				content = ClipboardContent.InFile(found.index)
			}

			is FoundCopy.Unreadable -> {
				content = null
			}

			null -> {}
		}
	}

	/**
	 * Reads a copy another editor made, and keeps it unless something else has been copied since.
	 *
	 * @param ClipboardContent.InFile held The copy.
	 * @return ClipboardContent? What was copied, or null when it cannot be read.
	 */
	internal suspend fun read(held: ClipboardContent.InFile): ClipboardContent? {
		val copied = sharing?.contentOf(held) ?: return null

		if (content === held) {
			content = copied
		}

		return copied
	}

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

/** The kinds of thing that can be copied, which is what decides where they can be pasted. */
@Serializable
enum class CopiedKind {
	/** Parts, drawables, warps, and bones. */
	@SerialName("objects")
	Objects,

	/** Bones and nothing else, which can also be pasted while bones are edited. */
	@SerialName("bones")
	Bones,

	/** Keys of the keyform sheet. */
	@SerialName("keys")
	Keys,

	/** Vertices of a mesh. */
	@SerialName("vertices")
	Vertices,
}

/** One thing the clipboard can hold. */
sealed interface ClipboardContent {
	/** The document it was copied from. */
	val document: DocumentKey

	/** What kind of thing it is. */
	val kind: CopiedKind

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
		override val kind: CopiedKind = if (objects.holdsOnlyBones) CopiedKind.Bones else CopiedKind.Objects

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
	) : ClipboardContent {
		override val kind: CopiedKind get() = CopiedKind.Keys
	}

	/**
	 * Copied vertices of a mesh, and the faces among them.
	 *
	 * @property VertexCopy  vertices The vertices.
	 * @property DocumentKey document The document they were copied from.
	 */
	data class Vertices(
		val vertices: VertexCopy,
		override val document: DocumentKey,
	) : ClipboardContent {
		override val kind: CopiedKind get() = CopiedKind.Vertices
	}

	/**
	 * Something copied in another running editor, or before this one was started, that has not been read yet.
	 *
	 * It is always from another document, even when this editor has the same file open, because nothing says what either
	 * changed since.
	 *
	 * @property ClipboardIndex index What the shared clipboard says of it.
	 */
	class InFile internal constructor(internal val index: ClipboardIndex) : ClipboardContent {
		override val document: DocumentKey = DocumentKey()

		override val kind: CopiedKind get() = index.kind
	}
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