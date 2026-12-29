package org.umamo.edit.clipboard

import org.umamo.edit.atlas.AtlasTileRemap
import org.umamo.edit.atlas.TileRemapOutcome
import org.umamo.edit.atlas.remappedOver
import org.umamo.edit.atlas.tileRemap
import org.umamo.runtime.model.ArtFrame
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.artLayerOf
import org.umamo.runtime.model.artUvCarryAffine
import org.umamo.runtime.model.fittedArtFrame
import org.umamo.runtime.model.lineageRoot
import org.umamo.runtime.model.storedToArtAffineForTile

/*
 * Resolves atlas tiles, source entries, and UV remapping for pasted drawables.
 */

/**
 * Resolved artwork state for pasting [copied] into [document].
 *
 * @property PuppetModel                   copied     Copied objects model.
 * @property CopiedFrom                    from       Origin document context.
 * @property PuppetModel                   document   Destination model with any added tiles and source entries.
 * @property Map<AtlasTileId, AtlasTileId> tileCopies Source-to-destination tile id mapping.
 * @property Set<AtlasTileId>              addedIds   Tile ids newly added to [document].
 */
internal class PastedArt(
	private val copied: PuppetModel,
	private val from: CopiedFrom,
	val document: PuppetModel,
	val tileCopies: Map<AtlasTileId, AtlasTileId>,
	private val addedIds: Set<AtlasTileId>,
) {
	/**
	 * Returns unplaced tile ids in [document] that need atlas packing.
	 *
	 * @return List<AtlasTileId> Distinct tile ids to pack.
	 */
	fun tilesToPack(): List<AtlasTileId> =
		copied.atlas.tiles
			.filter { tile -> tile.placement != null || (from is CopiedFrom.AnotherDocument && tileCopies.getValue(tile.id) in addedIds) }
			.map(::tileFor)
			.filter { tile -> tile.placement == null }
			.map { tile -> tile.id }
			.distinct()

	/**
	 * Returns [copied]'s drawables with UVs remapped to their destination tiles (still referencing source tile ids).
	 *
	 * @return List<Drawable> Remapped drawables.
	 */
	fun drawablesOverIt(): List<Drawable> {
		val remapByTile = HashMap<AtlasTileId, AtlasTileRemap>()

		for (copiedTile in copied.atlas.tiles) {
			val tile = tileFor(copiedTile)

			when (val outcome = tileRemap(copied.atlas, document.atlas, copiedTile.id, tile.id, artChangeBetween(copiedTile, tile))) {
				TileRemapOutcome.Unchanged, TileRemapOutcome.Inexpressible -> {}

				is TileRemapOutcome.Remap -> {
					remapByTile[copiedTile.id] = outcome.remap
				}
			}
		}

		return copied.drawables.remappedOver(remapByTile)
	}

	/**
	 * Looks up the destination tile for [copiedTile].
	 *
	 * @param AtlasTile copiedTile Source tile.
	 * @return AtlasTile Destination tile in [document].
	 */
	private fun tileFor(copiedTile: AtlasTile): AtlasTile = document.atlas.tileById.getValue(tileCopies.getValue(copiedTile.id))

	/**
	 * Computes the UV carry affine from [copiedTile] to [tile], or null if unchanged or zero-sized.
	 *
	 * @param AtlasTile copiedTile Source tile.
	 * @param AtlasTile tile       Destination tile.
	 * @return FloatArray? Carry affine ([artUvCarryAffine]), or null.
	 */
	private fun artChangeBetween(copiedTile: AtlasTile, tile: AtlasTile): FloatArray? {
		val isSameArt = tile.id == from.idOf(copiedTile) && tile.width == copiedTile.width && tile.height == copiedTile.height

		if (isSameArt || tile.width <= 0 || tile.height <= 0) {
			return null
		}

		val (movedRight, movedDown) = moveBetween(copiedTile, tile)

		return artUvCarryAffine(ArtFrame(0, 0, copiedTile.width, copiedTile.height), ArtFrame(movedRight, movedDown, tile.width, tile.height))
	}

	/**
	 * Computes the pixel offset from [copiedTile]'s artwork bounds to [tile]'s, comparing file-local coordinates for
	 * cross-document matches from the same source file.
	 *
	 * @param AtlasTile copiedTile Source tile.
	 * @param AtlasTile tile       Destination tile.
	 * @return Pair<Int, Int> Horizontal (right) and vertical (down) offset in pixels.
	 */
	private fun moveBetween(copiedTile: AtlasTile, tile: AtlasTile): Pair<Int, Int> {
		val copiedLayer = copiedTile.source?.let(copied::artLayerOf) ?: return 0 to 0
		val layer = tile.source?.let(document::artLayerOf) ?: return 0 to 0

		if (from is CopiedFrom.AnotherDocument) {
			val copiedFile = copied.artFileOf(copiedTile)
			val file = document.artFileOf(tile)

			if (copiedFile != null && file != null && file.isSameFileAs(copiedFile)) {
				val (copiedLeft, copiedTop) = copiedFile.placeInFileOf(copiedLayer)
				val (left, top) = file.placeInFileOf(layer)

				return left - copiedLeft to top - copiedTop
			}
		}

		return layer.left - copiedLayer.left to layer.top - copiedLayer.top
	}
}

