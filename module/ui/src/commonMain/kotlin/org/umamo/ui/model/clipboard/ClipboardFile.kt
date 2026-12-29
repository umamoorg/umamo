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
import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyCopy
import org.umamo.edit.clipboard.ObjectCopy
import org.umamo.edit.clipboard.VertexCopy
import org.umamo.edit.clipboard.keyCopyOf
import org.umamo.edit.clipboard.keyformOwner
import org.umamo.edit.clipboard.objectCopyFrom
import org.umamo.edit.clipboard.vertexCopyFrom
import org.umamo.format.binary.contentHashOf
import org.umamo.format.uma.Uma
import org.umamo.format.uma.UmaModel
import org.umamo.format.uma.textures.UmaPixelSource
import org.umamo.format.uma.textures.UmaRenderPagePixels
import org.umamo.interop.uma.UmaDocumentBridge
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.keyform.axisIndexOf
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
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
 *
 * Copied keys have a document of the objects they are of, without art.  Copied vertices are all in the index, since a paste
 * takes everything but their places from the mesh it goes into.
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
 * @property String          id       The copy's own id, never used for another.
 * @property CopiedKind      kind     What kind of thing was copied.
 * @property CopiedObjects?  objects  What the document of copied objects does not say of them; null for any other kind.
 * @property CopiedTracks?   keys     Which keys in their document were copied; null for any other kind.
 * @property CopiedVertices? vertices The copied vertices; null for any other kind.
 * @property Int             version  The version of this layout.
 */
@Serializable
internal data class ClipboardIndex(
	val id: String,
	val kind: CopiedKind,
	val objects: CopiedObjects? = null,
	val keys: CopiedTracks? = null,
	val vertices: CopiedVertices? = null,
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

/**
 * The part of a [KeyCopy] that its model does not say.
 *
 * @property List<CopiedTrack>  tracks The tracks with copied keys.
 * @property Map<String, Float> pose   What every parameter the tracks are keyed on was at, by its id.
 */
@Serializable
internal data class CopiedTracks(val tracks: List<CopiedTrack>, val pose: Map<String, Float>)

/**
 * The keys copied from one track on one parameter.
 *
 * @property List<String> owner     The object the track is of, as a reference.  A glue goes by the two drawables it joins.
 * @property FormChannel? channel   The value the track holds, or null for the object's shape.
 * @property String       parameter The parameter's id.
 * @property List<Int>    keys      Which of the track's keys there were copied, by their ordinals.
 */
@Serializable
internal data class CopiedTrack(val owner: List<String>, val channel: FormChannel?, val parameter: String, val keys: List<Int>)

/**
 * The part of a [VertexCopy] that a paste into another document goes by.
 *
 * @property FloatArray world        Where each vertex was drawn at the default pose, x right and z up.
 * @property IntArray   triangles    The copied faces, three places in [world] each.
 * @property IntArray   looseEdges   The copied edges that are a side of none of them, two places in [world] each.
 * @property Float      worldOriginX The world origin of the puppet they were copied from.
 * @property Float      worldOriginZ That origin's z.
 */
@Serializable
internal class CopiedVertices(val world: FloatArray, val triangles: IntArray, val looseEdges: IntArray, val worldOriginX: Float, val worldOriginZ: Float)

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
	 * Reads the document of a copy.
	 *
	 * @param String id The copy's id.
	 * @return ByteArray? The document, or null when there is none.
	 */
	fun readDocument(id: String): ByteArray? = storage.readBytes(documentPath(id))

	/**
	 * Writes the document of a copy.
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
 * What the index has to say of a copy.
 *
 * @param String           id     The copy's id.
 * @param ClipboardContent copied What was copied.
 * @return ClipboardIndex? What to say, or null for a copy that came from the shared clipboard.
 */
internal fun clipboardIndexOf(id: String, copied: ClipboardContent): ClipboardIndex? =
	when (copied) {
		is ClipboardContent.Objects -> ClipboardIndex(id, copied.kind, objects = copiedObjectsOf(copied.objects))
		is ClipboardContent.Keys -> ClipboardIndex(id, copied.kind, keys = copiedTracksOf(copied.keys))
		is ClipboardContent.Vertices -> ClipboardIndex(id, copied.kind, vertices = copiedVerticesOf(copied.vertices))
		is ClipboardContent.InFile -> null
	}

/**
 * The document of a copy, made off the UI thread.
 *
 * @param ClipboardContent copied What was copied.
 * @return ByteArray? The document, or null for a copy that has none.
 */
internal suspend fun documentOf(copied: ClipboardContent): ByteArray? =
	when (copied) {
		is ClipboardContent.Objects -> documentOf(copied.objects, copied.art)
		is ClipboardContent.Keys -> withContext(Dispatchers.Default) { documentHolding(copied.keys.model, emptyMap()) }
		is ClipboardContent.Vertices, is ClipboardContent.InFile -> null
	}

/**
 * Reads a copy back.
 *
 * @param ClipboardContent.InFile held         The copy.
 * @param Function                readDocument Reads its document.  It is not called for a copy that has none.
 * @return ClipboardContent What was copied.
 * @throws UnreadableCopyException When this version cannot read all of it, or its two files do not go together.
 */
internal suspend fun contentIn(held: ClipboardContent.InFile, readDocument: suspend () -> ByteArray): ClipboardContent {
	val (_, kind, objects, keys, vertices) = held.index

	return when {
		(kind == CopiedKind.Objects || kind == CopiedKind.Bones) && objects != null -> {
			val (copy, art) = objectsIn(readDocument(), objects)

			ClipboardContent.Objects(copy, held.document, art)
		}

		kind == CopiedKind.Keys && keys != null -> {
			ClipboardContent.Keys(keysIn(readDocument(), keys), held.document)
		}

		kind == CopiedKind.Vertices && vertices != null -> {
			ClipboardContent.Vertices(verticesIn(vertices), held.document)
		}

		else -> {
			throw UnreadableCopyException("it does not say what it holds")
		}
	}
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
		documentHolding(objects.model.copy(atlas = atlas.copy(tiles = atlas.tiles.filter { tile -> tile.id in pngs })), pngs)
	}
}

