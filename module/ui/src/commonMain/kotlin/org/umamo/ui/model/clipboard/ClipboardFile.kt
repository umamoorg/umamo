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
 * Shared cross-process clipboard stored in the app cache directory:
 *
 * `clipboard.json` (written immediately on copy) records the latest copy id and metadata.
 * `clipboard-<id>.uma` (written asynchronously) stores the copied objects/art or key source model.
 * Copied vertices live inline in the index.
 */

/** Current clipboard index schema version (and maximum readable version). */
private const val CLIPBOARD_INDEX_VERSION = 1

/** Valid copy id format, constraining filenames read or deleted from the cache directory. */
private const val COPY_ID_PATTERN = "[0-9a-f]{32}"

private val copyId = Regex(COPY_ID_PATTERN)

/** Matches copy document files and any temp files left by interrupted writes. */
private val copyFileName = Regex("""\.?clipboard-($COPY_ID_PATTERN)\.uma(\.tmp-[0-9a-f]+)?""")

private val indexJson =
	Json {
		encodeDefaults = true
		ignoreUnknownKeys = true
	}

/**
 * Schema of `clipboard.json`.
 *
 * @property String          id       Unique id for this copy.
 * @property CopiedKind      kind     Payload kind.
 * @property CopiedObjects?  objects  Object metadata accompanying the `.uma` document, or null for other kinds.
 * @property CopiedTracks?   keys     Copied key metadata accompanying the `.uma` document, or null for other kinds.
 * @property CopiedVertices? vertices Inline vertex payload, or null for other kinds.
 * @property Int             version  Schema version.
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
 * Sidecar metadata for an [ObjectCopy] not encoded in its `.uma` document.
 *
 * @property List<String> deformers     Ids of copied deformers (excluding ancestor-only stubs).
 * @property List<String> deformerOrder Those deformer ids in source document order.
 * @property String       active        Reference string for the active copied object.
 */
@Serializable
internal data class CopiedObjects(val deformers: List<String>, val deformerOrder: List<String>, val active: String)

/**
 * Sidecar metadata for a [KeyCopy] not encoded in its `.uma` document.
 *
 * @property List<CopiedTrack>  tracks Tracks containing copied keys.
 * @property Map<String, Float> pose   Parameter values at copy time, keyed by parameter id.
 */
@Serializable
internal data class CopiedTracks(val tracks: List<CopiedTrack>, val pose: Map<String, Float>)

/**
 * Copied keys on one parameter track.
 *
 * @property List<String> owner     Reference string(s) for the owner (two drawable refs for a glue).
 * @property FormChannel? channel   Track channel, or null for geometry.
 * @property String       parameter Parameter id.
 * @property List<Int>    keys      Indices of the copied keys along the parameter axis.
 */
@Serializable
internal data class CopiedTrack(val owner: List<String>, val channel: FormChannel?, val parameter: String, val keys: List<Int>)

/**
 * Serialized [VertexCopy] payload used when pasting into another document.
 *
 * @property FloatArray world        Interleaved default-pose world coordinates (x right, z up).
 * @property IntArray   triangles    Triangle index triples into [world].
 * @property IntArray   looseEdges   Loose-edge index pairs into [world].
 * @property Float      worldOriginX Source puppet world origin x.
 * @property Float      worldOriginZ Source puppet world origin z.
 */
@Serializable
internal class CopiedVertices(val world: FloatArray, val triangles: IntArray, val looseEdges: IntArray, val worldOriginX: Float, val worldOriginZ: Float)

/** Result of reading the shared clipboard index. */
internal sealed interface FoundCopy {
	/** Unique key identifying this copy or unreadable payload. */
	val key: String

	/**
	 * Readable clipboard entry.
	 *
	 * @property ClipboardIndex index Parsed index metadata.
	 */
	class Readable(val index: ClipboardIndex) : FoundCopy {
		override val key: String get() = index.id
	}

	/**
	 * Unreadable clipboard entry (for example, from a newer schema version).
	 *
	 * @property String reason Diagnostic reason for logging.
	 */
	class Unreadable(override val key: String, val reason: String) : FoundCopy
}

/** Thrown when a shared clipboard payload cannot be read or fails validation. */
internal class UnreadableCopyException(message: String) : Exception(message)

/**
 * Blocking file access for the shared clipboard cache directory.
 *
 * @param AppStorage storage App storage provider.
 */
internal class ClipboardFiles(private val storage: AppStorage) {
	private val indexPath: Path = storage.cacheDirectory / "clipboard.json"