/**
 * Matches [copied]'s atlas tiles against this model and adds any missing tiles and source entries.  Same-document tiles
 * match by id or lineage root; cross-document tiles use pixel-hash ids ([CopiedTile.pastedId]) or matching file layers.
 *
 * @param PuppetModel copied Copied objects model.
 * @param CopiedFrom  from   Origin document context.
 * @return PastedArt Resolved artwork state.
 */
internal fun PuppetModel.artFor(copied: PuppetModel, from: CopiedFrom): PastedArt {
	val standingByCopied =
		copied.atlas.tiles.associate { tile ->
			val id = from.idOf(tile)
			val sameLineage = atlas.tileById[id] ?: atlas.tiles.firstOrNull { held -> held.id.lineageRoot == id.lineageRoot }

			tile.id to (sameLineage ?: if (from is CopiedFrom.AnotherDocument) tileOfSameLayer(copied, tile) else null)
		}
	val missing = copied.atlas.tiles.filter { tile -> standingByCopied[tile.id] == null }
	val tileCopies = copied.atlas.tiles.associate { tile -> tile.id to (standingByCopied[tile.id]?.id ?: from.idOf(tile)) }

	if (missing.isEmpty()) {
		return PastedArt(copied, from, this, tileCopies, emptySet())
	}

	val document =
		when (from) {
			is CopiedFrom.ThisDocument -> withArtBack(copied, missing)
			is CopiedFrom.AnotherDocument -> withArtOfAnother(copied, missing, from)
		}

	return PastedArt(copied, from, document, tileCopies, missing.mapTo(HashSet(), from::idOf))
}

/**
 * Returns the destination tile id for [copiedTile] when no existing tile matches.
 *
 * @param AtlasTile copiedTile Source tile.
 * @return AtlasTileId Destination tile id.
 */
private fun CopiedFrom.idOf(copiedTile: AtlasTile): AtlasTileId =
	when (this) {
		is CopiedFrom.ThisDocument -> copiedTile.id
		is CopiedFrom.AnotherDocument -> art.getValue(copiedTile.id).pastedId
	}

/**
 * Restores missing same-document tiles and their referenced artwork entries.
 *
 * @param PuppetModel     copied  Copied objects model.
 * @param List<AtlasTile> missing Tiles to restore.
 * @return PuppetModel Updated model.
 */
private fun PuppetModel.withArtBack(copied: PuppetModel, missing: List<AtlasTile>): PuppetModel {
	val listedIds = sources.mapTo(HashSet()) { source -> source.id }
	val namedIds = missing.mapNotNullTo(HashSet()) { tile -> tile.source?.sourceId }
	val allSources = sources + copied.sources.filter { source -> source.id in namedIds && source.id !in listedIds }
	val tiles = missing.map { tile -> tile.copy(placement = null, pinned = false, source = tile.source?.takeIf { layer -> allSources.any { source -> source.id == layer.sourceId } }) }

	return copy(atlas = atlas.copy(tiles = atlas.tiles + tiles), sources = allSources)
}

