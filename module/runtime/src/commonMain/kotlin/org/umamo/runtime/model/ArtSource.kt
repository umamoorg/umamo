package org.umamo.runtime.model

/*
 * Source-file provenance and per-tile layer links stored in the model for non-destructive re-import.
 * Pixels stay in the document's raster store; source files are linked, never embedded.
 */

/**
 * An artwork file imported into the document and its layer inventory from the last read.
 *
 * @property ArtSourceId          id           The document-local identity referenced by [SourceLayerRef].
 * @property String               name         The file's display name at import.
 * @property String?              path         Advisory external path, or null when unknown or volatile.
 * @property String               format       Source file extension ("psd", "clip", "kra", or a flat raster's).
 * @property List<ArtSourceLayer> layers       Layer inventory in draw order (top-most first); empty if never walked.
 * @property String?              contentHash  SHA-256 hex digest of the last read bytes, or null for CMO3-origin sources.
 * @property Long?                lastModified File modification time (epoch ms) at last read, or null when unknown.
 * @property Int                  offsetX      Horizontal offset from the document canvas top-left to the file top-left (world x right).
 * @property Int                  offsetZ      Vertical offset from the document canvas top-left to the file top-left (world z up; negated canvas y).
 */
data class ArtSource(
	val id: ArtSourceId,
	val name: String,
	val path: String?,
	val format: String,
	val layers: List<ArtSourceLayer> = emptyList(),
	val contentHash: String? = null,
	val lastModified: Long? = null,
	val offsetX: Int = 0,
	val offsetZ: Int = 0,
)

/**
 * One layer entry in an [ArtSource]'s pixel-free inventory, including non-raster and empty layers.
 *
 * @property String  key         The reader's layer key matching [SourceLayerRef.layerKey].
 * @property String  name        The layer's name at import.
 * @property String  groupPath   Slash-joined enclosing folder path ("" at root).
 * @property Int     left        Left position on the document canvas (file left + [ArtSource.offsetX]).
 * @property Int     top         Top position on the document canvas (file top - [ArtSource.offsetZ], y down).
 * @property Int     width       Raster width in source pixels.
 * @property Int     height      Raster height in source pixels.
 * @property Boolean visible     Layer visibility toggle at import.
 * @property Boolean present     False when the file lost this layer while a tile still binds it.
 * @property String? contentHash SHA-256 hex digest of the layer pixels, or null when undecoded (e.g., CMO3).
 * @property Boolean empty       True when the layer had no non-transparent pixels at last read.
 * @property Boolean replaced    True when [present] is false because Replace Artwork repointed the file to art with different keys.
 * @property Boolean ignored     True when reloads skip this unbound present layer until cleared.
 */
data class ArtSourceLayer(
	val key: String,
	val name: String,
	val groupPath: String,
	val left: Int,
	val top: Int,
	val width: Int,
	val height: Int,
	val visible: Boolean,
	val present: Boolean = true,
	val contentHash: String? = null,
	val empty: Boolean = false,
	val replaced: Boolean = false,
	val ignored: Boolean = false,
)

/**
 * A tile's link to its source layer.
 *
 * @property ArtSourceId sourceId  The [ArtSource] containing the layer.
 * @property String      layerKey  Opaque reader-minted layer key (e.g., CLIP/KRA uuid, PSD lyid, or fallback key).
 * @property Boolean     stableKey True if the key survives renames and reorders; false for name/order fallbacks.
 */
data class SourceLayerRef(
	val sourceId: ArtSourceId,
	val layerKey: String,
	val stableKey: Boolean,
)

/**
 * Where a delta places one child among a container's existing children.
 */
sealed interface OrgSlot {
	/**
	 * Directly after [anchor], a child the container already has (or one the same delta placed before it).
	 *
	 * @property OrgChild anchor The child to follow.
	 */
	data class After(val anchor: OrgChild) : OrgSlot

	/**
	 * Directly before [anchor], a child the container already has.
	 *
	 * @property OrgChild anchor The child to precede.
	 */
	data class Before(val anchor: OrgChild) : OrgSlot

