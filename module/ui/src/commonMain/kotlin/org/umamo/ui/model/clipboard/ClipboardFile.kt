package org.umamo.ui.model.clipboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.IOException
import okio.Path
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.objectCopyFrom
import org.umamo.format.binary.contentHashOf
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.textures.UmaPixelSource
import org.umamo.format.uma.textures.UmaRenderPagePixels
import org.umamo.interop.uma.UmaDocumentBridge
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DeformerId
import org.umamo.storage.AppStorage
import org.umamo.ui.document.umamoWriterInfo
import org.umamo.ui.workspace.editorstate.objectReferenceOf
import org.umamo.ui.workspace.editorstate.selectionTargetOf

/*
 * The clipboard the running editors share: Two files in the app's cache directory.
 *
 * `clipboard.json`, the index, names the newest copy and says what kind of thing it is.  It is written as soon as
 * something is copied.  `clipboard-<id>.uma` has the copied objects and their art, as an ordinary document of just those,
 * and follows when it is ready.  So an editor always knows of the newest copy, even while its art is still being written,
 * and never reads that art only to know whether it can be pasted.
 */

/** The version of the index this editor writes, and the newest it reads. */
private const val CLIPBOARD_INDEX_VERSION = 1

/** What the id of a copy is made of.  It is part of a file's name, so nothing else is taken for one. */
private const val COPY_ID_PATTERN = "[0-9a-f]{32}"

private val copyId = Regex(COPY_ID_PATTERN)

/** The files that hold what was copied, and what a write that never finished leaves of one. */
private val copyFileName = Regex("""\.?clipboard-($COPY_ID_PATTERN)\.uma(\.tmp-[0-9a-f]+)?""")

private val indexJson =
	Json {
		encodeDefaults = true
		ignoreUnknownKeys = true
	}

/**
 * What `clipboard.json` holds.
 *
 * @property String         id      The copy's own id, never used for another.
 * @property CopiedKind     kind    What kind of thing was copied.
 * @property CopiedObjects? objects What the document of copied objects does not say of them; null for any other kind.
 * @property Int            version The version of this layout.
 */
@Serializable
internal data class ClipboardIndex(
	val id: String,
	val kind: CopiedKind,
	val objects: CopiedObjects? = null,
	val version: Int = CLIPBOARD_INDEX_VERSION,
)

/**
 * The part of an [ObjectCopy] that its model does not say.
 *
 * @property List<String> deformers     The ids of the deformers that were copied, and are not there as parents alone.
 * @property List<String> deformerOrder The same ones in the order the document had them.
 * @property String       active        The object whose pasted object is to be the active one, as a reference.
 */
@Serializable
internal data class CopiedObjects(val deformers: List<String>, val deformerOrder: List<String>, val active: String)

/** What was found on the shared clipboard. */
internal sealed interface FoundCopy {
	/** Tells this copy from any other. */
	val key: String

	/**
	 * A copy this editor can paste.
	 *
	 * @property ClipboardIndex index What the index says of it.
	 */
	class Readable(val index: ClipboardIndex) : FoundCopy {
		override val key: String get() = index.id
	}

	/**
	 * A copy this editor cannot make sense of, such as one from a newer version.
	 *
	 * @property String reason Why, for the log.
	 */
	class Unreadable(override val key: String, val reason: String) : FoundCopy
}

/** Why what was copied cannot be read back. */
internal class UnreadableCopyException(message: String) : Exception(message)

/**
 * The files of the shared clipboard.  Everything here blocks, so it is called off the UI thread.
 *
 * @param AppStorage storage The app's directories and files.
 */
internal class ClipboardFiles(private val storage: AppStorage) {
	private val indexPath: Path = storage.cacheDirectory / "clipboard.json"

	/**
	 * What is on the shared clipboard.
	 *
	 * @return FoundCopy? The newest copy, or null when there is none.
	 * @throws IOException When the index is there and cannot be opened.
	 */
	fun newest(): FoundCopy? {
		val bytes = storage.readBytes(indexPath) ?: return null

		return try {
			val tree = indexJson.parseToJsonElement(bytes.decodeToString()).jsonObject
			val version = tree["version"]?.jsonPrimitive?.intOrNull

			if (version == null || version > CLIPBOARD_INDEX_VERSION) {
				return FoundCopy.Unreadable(contentHashOf(bytes), "it is of version $version, and this version of Umamo reads up to $CLIPBOARD_INDEX_VERSION")
			}

			val index = indexJson.decodeFromJsonElement<ClipboardIndex>(tree)

			if (copyId.matches(index.id)) FoundCopy.Readable(index) else FoundCopy.Unreadable(contentHashOf(bytes), "its id is not one")
		} catch (failure: IllegalArgumentException) {
			// A SerializationException is one of these too.
			FoundCopy.Unreadable(contentHashOf(bytes), failure.message.orEmpty())
		}
	}

