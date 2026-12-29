package org.umamo.ui.document

import org.umamo.interop.cmo3.export.modelPageRenderIndices
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.PuppetModel

/**
 * Returns a copy of these textures with each puppet tile mapped to its render page index.
 *
 * File page order follows drawable read order, which can differ from model page order.
 * Pages with no drawables referencing them are omitted from the map.
 *
 * @param PuppetModel puppet Puppet owning the tiles.
 * @return PuppetTextures Textures with populated [PuppetTextures.atlasIndexByTileId].
 */
internal fun PuppetTextures.withTilesOf(puppet: PuppetModel): PuppetTextures {
	val indexByModelPage = modelPageRenderIndices(puppet, atlasIndexByDrawableId)
	val atlasIndexByTileId =
		puppet.atlas.tiles
			.mapNotNull { tile -> tile.placement?.let { placement -> indexByModelPage.getOrNull(placement.pageIndex) }?.let { index -> tile.id to index } }
			.toMap()

	return PuppetTextures(atlases, atlasIndexByDrawableId, premultipliedAlpha, atlasIndexByTileId)
}