/**
 * Adds cross-document tiles, binding each to a source layer entry for reload and export.
 *
 * @param PuppetModel                copied  Copied objects model.
 * @param List<AtlasTile>            missing Tiles to add.
 * @param CopiedFrom.AnotherDocument from    Cross-document paste context.
 * @return PuppetModel Updated model.
 */
private fun PuppetModel.withArtOfAnother(copied: PuppetModel, missing: List<AtlasTile>, from: CopiedFrom.AnotherDocument): PuppetModel {
	val entries = ArtworkEntries(this, copied, from)
	val tiles = missing.map { tile -> tile.copy(id = from.idOf(tile), placement = null, pinned = false, replaces = null, source = entries.bindingFor(tile)) }

	return copy(atlas = atlas.copy(tiles = atlas.tiles + tiles), sources = entries.all())
}

/**
 * Manages [ArtSource] entries while binding tiles pasted from another document.
 *
 * @param PuppetModel                document Destination model.
 * @param PuppetModel                copied   Copied objects model.
 * @param CopiedFrom.AnotherDocument from     Cross-document paste context.
 */
private class ArtworkEntries(
	private val document: PuppetModel,
	private val copied: PuppetModel,
	private val from: CopiedFrom.AnotherDocument,
) {
	private val takenIds = (document.sources + from.opened.sources).mapTo(HashSet()) { source -> source.id }

	/** Existing document layers newly bound to pasted tiles. */
	private val newlyBound = HashSet<Pair<ArtSourceId, String>>()

	/** Maps copied source ids to their assigned ids in the destination model. */
	private val addedIdByFile = LinkedHashMap<ArtSourceId, ArtSourceId>()

	/** Layer keys used by pasted tiles for each copied source id. */
	private val keysInUse = HashMap<ArtSourceId, HashSet<String>>()

	/** Synthetic single-layer entries for tiles without a source file. */
	private val singleLayers = ArrayList<ArtSource>()

	/**
	 * Binds [tile] to a matching unbound layer in [document], or registers a new entry.
	 *
	 * @param AtlasTile tile Source tile.
	 * @return SourceLayerRef Bound layer reference.
	 */
	fun bindingFor(tile: AtlasTile): SourceLayerRef {
		val file = copied.artFileOf(tile)
		val layer = tile.source?.let(copied::artLayerOf)

		if (file == null || layer == null) {
			return singleLayerFor(tile)
		}

		val stableKey = checkNotNull(tile.source).stableKey
		val listed = document.sources.firstOrNull { source -> source.isSameFileAs(file) && source.layers.any { row -> row.key == layer.key && source.showsArtOf(row, tile, file, layer) } }

		if (listed != null) {
			newlyBound.add(listed.id to layer.key)

			return SourceLayerRef(listed.id, layer.key, stableKey)
		}

		keysInUse.getOrPut(file.id, ::HashSet).add(layer.key)

		return SourceLayerRef(addedIdByFile.getOrPut(file.id, ::freeId), layer.key, stableKey)
	}

	/**
	 * Returns all source entries: updated existing entries, added source files (with unused layers ignored so reload
	 * does not import them), and synthetic single-layer entries.
	 *
	 * @return List<ArtSource> Combined source entries.
	 */
	fun all(): List<ArtSource> {
		val own =
			document.sources.map { source ->
				if (source.layers.none { row -> source.id to row.key in newlyBound }) {
					source
				} else {
					source.copy(layers = source.layers.map { row -> if (source.id to row.key in newlyBound) row.copy(ignored = false) else row })
				}
			}
		val added =
			copied.sources.mapNotNull { file ->
				val id = addedIdByFile[file.id] ?: return@mapNotNull null
				val inUse = keysInUse.getValue(file.id)

				file.copy(id = id, layers = file.layers.filter { row -> row.present || row.key in inUse }.map { row -> row.copy(ignored = row.key !in inUse) })
			}

		return own + added + singleLayers
	}

	/**
	 * Returns whether [row] matches [tile]'s placement, size, and pixel hash.  CMO3 entries without a content hash are
	 * rejected if present in the opened file to avoid overwriting export pixels.
	 *
	 * @param ArtSourceLayer row   Candidate destination layer.
	 * @param AtlasTile      tile  Source tile.
	 * @param ArtSource      file  Source file entry.
	 * @param ArtSourceLayer layer Source layer entry.
	 * @return Boolean Whether [row] matches [tile].
	 */
	private fun ArtSource.showsArtOf(row: ArtSourceLayer, tile: AtlasTile, file: ArtSource, layer: ArtSourceLayer): Boolean {
		val hasItsPixels = if (row.contentHash == null) from.opened.sources.none { source -> source.id == id } else row.contentHash == from.art.getValue(tile.id).contentHash

		return row.present && hasItsPixels && row.width == tile.width && row.height == tile.height && placeInFileOf(row) == file.placeInFileOf(layer)
	}

	/**
	 * Creates a synthetic single-layer [ArtSource] fitted to the drawables sampling [tile].
	 *
	 * @param AtlasTile tile Source tile.
	 * @return SourceLayerRef Reference to the synthetic layer.
	 */
	private fun singleLayerFor(tile: AtlasTile): SourceLayerRef {
		val storedToArt = copied.atlas.storedToArtAffineForTile(tile.id)
		val meshes =
			copied.drawables.filter { drawable -> drawable.atlasTileId == tile.id }.mapNotNull { drawable ->
				drawable.mesh?.let { mesh -> storedToArt?.let { affine -> mesh.positions to applyAffine(mesh.uvs, affine) } }
			}
		val frame = fittedArtFrame(meshes, tile.width, tile.height)
		val layer = ArtSourceLayer("name:${tile.name}", tile.name, "", frame.left, frame.top, frame.width, frame.height, visible = true, contentHash = from.art.getValue(tile.id).contentHash)
		val entry = ArtSource(freeId(), tile.name, path = null, format = "png", layers = listOf(layer))
		singleLayers.add(entry)

		return SourceLayerRef(entry.id, layer.key, stableKey = false)
	}

	/**
	 * Allocates a fresh [ArtSourceId] unused in either the destination model or opened file.
	 *
	 * @return ArtSourceId Fresh source id.
	 */
	private fun freeId(): ArtSourceId = generateSequence(0) { number -> number + 1 }.map { number -> ArtSourceId("art-$number") }.first(takenIds::add)
}