	/**
	 * Reads the latest entry from `clipboard.json`.
	 *
	 * @return FoundCopy? The latest copy, or null when the index does not exist.
	 * @throws IOException If the index exists and cannot be read.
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
			// Includes SerializationException.
			FoundCopy.Unreadable(contentHashOf(bytes), failure.message.orEmpty())
		}
	}

	/**
	 * Returns true if [id] is still the latest entry in the index.
	 *
	 * @param String id Copy id to check.
	 * @return Boolean True when no newer copy has been written.
	 */
	fun isNewest(id: String): Boolean = newest()?.key == id

	/**
	 * Writes [index] to `clipboard.json`.
	 *
	 * @param ClipboardIndex index Index entry to write.
	 */
	fun writeIndex(index: ClipboardIndex) {
		storage.writeBytes(indexPath, indexJson.encodeToString(index).encodeToByteArray())
	}

	/**
	 * Reads the `.uma` document for [id].
	 *
	 * @param String id Copy id.
	 * @return ByteArray? Document bytes, or null if missing.
	 */
	fun readDocument(id: String): ByteArray? = storage.readBytes(documentPath(id))

	/**
	 * Writes the `.uma` document for [id].
	 *
	 * @param String    id    Copy id.
	 * @param ByteArray bytes Document bytes.
	 */
	fun writeDocument(id: String, bytes: ByteArray) {
		storage.writeBytes(documentPath(id), bytes)
	}

	/**
	 * Removes the document files of the copies that [id] replaced, unless a newer copy has replaced [id] itself.
	 *
	 * @param String id Copy id to retain.
	 * @return Boolean True when [id] is still the latest entry in the index.
	 */
	fun deleteReplacedDocuments(id: String): Boolean {
		// Listed before the index is read: a copy writes its index first, so no document in the list is newer than [id]
		// when [id] is still the latest entry.
		val replaced =
			storage.list(storage.cacheDirectory).filter { path ->
				val copy = copyFileName.matchEntire(path.name)

				copy != null && copy.groupValues[1] != id
			}

		if (!isNewest(id)) {
			return false
		}

		replaced.forEach { path -> storage.delete(path) }

		return true
	}

	/**
	 * Returns the document path for [id].
	 *
	 * @param String id Copy id.
	 * @return Path Document file path.
	 */
	private fun documentPath(id: String): Path = storage.cacheDirectory / "clipboard-$id.uma"
}

/**
 * Builds the [ClipboardIndex] entry for [copied].
 *
 * @param String           id     Copy id.
 * @param ClipboardContent copied Payload to index.
 * @return ClipboardIndex? Index entry, or null if [copied] already originated from the shared clipboard.
 */
internal fun clipboardIndexOf(id: String, copied: ClipboardContent): ClipboardIndex? =
	when (copied) {
		is ClipboardContent.Objects -> ClipboardIndex(id, copied.kind, objects = copiedObjectsOf(copied.objects))
		is ClipboardContent.Keys -> ClipboardIndex(id, copied.kind, keys = copiedTracksOf(copied.keys))
		is ClipboardContent.Vertices -> ClipboardIndex(id, copied.kind, vertices = copiedVerticesOf(copied.vertices))
		is ClipboardContent.InFile -> null
	}

/**
 * Serializes the backing `.uma` document for [copied] off the UI thread.
 *
 * @param ClipboardContent copied Payload to serialize.
 * @return ByteArray? Document bytes, or null for payloads without a backing document.
 */
internal suspend fun documentOf(copied: ClipboardContent): ByteArray? =
	when (copied) {
		is ClipboardContent.Objects -> documentOf(copied.objects, copied.art)
		is ClipboardContent.Keys -> withContext(Dispatchers.Default) { documentHolding(copied.keys.model, emptyMap()) }
		is ClipboardContent.Vertices, is ClipboardContent.InFile -> null
	}

/**
 * Deserializes a shared clipboard entry back into memory.
 *
 * @param ClipboardContent.InFile held         Unread clipboard entry.
 * @param Function                readDocument Loader for the backing `.uma` bytes; unused for vertex copies.
 * @return ClipboardContent Loaded clipboard payload.
 * @throws UnreadableCopyException If the document is unreadable or mismatches the index.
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
 * Builds index metadata for [objects].
 *
 * @param ObjectCopy objects Copied objects.
 * @return CopiedObjects Index metadata.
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
 * Serializes [objects] and their readable tile art into a standalone `.uma` document off the UI thread.
 * Unreadable tiles are omitted while object references remain, letting paste report missing art.
 *
 * @param ObjectCopy       objects Copied objects.
 * @param SourceArtRasters art     Tile raster store.
 * @return ByteArray Serialized `.uma` document.
 */
internal suspend fun documentOf(objects: ObjectCopy, art: SourceArtRasters): ByteArray {
	val atlas = objects.model.atlas
	val pngs = readTiles(atlas.tiles.map { tile -> tile.id }, art::pngOf)

	return withContext(Dispatchers.Default) {
		documentHolding(objects.model.copy(atlas = atlas.copy(tiles = atlas.tiles.filter { tile -> tile.id in pngs })), pngs)
	}
}

