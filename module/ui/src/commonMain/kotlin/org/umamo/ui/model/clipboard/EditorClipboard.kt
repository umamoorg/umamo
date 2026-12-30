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
 * Provides the application [EditorClipboard], defaulting to a standalone instance for tests and embedded shells.
 */
val LocalEditorClipboard = staticCompositionLocalOf { EditorClipboard() }

/**
 * In-app clipboard holding one copied item at a time across documents, separate from the OS text clipboard.
 *
 * Stored items must not retain a reference to an [EditorSession]; art references from a closing document are
 * detached by [releaseDocument].
 *
 * @property ClipboardSharing? sharing Cross-window clipboard sync, or null for process-local copies.
 * @property ClipboardContent? content Most recent copied item, or null when empty.
 */
class EditorClipboard internal constructor(internal val sharing: ClipboardSharing? = null) {
	var content: ClipboardContent? by mutableStateOf(null)

	/**
	 * Replaces the current clipboard content and shares it with other running editor instances.
	 *
	 * @param ClipboardContent copied The item to store.
	 */
	fun hold(copied: ClipboardContent) {
		content = copied
		sharing?.share(copied)
	}

	/** Checks the shared clipboard for a newer copy from another editor; payload reading is deferred until paste. */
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
	 * Loads a shared copy and stores it if [held] is still the current clipboard entry.
	 *
	 * @param ClipboardContent.InFile held The pending shared copy reference.
	 * @return ClipboardContent? The loaded copy, or null if unreadable.
	 */
	internal suspend fun read(held: ClipboardContent.InFile): ClipboardContent? {
		val copied = sharing?.contentOf(held) ?: return null

		if (content === held) {
			content = copied
		}

		return copied
	}

	/**
	 * Updates the stored entry for [objects] if it is still the current clipboard content.
	 *
	 * @param ObjectCopy objects Target copied objects.
	 * @param Function   change  Transform applied to the current [ClipboardContent.Objects].
	 */
	fun update(objects: ObjectCopy, change: (ClipboardContent.Objects) -> ClipboardContent.Objects) {
		(content as? ClipboardContent.Objects)?.takeIf { held -> held.objects === objects }?.let { held -> content = change(held) }
	}
}

/** Kinds of clipboard payloads, controlling where each can be pasted. */
@Serializable
enum class CopiedKind {
	/** Parts, drawables, warps, and bones. */
	@SerialName("objects")
	Objects,

	/** Bones only; also valid to paste during bone editing. */
	@SerialName("bones")
	Bones,

	/** Keyform sheet keys. */
	@SerialName("keys")
	Keys,

	/** Mesh vertices and faces. */
	@SerialName("vertices")
	Vertices,
}

/** A clipboard payload. */
sealed interface ClipboardContent {
	/** Source document key. */
	val document: DocumentKey

	/** Payload category. */
	val kind: CopiedKind

	/**
	 * Copied parts, drawables, warps, and bones.
	 *
	 * @property ObjectCopy       objects   The copied objects.
	 * @property DocumentKey      document  Source document key.
	 * @property SourceArtRasters art       Pixels of the referenced tiles.
	 * @property LastPaste?       lastPaste Most recent paste of these objects, or null.
	 */
	data class Objects(
		val objects: ObjectCopy,
		override val document: DocumentKey,
		val art: SourceArtRasters,
		val lastPaste: LastPaste? = null,
	) : ClipboardContent {
		override val kind: CopiedKind = if (objects.holdsOnlyBones) CopiedKind.Bones else CopiedKind.Objects

		/**
		 * Returns the source-to-pasted mapping from the previous paste into [into], or empty otherwise.
		 *
		 * @param DocumentKey into Target document key.
		 * @return Map<SelectionTarget, SelectionTarget> Mapping from copied objects to pasted objects, or empty.
		 */
		fun lastPastedIn(into: DocumentKey): Map<SelectionTarget, SelectionTarget> = lastPaste?.takeIf { paste -> paste.document === into }?.copies.orEmpty()
	}

	/**
	 * Copied keyform sheet keys.
	 *
	 * @property KeyCopy     keys     The copied keys.
	 * @property DocumentKey document Source document key.
	 */
	data class Keys(
		val keys: KeyCopy,
		override val document: DocumentKey,
	) : ClipboardContent {
		override val kind: CopiedKind get() = CopiedKind.Keys
	}

	/**
	 * Copied mesh vertices, faces, and edges.
	 *
	 * @property VertexCopy  vertices The copied vertices.
	 * @property DocumentKey document Source document key.
	 */
	data class Vertices(
		val vertices: VertexCopy,
		override val document: DocumentKey,
	) : ClipboardContent {
		override val kind: CopiedKind get() = CopiedKind.Vertices
	}

	/**
	 * Unread copy written by another editor process or a previous session.
	 *
	 * Treated as a foreign document even if the same file is open locally, because unsaved edits cannot be ruled out.
	 *
	 * @property ClipboardIndex index Index entry from the shared clipboard.
	 */
	class InFile internal constructor(internal val index: ClipboardIndex) : ClipboardContent {
		override val document: DocumentKey = DocumentKey()

		override val kind: CopiedKind get() = index.kind
	}
}

/**
 * Result of a paste operation.  Its ids are scoped to [document].
 *
 * @property DocumentKey                           document Target document key.
 * @property Map<SelectionTarget, SelectionTarget> copies   Mapping from copied objects to pasted objects.
 */
data class LastPaste(
	val document: DocumentKey,
	val copies: Map<SelectionTarget, SelectionTarget>,
)