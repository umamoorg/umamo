package org.umamo.edit.atlas

import org.umamo.edit.structure.removingDrawables
import org.umamo.edit.structure.withInsertions
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtworkAdditions
import org.umamo.runtime.model.ArtworkReload
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.withDerivedRenderRoot

/*
 * Pure copy-on-write source-artwork transforms over PuppetModel: binding tiles, adding artwork,
 * reloading changed files, deleting tiles, and ignoring layers.  Session wrappers live in
 * SessionArtworkEdits.
 */

/**
 * Replaces one tile's source binding, or unbinds it when [source] is null.
 * Returns [this] unchanged if the tile is missing or [source] names an unlisted art source.
 *
 * @param AtlasTileId     tileId The tile to rebind.
 * @param SourceLayerRef? source The new binding, or null to unbind.
 * @return PuppetModel The updated model, or [this] when refused or unchanged.
 */
fun PuppetModel.withTileSource(tileId: AtlasTileId, source: SourceLayerRef?): PuppetModel {
	val tileIndex = atlas.tiles.indexOfFirst { tile -> tile.id == tileId }

	if (tileIndex < 0) {
		return this
	}

	if (source != null && sources.none { candidate -> candidate.id == source.sourceId }) {
		return this
	}

	val tile = atlas.tiles[tileIndex]

	if (tile.source == source) {
		return this
	}

	val tiles = atlas.tiles.toMutableList()
	tiles[tileIndex] = tile.copy(source = source)

	return copy(atlas = atlas.copy(tiles = tiles))
}

/**
 * Appends an artwork file's source record, unplaced tiles, drawables, parts, and org-tree insertions,
 * then re-derives the render root.  Returns [this] if any added id collides or a target container is missing.
 *
 * @param ArtworkAdditions additions The delta to append.
 * @return PuppetModel The updated model, or [this] when refused.
 */
fun PuppetModel.withArtworkAdded(additions: ArtworkAdditions): PuppetModel {
	if (sources.any { source -> source.id == additions.source.id }) {
		return this
	}

	val existingTileIds = atlas.tiles.mapTo(HashSet()) { tile -> tile.id }
	val existingDrawableIds = drawables.mapTo(HashSet()) { drawable -> drawable.id }
	val existingPartIds = parts.mapTo(HashSet()) { part -> part.id }

	if (additions.tiles.any { tile -> tile.id in existingTileIds } ||
		additions.drawables.any { drawable -> drawable.id in existingDrawableIds } ||
		additions.parts.any { part -> part.id in existingPartIds } ||
		additions.insertions.any { insertion -> insertion.container != null && insertion.container !in existingPartIds }
	) {
		return this
	}

	val placed = withInsertions(additions.insertions)

	return copy(
		parts = placed.parts + additions.parts,
		drawables = drawables + additions.drawables,
		rootChildren = placed.rootChildren + additions.rootChildren,
		atlas = atlas.copy(tiles = atlas.tiles + additions.tiles),
		sources = sources + additions.source,
	).withDerivedRenderRoot()
}

/**
 * Removes [tileId] from the atlas.  Returns [this] if the tile is missing or still referenced by a drawable.
 *
 * @param AtlasTileId tileId The tile to remove.
 * @return PuppetModel The updated model, or [this] when refused.
 */
fun PuppetModel.withTileDeleted(tileId: AtlasTileId): PuppetModel {
	if (atlas.tileById[tileId] == null || drawables.any { drawable -> drawable.atlasTileId == tileId }) {
		return this
	}

	return copy(atlas = atlas.copy(tiles = atlas.tiles.filter { tile -> tile.id != tileId }))
}

/**
 * Sets the ignored flag on an unbound inventory layer row of [sourceId].
 * Returns [this] if the source or key is missing, a tile binds the key, or the flag is already set.
 *
 * @param ArtSourceId sourceId The source file id.
 * @param String      key      The layer's key within the source.
 * @param Boolean     ignored  True to exclude the layer from reload additions.
 * @return PuppetModel The updated model, or [this] when refused or unchanged.
 */
