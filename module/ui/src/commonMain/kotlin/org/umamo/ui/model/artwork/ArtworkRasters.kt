package org.umamo.ui.model.artwork

import org.umamo.edit.AdjustableOperation
import org.umamo.format.art.LayerRaster
import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.model.repack.AtlasRepackHost

/**
 * Returns a raster lookup backed by [artRasters], including tiles removed by undo or deletion.
 *
 * @param SourceArtRasters artRasters The document's raster store.
 * @return Function Lookup returning a raster, or null if the store has no pixels for that id.
 */
internal fun tileRasterLookup(artRasters: SourceArtRasters): (AtlasTileId) -> LayerRaster? =
	{ tileId -> artRasters.decodeRaster(tileId)?.let { decoded -> LayerRaster(decoded.width, decoded.height, decoded.rgba) } }

/**
 * Pre-warms the session's atlas page resolver with [textures], when present.
 *
 * @param AtlasRepackHost host     The session's resolver.
 * @param PuppetModel     model    The model whose atlas the pages belong to.
 * @param PuppetTextures? textures The composed pages, or null when no pack ran.
 */
internal fun prewarmPages(host: AtlasRepackHost, model: PuppetModel, textures: PuppetTextures?) {
	if (textures != null) {
		host.sessionAtlasPages?.prewarm(model.atlas, textures)
	}
}

/**
 * Commits an adjusted artwork operation by storing new tile rasters, pre-warming pages, and amending the last commit.
 * Returns false without modifying the store when the operation has been superseded, so reused tile ids keep their pixels.
 *
 * @param AtlasRepackHost     host          The session, raster store, and resolver.
 * @param AdjustableOperation record        The record with the adjusted parameters.
 * @param PuppetModel         model         The recomputed model.
 * @param PuppetTextures?     textures      The composed pages, or null when no pack ran.
 * @param Map                 decodedByTile Decoded pixels for newly added tiles.
 * @return Boolean False when the adjustment was superseded and nothing was applied.
 */
internal fun landAdjustment(host: AtlasRepackHost, record: AdjustableOperation, model: PuppetModel, textures: PuppetTextures?, decodedByTile: Map<AtlasTileId, DecodedImage>): Boolean {
	if (!host.session.isLatestAdjustment(record)) {
		return false
	}

	host.artRasters.addDecoded(decodedByTile)
	prewarmPages(host, model, textures)

	return host.session.amendLastCommit(record, model)
}