	/**
	 * Whether a copy is the newest one.
	 *
	 * @param String id The copy's id.
	 * @return Boolean True while no editor has copied anything since.
	 */
	fun isNewest(id: String): Boolean = newest()?.key == id

	/**
	 * Makes a copy the newest one.
	 *
	 * @param ClipboardIndex index What to say of it.
	 */
	fun writeIndex(index: ClipboardIndex) {
		storage.writeBytes(indexPath, indexJson.encodeToString(index).encodeToByteArray())
	}

	/**
	 * Reads the document of copied objects.
	 *
	 * @param String id The copy's id.
	 * @return ByteArray? The document, or null when there is none.
	 */
	fun readDocument(id: String): ByteArray? = storage.readBytes(documentPath(id))

	/**
	 * Writes the document of copied objects.
	 *
	 * @param String    id    The copy's id.
	 * @param ByteArray bytes The document.
	 */
	fun writeDocument(id: String, bytes: ByteArray) {
		storage.writeBytes(documentPath(id), bytes)
	}

	/**
	 * Deletes the documents of every other copy.  One that cannot be deleted now goes with a later copy.
	 *
	 * @param String id The id of the copy whose document stays.
	 */
	fun deleteOtherDocuments(id: String) {
		for (path in storage.list(storage.cacheDirectory)) {
			val copy = copyFileName.matchEntire(path.name) ?: continue

			if (copy.groupValues[1] != id) {
				storage.delete(path)
			}
		}
	}

	/**
	 * The file of a copy's document.
	 *
	 * @param String id The copy's id.
	 * @return Path The path.
	 */
	private fun documentPath(id: String): Path = storage.cacheDirectory / "clipboard-$id.uma"
}

/**
 * What the index has to say of copied objects beside their document.
 *
 * @param ObjectCopy objects The objects.
 * @return CopiedObjects What to say.
 */
internal fun copiedObjectsOf(objects: ObjectCopy): CopiedObjects {
	val copied = objects.deformerIds.toSet()

	return CopiedObjects(
		deformers = objects.deformerIds.map { id -> id.raw },
		deformerOrder = objects.deformerOrder.filter(copied::contains).map { id -> id.raw },
		active = objectReferenceOf(objects.active),
	)
}

/**
 * Writes copied objects as a document of their own, off the UI thread.
 *
 * Art with no usable pixels is left out, and the objects drawn from it still name it, which is how a paste knows that
 * the art is missing.
 *
 * @param ObjectCopy       objects The objects.
 * @param SourceArtRasters art     The pixels of the tiles they are drawn from.
 * @return ByteArray The document.
 */
internal suspend fun documentOf(objects: ObjectCopy, art: SourceArtRasters): ByteArray {
	val atlas = objects.model.atlas
	val pngs = readTiles(atlas.tiles.map { tile -> tile.id }, art::pngOf)

	return withContext(Dispatchers.Default) {
		val model = objects.model.copy(atlas = atlas.copy(tiles = atlas.tiles.filter { tile -> tile.id in pngs }))
		val pixels = UmaPixelSource({ tileId -> pngs[AtlasTileId(tileId)] }, UmaRenderPagePixels.Derived, null)

		Uma.write(UmaDocumentBridge.documentOf(UmaModel.create(umamoWriterInfo()), model, pixels))
	}
}

/**
 * Reads copied objects back.
 *
 * @param ByteArray     bytes  Their document.
 * @param CopiedObjects copied What the index says of them.
 * @return Pair<ObjectCopy, SourceArtRasters> The objects and their art.
 * @throws UnreadableCopyException When this version cannot read all of it, or the two do not go together.
 */
internal fun objectsIn(bytes: ByteArray, copied: CopiedObjects): Pair<ObjectCopy, SourceArtRasters> {
	val document = Uma.read(bytes)

	if (document.isReadOnly) {
		throw UnreadableCopyException("this version of Umamo cannot read ${document.readOnlyReasons.joinToString { reason -> "'${reason.path}'" }}")
	}

	val active = selectionTargetOf(copied.active)
	val objects = active?.let { objectCopyFrom(UmaDocumentBridge.modelOf(document), copied.deformers.map(::DeformerId), copied.deformerOrder.map(::DeformerId), it) }

	return (objects ?: throw UnreadableCopyException("it names objects that are not in it")) to SourceArtRasters.fromPng(UmaDocumentBridge.pagesOf(document).tilePng)
}