	/** After every child the container has. */
	data object End : OrgSlot
}

/**
 * One child inserted into the existing org tree at the position reported by the source file.
 * If the anchor is missing, the child is placed at the end.
 *
 * @property PartId?  container Target part, or null for the root.
 * @property OrgChild child     Child drawable or new part from the delta.
 * @property OrgSlot  slot      Insertion position within [container].
 */
data class OrgInsertion(
	val container: PartId?,
	val child: OrgChild,
	val slot: OrgSlot,
)

/**
 * Delta describing what one artwork file adds to a model.  Pixels travel separately to the raster store.
 *
 * @property ArtSource       source       The file and its layer inventory.
 * @property List<AtlasTile> tiles        Unplaced tiles bound to each imported layer.
 * @property List<Drawable>  drawables    One drawable per tile over its birth mesh.
 * @property List<Part>      parts        New parts for folders not yet represented in the model.
 * @property List<OrgChild>  rootChildren Top-level order for a fresh file; empty when using [insertions].
 * @property List            insertions   Sibling-anchored insertions for a previously listed file, applied in order.
 */
data class ArtworkAdditions(
	val source: ArtSource,
	val tiles: List<AtlasTile>,
	val drawables: List<Drawable>,
	val parts: List<Part>,
	val rootChildren: List<OrgChild>,
	val insertions: List<OrgInsertion> = emptyList(),
)

/**
 * One tile a reload supersedes: the id of the tile the art used to live in, and the tile that holds it
 * now - a fresh id (`<root>~<n>`), the new size, no placement yet, the old pin, and [AtlasTile.replaces]
 * naming the old one.
 *
 * @property AtlasTileId oldId The superseded tile's id; its pixels stay in the document's raster store.
 * @property AtlasTile   tile  The replacement, unplaced.
 */
data class ReplacedTile(
	val oldId: AtlasTileId,
	val tile: AtlasTile,
)

/**
 * Delta describing changes from re-reading an artwork file.  Pixels travel separately to the raster store.
 *
 * Layers lost from the file keep their tiles and bindings; the updated inventory marks them
 * `present = false`.
 *
 * @property ArtSource         source             The file record carrying the newly read inventory.
 * @property List              replacedTiles      Tiles whose art changed, paired with their replacements.
 * @property Map               drawableMeshes     Updated meshes keyed by drawable, with UVs in the new tile's art frame.
 * @property ArtworkAdditions? additions          Newly added layers under [source], or null.
 * @property List<DrawableId>  outgrown           Drawables whose kept mesh clips newly added pixels.
 * @property List<AtlasTileId> retiredTiles       Tiles retired when rebinding superseded an untouched auto-created drawable.
 * @property Map               drawableVisibility Visibility updates where the file eye toggle changed and the drawable was not manually toggled.
 */
data class ArtworkReload(
	val source: ArtSource,
	val replacedTiles: List<ReplacedTile>,
	val drawableMeshes: Map<DrawableId, DrawableMesh>,
	val additions: ArtworkAdditions?,
	val outgrown: List<DrawableId>,
	val retiredTiles: List<AtlasTileId> = emptyList(),
	val drawableVisibility: Map<DrawableId, Boolean> = emptyMap(),
)

/**
 * Whether a layer key reads as format-minted: the PSD and CMO3 name fallbacks (a `name:` prefix or a `#`
 * order suffix) read as weak, everything else (a lyid, a CLIP or Krita uuid) as surviving a rename.
 *
 * A guess from the key's shape alone, with a known miss: a flat raster's one layer is keyed by its file
 * name, which its reader marks unstable but this reads as stable.  It types only a binding that neither a
 * bound tile nor a read of the file backs; wherever the reader's own flag is at hand, that flag wins.
 *
 * @param String key The reader's layer key.
 * @return Boolean True when the key looks stable.
 */
fun layerKeyLooksStable(key: String): Boolean = !key.startsWith("name:") && !key.contains('#')