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
 * The art of a paste: which tile of the document each copied one is pasted over, the tiles and artwork entries the
 * document has to gain, and the texture coordinates carried from the one to the other.
 */

/**
 * The art copied drawables are pasted over.
 *
 * @property PuppetModel                   copied     The copied objects' model.
 * @property CopiedFrom                    from       The document they were copied from.
 * @property PuppetModel                   document   The model being pasted into, with any art it lacked.
 * @property Map<AtlasTileId, AtlasTileId> tileCopies The tile of [document] each copied one is pasted over.
 * @property Set<AtlasTileId>              addedIds   The tiles [document] gained, which are on no page.
 */
internal class PastedArt(
	private val copied: PuppetModel,
	private val from: CopiedFrom,
	val document: PuppetModel,
	val tileCopies: Map<AtlasTileId, AtlasTileId>,
	private val addedIds: Set<AtlasTileId>,
) {
	/**
	 * The tiles of [document] to pack: those the copied art was on a page for, and those brought from another document,
	 * where being on no page says nothing about this one.
	 *
	 * @return List<AtlasTileId> The tiles, each once.
	 */
	fun tilesToPack(): List<AtlasTileId> =
		copied.atlas.tiles
			.filter { tile -> tile.placement != null || (from is CopiedFrom.AnotherDocument && tileCopies.getValue(tile.id) in addedIds) }
			.map(::tileFor)
			.filter { tile -> tile.placement == null }
			.map { tile -> tile.id }
			.distinct()

	/**
	 * The copied drawables with their texture coordinates carried over to the art they are pasted over.  Coordinates are
	 * stored against a tile's place on its page, so a repack between the copy and the paste moves them, and so does a
	 * reload.
	 *
	 * @return List<Drawable> The drawables, still naming the copied tiles.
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
	 * The tile a copied one is pasted over.
	 *
	 * @param AtlasTile copiedTile The copied tile.
	 * @return AtlasTile The tile of [document].
	 */
	private fun tileFor(copiedTile: AtlasTile): AtlasTile = document.atlas.tileById.getValue(tileCopies.getValue(copiedTile.id))

	/**
	 * How coordinates over a copied tile's art move to the art of the tile standing for it.  Each keeps naming the canvas
	 * pixel it named, as it does in a reload.  Without a record of where both were, the art is taken not to have moved.
	 *
	 * @param AtlasTile copiedTile The copied tile.
	 * @param AtlasTile tile       The tile of [document] standing for it.
	 * @return FloatArray? The affine ([artUvCarryAffine]), or null when the art is the same or has no size.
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
	 * How far the art of [tile] is from where a copied tile's was, on the canvas.  Two documents may have placed one file
	 * differently, so between those it is how far the layer is from where it was in the file.
	 *
	 * @param AtlasTile copiedTile The copied tile.
	 * @param AtlasTile tile       The tile of [document] standing for it.
	 * @return Pair<Int, Int> How far right and down, in pixels.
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
 * Finds the art of [copied] in this model, and adds what is not there with the artwork entries it came from.
 *
 * A reload replaces a tile with one of the same lineage, and undoing the reload brings the first one back.  Either
 * stands for the other, so the model never holds two tiles of one lineage.  A tile that is added is on no page, since
 * another may have taken its place on the one it was on.
 *
 * From another document a tile's id says nothing here, so it goes by the one made from its pixels
 * ([CopiedTile.pastedId]).  Where this document has art of the same layer of the same file, that is used instead.
 *
 * @param PuppetModel copied The copied objects' model.
 * @param CopiedFrom  from   The document they were copied from.
 * @return PastedArt The art to paste over.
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
 * The id a copied tile has where it is pasted, when nothing there stands for it.
 *
 * @param AtlasTile copiedTile The copied tile.
 * @return AtlasTileId The id.
 */
private fun CopiedFrom.idOf(copiedTile: AtlasTile): AtlasTileId =
	when (this) {
		is CopiedFrom.ThisDocument -> copiedTile.id
		is CopiedFrom.AnotherDocument -> art.getValue(copiedTile.id).pastedId
	}

/**
 * This model with tiles it had when they were copied put back, and the artwork entries they came from.
 *
 * @param PuppetModel     copied  The copied objects' model.
 * @param List<AtlasTile> missing The tiles of it to put back.
 * @return PuppetModel The model with them.
 */
private fun PuppetModel.withArtBack(copied: PuppetModel, missing: List<AtlasTile>): PuppetModel {
	val listedIds = sources.mapTo(HashSet()) { source -> source.id }
	val namedIds = missing.mapNotNullTo(HashSet()) { tile -> tile.source?.sourceId }
	val allSources = sources + copied.sources.filter { source -> source.id in namedIds && source.id !in listedIds }
	val tiles = missing.map { tile -> tile.copy(placement = null, pinned = false, source = tile.source?.takeIf { layer -> allSources.any { source -> source.id == layer.sourceId } }) }

	return copy(atlas = atlas.copy(tiles = atlas.tiles + tiles), sources = allSources)
}

/**
 * This model with tiles of another document added, each bound to a layer of a listed artwork file, so that a reload
 * finds it and an export can write it.
 *
 * @param PuppetModel                copied  The copied objects' model.
 * @param List<AtlasTile>            missing The tiles of it to add.
 * @param CopiedFrom.AnotherDocument from    The document they are from.
 * @return PuppetModel The model with them.
 */
private fun PuppetModel.withArtOfAnother(copied: PuppetModel, missing: List<AtlasTile>, from: CopiedFrom.AnotherDocument): PuppetModel {
	val entries = ArtworkEntries(this, copied, from)
	val tiles = missing.map { tile -> tile.copy(id = from.idOf(tile), placement = null, pinned = false, replaces = null, source = entries.bindingFor(tile)) }

	return copy(atlas = atlas.copy(tiles = atlas.tiles + tiles), sources = entries.all())
}

/**
 * The artwork entries of a document as tiles of another one are bound to them.
 *
 * @param PuppetModel                document The model being pasted into.
 * @param PuppetModel                copied   The copied objects' model.
 * @param CopiedFrom.AnotherDocument from     The document they were copied from.
 */
private class ArtworkEntries(
	private val document: PuppetModel,
	private val copied: PuppetModel,
	private val from: CopiedFrom.AnotherDocument,
) {
	private val takenIds = (document.sources + from.opened.sources).mapTo(HashSet()) { source -> source.id }

	/** The layers of the document's own entries that a tile is bound to now. */
	private val newlyBound = HashSet<Pair<ArtSourceId, String>>()

	/** The id each copied file is listed under, for those that get an entry, by the id it was copied with. */
	private val addedIdByFile = LinkedHashMap<ArtSourceId, ArtSourceId>()

	/** The keys of the layers in use of each of those files. */
	private val keysInUse = HashMap<ArtSourceId, HashSet<String>>()

	/** The entries of art that came from no file. */
	private val singleLayers = ArrayList<ArtSource>()

	/**
	 * Binds a copied tile: to a layer the document lists already and has no art of, when it is the same art, and else to
	 * an entry of the pasted art's own.
	 *
	 * @param AtlasTile tile The copied tile.
	 * @return SourceLayerRef The layer, in an entry of [all].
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
	 * Every entry: the document's own, then the added ones.
	 *
	 * An added file is listed with the layers nothing is drawn from ignored, or a reload would bring in the rest of the
	 * file.  One of those the file had already lost is not listed at all.
	 *
	 * @return List<ArtSource> The entries.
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
	 * Whether a listed layer that has no art here is the art of a copied tile: at the same place in the file, of the same
	 * size, and with the same pixels.
	 *
	 * An entry that came from a CMO3 has no word on the pixels.  One the opened file had is then taken to be other art,
	 * because an export would write the pixels that file holds for the layer.
	 *
	 * @param ArtSourceLayer row   The listed layer.
	 * @param AtlasTile      tile  The copied tile.
	 * @param ArtSource      file  The file it was copied with.
	 * @param ArtSourceLayer layer Its layer in that file.
	 * @return Boolean True when it is.
	 */
	private fun ArtSource.showsArtOf(row: ArtSourceLayer, tile: AtlasTile, file: ArtSource, layer: ArtSourceLayer): Boolean {
		val hasItsPixels = if (row.contentHash == null) from.opened.sources.none { source -> source.id == id } else row.contentHash == from.art.getValue(tile.id).contentHash

		return row.present && hasItsPixels && row.width == tile.width && row.height == tile.height && placeInFileOf(row) == file.placeInFileOf(layer)
	}

	/**
	 * Lists art that came from no known layer as a file of one layer, placed where the drawables over it have it.
	 *
	 * @param AtlasTile tile The copied tile.
	 * @return SourceLayerRef That layer.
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
	 * An id for an entry, taken by none of the document's and none the opened file had.
	 *
	 * @return ArtSourceId The id.
	 */
	private fun freeId(): ArtSourceId = generateSequence(0) { number -> number + 1 }.map { number -> ArtSourceId("art-$number") }.first(takenIds::add)
}

/**
 * The tile of this model whose art is the same layer of the same file as a copied one's.
 *
 * @param PuppetModel copied The copied objects' model.
 * @param AtlasTile   tile   The copied tile.
 * @return AtlasTile? The tile, or null when there is none.
 */
private fun PuppetModel.tileOfSameLayer(copied: PuppetModel, tile: AtlasTile): AtlasTile? {
	val file = copied.artFileOf(tile) ?: return null
	val layerKey = tile.source?.layerKey
	val listedIds = sources.filter { source -> source.isSameFileAs(file) }.mapTo(HashSet()) { source -> source.id }

	return atlas.tiles.firstOrNull { held -> held.source?.let { layer -> layer.sourceId in listedIds && layer.layerKey == layerKey } == true }
}

/**
 * The artwork file a tile of this model came from.
 *
 * @param AtlasTile tile The tile.
 * @return ArtSource? The file, or null when the model lists none for it.
 */
private fun PuppetModel.artFileOf(tile: AtlasTile): ArtSource? = tile.source?.let { layer -> sources.firstOrNull { source -> source.id == layer.sourceId } }

/**
 * Whether this and another document's entry are one file: at the same path, or read from the same bytes.
 *
 * @param ArtSource other The other document's entry.
 * @return Boolean True when they are.
 */
private fun ArtSource.isSameFileAs(other: ArtSource): Boolean = (path != null && path == other.path) || (contentHash != null && contentHash == other.contentHash)

/**
 * Where a layer is in the file itself, whatever place on the canvas the document gave the file.
 *
 * @param ArtSourceLayer layer The layer, one of this file's.
 * @return Pair<Int, Int> Its left and top edge.
 */
private fun ArtSource.placeInFileOf(layer: ArtSourceLayer): Pair<Int, Int> = layer.left - offsetX to layer.top + offsetZ