/**
 * Finds a tile in this model bound to the same layer of the same source file as [tile].
 *
 * @param PuppetModel copied Copied objects model.
 * @param AtlasTile   tile   Source tile.
 * @return AtlasTile? Matching tile, or null.
 */
private fun PuppetModel.tileOfSameLayer(copied: PuppetModel, tile: AtlasTile): AtlasTile? {
	val file = copied.artFileOf(tile) ?: return null
	val layerKey = tile.source?.layerKey
	val listedIds = sources.filter { source -> source.isSameFileAs(file) }.mapTo(HashSet()) { source -> source.id }

	return atlas.tiles.firstOrNull { held -> held.source?.let { layer -> layer.sourceId in listedIds && layer.layerKey == layerKey } == true }
}

/**
 * Returns the [ArtSource] owning [tile], or null if unlinked.
 *
 * @param AtlasTile tile Tile to inspect.
 * @return ArtSource? Owning source, or null.
 */
private fun PuppetModel.artFileOf(tile: AtlasTile): ArtSource? = tile.source?.let { layer -> sources.firstOrNull { source -> source.id == layer.sourceId } }

/**
 * Returns whether this entry and [other] represent the same file by path or content hash.
 *
 * @param ArtSource other Other source entry.
 * @return Boolean Whether both entries refer to the same file.
 */
private fun ArtSource.isSameFileAs(other: ArtSource): Boolean = (path != null && path == other.path) || (contentHash != null && contentHash == other.contentHash)

/**
 * Returns [layer]'s top-left corner in file-local coordinates.
 *
 * @param ArtSourceLayer layer Layer belonging to this source.
 * @return Pair<Int, Int> Left and top coordinates in pixels.
 */
private fun ArtSource.placeInFileOf(layer: ArtSourceLayer): Pair<Int, Int> = layer.left - offsetX to layer.top + offsetZ