fun PuppetModel.withLayerIgnored(sourceId: ArtSourceId, key: String, ignored: Boolean): PuppetModel {
	val sourceIndex = sources.indexOfFirst { source -> source.id == sourceId }

	if (sourceIndex < 0) {
		return this
	}

	if (atlas.tiles.any { tile -> tile.source?.sourceId == sourceId && tile.source?.layerKey == key }) {
		return this
	}

	val source = sources[sourceIndex]
	val rowIndex = source.layers.indexOfFirst { row -> row.key == key }

	if (rowIndex < 0 || source.layers[rowIndex].ignored == ignored) {
		return this
	}

	val rows = source.layers.toMutableList()
	rows[rowIndex] = rows[rowIndex].copy(ignored = ignored)
	val updated = sources.toMutableList()
	updated[sourceIndex] = source.copy(layers = rows)

	return copy(sources = updated)
}

/**
 * Applies an [ArtworkReload] delta: replaces the source record, swaps superseded tiles, removes
 * retired tiles and their drawables, and inserts newly added layers.  Tiles are packed separately.
 * Returns [this] if the delta conflicts with the current model.
 *
 * @param ArtworkReload reload The delta to apply.
 * @return PuppetModel The reloaded model, or [this] when refused.
 */
fun PuppetModel.withArtworkReloaded(reload: ArtworkReload): PuppetModel {
	if (sources.none { source -> source.id == reload.source.id }) {
		return this
	}

	val existingTileIds = atlas.tiles.mapTo(HashSet()) { tile -> tile.id }
	val replacedIds = reload.replacedTiles.mapTo(HashSet()) { replaced -> replaced.oldId }

	if (replacedIds.size != reload.replacedTiles.size || replacedIds.any { oldId -> oldId !in existingTileIds }) {
		return this
	}

	val retiredIds = reload.retiredTiles.toSet()

	if (retiredIds.any { tileId -> tileId !in existingTileIds || tileId in replacedIds }) {
		return this
	}

	val additions = reload.additions
	val newTiles = reload.replacedTiles.map { replaced -> replaced.tile } + additions?.tiles.orEmpty()
	val existingDrawableIds = drawables.mapTo(HashSet()) { drawable -> drawable.id }
	val existingPartIds = parts.mapTo(HashSet()) { part -> part.id }

	if (newTiles.any { tile -> tile.id in existingTileIds } ||
		newTiles.mapTo(HashSet()) { tile -> tile.id }.size != newTiles.size ||
		additions?.drawables.orEmpty().any { drawable -> drawable.id in existingDrawableIds } ||
		additions?.parts.orEmpty().any { part -> part.id in existingPartIds } ||
		additions?.insertions.orEmpty().any { insertion -> insertion.container != null && insertion.container !in existingPartIds }
	) {
		return this
	}

	val newTileByOldId = reload.replacedTiles.associate { replaced -> replaced.oldId to replaced.tile.id }
	val movedDrawables =
		drawables.map { drawable ->
			val newTileId = drawable.atlasTileId?.let { tileId -> newTileByOldId[tileId] }
			val mesh = reload.drawableMeshes[drawable.id]
			val visible = reload.drawableVisibility[drawable.id]

			if (newTileId == null && mesh == null && visible == null) {
				drawable
			} else {
				drawable.copy(atlasTileId = newTileId ?: drawable.atlasTileId, mesh = mesh ?: drawable.mesh, isVisible = visible ?: drawable.isVisible)
			}
		}
	val keptTiles = atlas.tiles.filter { tile -> tile.id !in replacedIds && tile.id !in retiredIds }
	val placed = withInsertions(additions?.insertions.orEmpty())
	val reloaded =
		copy(
			parts = placed.parts + additions?.parts.orEmpty(),
			drawables = movedDrawables + additions?.drawables.orEmpty(),
			rootChildren = placed.rootChildren + additions?.rootChildren.orEmpty(),
			atlas = atlas.copy(tiles = keptTiles + newTiles),
			sources = sources.map { source -> if (source.id == reload.source.id) reload.source else source },
		)
	// Remove drawables referencing retired tiles along with all references to them.
	val retiredDrawables = reloaded.drawables.filter { drawable -> drawable.atlasTileId in retiredIds }.mapTo(HashSet()) { drawable -> drawable.id }

	return reloaded.removingDrawables(retiredDrawables).withDerivedRenderRoot()
}