/**
 * Writes a model as a document.
 *
 * @param PuppetModel                 model The model.
 * @param Map<AtlasTileId, ByteArray> pngs  The pixels of its tiles.
 * @return ByteArray The document.
 */
private fun documentHolding(model: PuppetModel, pngs: Map<AtlasTileId, ByteArray>): ByteArray {
	val pixels = UmaPixelSource({ tileId -> pngs[AtlasTileId(tileId)] }, UmaRenderPagePixels.Derived, null)

	return Uma.write(UmaDocumentBridge.documentOf(UmaModel.create(umamoWriterInfo()), model, pixels))
}

/**
 * Reads the document of a copy.
 *
 * @param ByteArray bytes The document.
 * @return UmaModel What it holds.
 * @throws UnreadableCopyException When this version cannot read all of it.
 */
private fun readableDocumentIn(bytes: ByteArray): UmaModel {
	val document = Uma.read(bytes)

	if (document.isReadOnly) {
		throw UnreadableCopyException("this version of Umamo cannot read ${document.readOnlyReasons.joinToString { reason -> "'${reason.path}'" }}")
	}

	return document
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
	val document = readableDocumentIn(bytes)
	val active = selectionTargetOf(copied.active)
	val objects = active?.let { objectCopyFrom(UmaDocumentBridge.modelOf(document), copied.deformers.map(::DeformerId), copied.deformerOrder.map(::DeformerId), it) }

	return (objects ?: throw UnreadableCopyException("it names objects that are not in it")) to SourceArtRasters.fromPng(UmaDocumentBridge.pagesOf(document).tilePng)
}

/**
 * What the index has to say of copied keys beside their document.
 *
 * @param KeyCopy keys The keys.
 * @return CopiedTracks What to say.
 */
