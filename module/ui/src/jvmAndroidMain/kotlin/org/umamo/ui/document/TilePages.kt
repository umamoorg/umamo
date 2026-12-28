package org.umamo.ui.document

import org.umamo.interop.cmo3.export.modelPageRenderIndices
import org.umamo.render.PuppetTextures
import org.umamo.runtime.model.PuppetModel

/**
 * The pages a file stores, with the page each tile of its puppet is on.
 *
 * A file's pages are in the order its drawables were read, which need not be the model's, so a tile's page is told by
 * the drawables over any tile beside it.  A page that no drawable is over is not among a CMO3's, and has no index here.
 *
 * @param PuppetModel puppet The file's puppet.
 * @return PuppetTextures The same pages.
 */
internal fun PuppetTextures.withTilesOf(puppet: PuppetModel): PuppetTextures {
	val indexByModelPage = modelPageRenderIndices(puppet, atlasIndexByDrawableId)
	val atlasIndexByTileId =
		puppet.atlas.tiles
			.mapNotNull { tile -> tile.placement?.let { placement -> indexByModelPage.getOrNull(placement.pageIndex) }?.let { index -> tile.id to index } }
			.toMap()

	return PuppetTextures(atlases, atlasIndexByDrawableId, premultipliedAlpha, atlasIndexByTileId)
}