/**
 * Encodes [model] and [pngs] into `.uma` bytes.
 *
 * @param PuppetModel                 model Model to encode.
 * @param Map<AtlasTileId, ByteArray> pngs  PNG bytes keyed by tile id.
 * @return ByteArray Serialized `.uma` document.
 */
private fun documentHolding(model: PuppetModel, pngs: Map<AtlasTileId, ByteArray>): ByteArray {
	val pixels = UmaPixelSource({ tileId -> pngs[AtlasTileId(tileId)] }, UmaRenderPagePixels.Derived, null)

	return Uma.write(UmaDocumentBridge.documentOf(UmaModel.create(umamoWriterInfo()), model, pixels))
}

/**
 * Decodes a clipboard `.uma` document, rejecting read-only documents from newer schemas.
 *
 * @param ByteArray bytes `.uma` document bytes.
 * @return UmaModel Decoded document.
 * @throws UnreadableCopyException If the document is read-only.
 */
private fun readableDocumentIn(bytes: ByteArray): UmaModel {
	val document = Uma.read(bytes)

	if (document.isReadOnly) {
		throw UnreadableCopyException("this version of Umamo cannot read ${document.readOnlyReasons.joinToString { reason -> "'${reason.path}'" }}")
	}

	return document
}

/**
 * Reconstructs an [ObjectCopy] and its [SourceArtRasters] from `.uma` bytes and index metadata.
 *
 * @param ByteArray     bytes  `.uma` document bytes.
 * @param CopiedObjects copied Index metadata.
 * @return Pair<ObjectCopy, SourceArtRasters> Decoded objects and tile art.
 * @throws UnreadableCopyException If the document is unreadable or mismatches [copied].
 */
internal fun objectsIn(bytes: ByteArray, copied: CopiedObjects): Pair<ObjectCopy, SourceArtRasters> {
	val document = readableDocumentIn(bytes)
	val active = selectionTargetOf(copied.active)
	val objects = active?.let { objectCopyFrom(UmaDocumentBridge.modelOf(document), copied.deformers.map(::DeformerId), copied.deformerOrder.map(::DeformerId), it) }

	return (objects ?: throw UnreadableCopyException("it names objects that are not in it")) to SourceArtRasters.fromPng(UmaDocumentBridge.pagesOf(document).tilePng)
}

/**
 * Builds index metadata for [keys].
 *
 * @param KeyCopy keys Copied keys.
 * @return CopiedTracks Index metadata.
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
 * Reconstructs a [KeyCopy] from `.uma` bytes and index metadata.
 *
 * @param ByteArray    bytes  `.uma` document bytes.
 * @param CopiedTracks copied Index metadata.
 * @return KeyCopy Decoded keys with an empty selection set.
 * @throws UnreadableCopyException If the document is unreadable or mismatches [copied].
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
 * Encodes a [KeyformOwner] as one or two object reference strings (two for a glue).
 *
 * @param KeyformOwner owner Track owner.
 * @return List<String> Reference string(s).
 */
private fun referencesOf(owner: KeyformOwner): List<String> =
	when (owner) {
		is KeyformOwner.Part -> listOf(SelectionTarget.Part(owner.id))
		is KeyformOwner.Drawable -> listOf(SelectionTarget.Drawable(owner.id))
		is KeyformOwner.Deformer -> listOf(SelectionTarget.Deformer(owner.id))
		is KeyformOwner.Glue -> listOf(SelectionTarget.Drawable(owner.meshA), SelectionTarget.Drawable(owner.meshB))
	}.map(::objectReferenceOf)

/**
 * Decodes reference string(s) produced by [referencesOf] back into a [KeyformOwner].
 *
 * @param List<String> references Reference string(s).
 * @return KeyformOwner? Decoded owner, or null if invalid.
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
 * Builds index metadata for [vertices].
 *
 * @param VertexCopy vertices Copied vertices.
 * @return CopiedVertices Index metadata.
 */
internal fun copiedVerticesOf(vertices: VertexCopy): CopiedVertices = CopiedVertices(vertices.world, vertices.triangles, vertices.looseEdges, vertices.worldOriginX, vertices.worldOriginZ)

/**
 * Reconstructs a [VertexCopy] from index metadata.
 *
 * @param CopiedVertices copied Index metadata.
 * @return VertexCopy Decoded vertices.
 * @throws UnreadableCopyException If [copied] fails validation.
 */
internal fun verticesIn(copied: CopiedVertices): VertexCopy =
	vertexCopyFrom(copied.world, copied.triangles, copied.looseEdges, copied.worldOriginX, copied.worldOriginZ) ?: throw UnreadableCopyException("it names vertices that are not in it")