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
 * The pixels each tile id stands for, as the import, the planner, and the matcher read them.  The store keeps those of
 * tiles an undo or a delete took out of the document.
 *
 * @param SourceArtRasters artRasters The document's raster store.
 * @return Function The lookup, null for an id the store has no pixels for.
 */
internal fun tileRasterLookup(artRasters: SourceArtRasters): (AtlasTileId) -> LayerRaster? =
	{ tileId -> artRasters.decodeRaster(tileId)?.let { decoded -> LayerRaster(decoded.width, decoded.height, decoded.rgba) } }

/**
 * Pre-warms the session's page resolver with the pages a pass composed, when it composed any; a pass
 * that packed nothing leaves the resolver to the pages it already holds.
 *
 * @param AtlasRepackHost host     The session's resolver.
 * @param PuppetModel     model    The model whose atlas the pages belong to.
 * @param PuppetTextures? textures The pages, or null when the pass packed nothing.
 */
internal fun prewarmPages(host: AtlasRepackHost, model: PuppetModel, textures: PuppetTextures?) {
	if (textures != null) {
		host.sessionAtlasPages?.prewarm(model.atlas, textures)
	}
}

/**
 * Lands an adjustment of an artwork operation: The pixels and pages it made, then the model that needs them.
 *
 * A superseded adjustment hands over nothing.  The document may have given the ids it planned to other tiles by then,
 * and their pixels must stay as they are.
 *
 * @param AtlasRepackHost     host          The session, raster store, and resolver.
 * @param AdjustableOperation record        The record with the adjusted parameters.
 * @param PuppetModel         model         The recomputed model.
 * @param PuppetTextures?     textures      The pages, or null when the adjustment packed nothing.
 * @param Map                 decodedByTile The new tiles' pixels.
 * @return Boolean False when the adjustment was superseded and nothing was applied.
 */
internal fun landAdjustment(host: AtlasRepackHost, record: AdjustableOperation, model: PuppetModel, textures: PuppetTextures?, decodedByTile: Map<AtlasTileId, DecodedImage>): Boolean {
	if (!host.session.isStillAdjustable(record)) {
		return false
	}

	host.artRasters.addDecoded(decodedByTile)
	prewarmPages(host, model, textures)

	return host.session.amendLastCommit(record, model)
}