internal fun copiedTracksOf(keys: KeyCopy): CopiedTracks =
	CopiedTracks(
		tracks =
			keys.keys.map { copied ->
				val positions = copied.grid.axes[copied.grid.axisIndexOf(copied.parameter.id)].keys.asList()

				CopiedTrack(
					owner = referencesOf(copied.track.owner),
					channel = (copied.track as? KeyformTrackRef.Channel)?.target?.channel,
					parameter = copied.parameter.id.raw,
					keys = copied.values.map(positions::indexOf),
				)
			},
		pose = keys.pose.mapKeys { (parameterId, _) -> parameterId.raw },
	)

/**
 * Reads copied keys back, by copying them again from their document.
 *
 * @param ByteArray    bytes  Their document.
 * @param CopiedTracks copied What the index says of them.
 * @return KeyCopy The keys, without what was selected when they were copied, which means nothing in another document.
 * @throws UnreadableCopyException When this version cannot read all of it, or the two do not go together.
 */
internal fun keysIn(bytes: ByteArray, copied: CopiedTracks): KeyCopy {
	val model = UmaDocumentBridge.modelOf(readableDocumentIn(bytes))
	val named =
		copied.tracks.flatMap { entry ->
			val owner = ownerOf(entry.owner) ?: return@flatMap emptyList()
			val parameter = model.parameters.firstOrNull { parameter -> parameter.id.raw == entry.parameter } ?: return@flatMap emptyList()
			val track = if (entry.channel == null) KeyformTrackRef.Geometry(owner) else KeyformTrackRef.Channel(KeyableTarget(owner, entry.channel))

			entry.keys.map { keyIndex -> Triple(track, parameter, keyIndex) }
		}
	val keys = model.keyCopyOf(named, copied.pose.mapKeys { (parameterId, _) -> ParameterId(parameterId) }, selection = emptySet())

	return keys?.takeIf { read -> read.count == copied.tracks.sumOf { entry -> entry.keys.size } } ?: throw UnreadableCopyException("it names keys that are not in it")
}

/**
 * An object with keys, as references.
 *
 * @param KeyformOwner owner The object.
 * @return List<String> Its own reference, or for a glue those of the two drawables it joins.
 */
private fun referencesOf(owner: KeyformOwner): List<String> =
	when (owner) {
		is KeyformOwner.Part -> listOf(SelectionTarget.Part(owner.id))
		is KeyformOwner.Drawable -> listOf(SelectionTarget.Drawable(owner.id))
		is KeyformOwner.Deformer -> listOf(SelectionTarget.Deformer(owner.id))
		is KeyformOwner.Glue -> listOf(SelectionTarget.Drawable(owner.meshA), SelectionTarget.Drawable(owner.meshB))
	}.map(::objectReferenceOf)

/**
 * The object [referencesOf] was given.
 *
 * @param List<String> references Its references.
 * @return KeyformOwner? The object, or null when they name none.
 */
private fun ownerOf(references: List<String>): KeyformOwner? {
	val targets = references.map { reference -> selectionTargetOf(reference) ?: return null }

	return when (targets.size) {
		1 -> {
			targets.single().keyformOwner
		}

		2 -> {
			val (first, second) = targets

			if (first is SelectionTarget.Drawable && second is SelectionTarget.Drawable) KeyformOwner.Glue(first.id, second.id) else null
		}

		else -> {
			null
		}
	}
}

/**
 * What the index has to say of copied vertices.
 *
 * @param VertexCopy vertices The vertices.
 * @return CopiedVertices What to say.
 */
internal fun copiedVerticesOf(vertices: VertexCopy): CopiedVertices = CopiedVertices(vertices.world, vertices.triangles, vertices.looseEdges, vertices.worldOriginX, vertices.worldOriginZ)

/**
 * Reads copied vertices back.
 *
 * @param CopiedVertices copied What the index says of them.
 * @return VertexCopy The vertices.
 * @throws UnreadableCopyException When it names vertices that are not in it.
 */
internal fun verticesIn(copied: CopiedVertices): VertexCopy =
	vertexCopyFrom(copied.world, copied.triangles, copied.looseEdges, copied.worldOriginX, copied.worldOriginZ) ?: throw UnreadableCopyException("it names vertices that are not in it")