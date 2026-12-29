package org.umamo.render

import org.umamo.format.art.LayerBounds
import org.umamo.format.art.analyzeAlpha
import org.umamo.format.atlas.AtlasPackItem
import org.umamo.format.atlas.AtlasPackOptions
import org.umamo.format.atlas.AtlasPackPlacement
import org.umamo.format.atlas.AtlasTilePlacement
import org.umamo.format.atlas.composeAtlasPagesAffine
import org.umamo.format.raster.RasterImage
import org.umamo.runtime.model.AtlasComposition
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.placementAffine

/*
 * Atlas page derivation from authored tile placements and source art.  Imported documents bypass this
 * while their original atlas is unchanged; once a tile moves, the full page set (including imported
 * placements) derives here.
 *
 * Separated into planning (resolving pixels, trims, and page affines without allocating pages) and
 * composing so the placement gizmo can inspect footprints using the same data the composer draws.
 */

/**
 * Rotation angle representing one counter-clockwise packer quarter turn in [placementAffine]'s y-down frame.
 * The packer maps trim-local (u, v) to (v, -u), which corresponds to -90 degrees.
 */
private const val QUARTER_TURN_DEGREES = -90f

/**
 * Returns the opaque sub-rectangle of [raster] at [alphaThreshold], or null if no pixel is opaque.
 *
 * @param DecodedImage raster         Tile's decoded source art.
 * @param Int          alphaThreshold Atlas trim threshold (`PuppetAtlas.composition`).
 * @return LayerBounds? Opaque sub-rectangle in raster-local coordinates.
 */
public fun derivedTileTrim(raster: DecodedImage, alphaThreshold: Int): LayerBounds? =
	analyzeAlpha(raster.width, raster.height, raster.rgba, alphaThreshold)?.opaqueBounds

/**
 * Extracts the derivation-relevant composition policy from [options].
 *
 * @param AtlasPackOptions options Options used for packing.
 * @return AtlasComposition Trim threshold and extrude settings as model state.
 */
fun atlasCompositionOf(options: AtlasPackOptions): AtlasComposition = AtlasComposition(options.alphaThreshold, options.extrude)

/**
 * Converts an [AtlasPackPlacement] to an authored [AtlasPlacement] with trim origin folded into position
 * and unit scale.  Supports 0 or 1 counter-clockwise quarter turns (0 or -90 degrees).
 *
 * @param AtlasPackPlacement packPlacement Packer output for one tile.
 * @return AtlasPlacement Equivalent authored placement.
 */
fun atlasPlacementFromPack(packPlacement: AtlasPackPlacement): AtlasPlacement {
	require(packPlacement.quarterTurns in 0..1) {
		"tile '${packPlacement.key}' has an unsupported rotation: ${packPlacement.quarterTurns} quarter turns"
	}

	return if (packPlacement.quarterTurns == 0) {
		AtlasPlacement(
			pageIndex = packPlacement.pageIndex,
			positionX = (packPlacement.pageX - packPlacement.trimLeft).toFloat(),
			positionY = (packPlacement.pageY - packPlacement.trimTop).toFloat(),
			scaleX = 1f,
			scaleY = 1f,
			rotationDegrees = 0f,
		)
	} else {
		AtlasPlacement(
			pageIndex = packPlacement.pageIndex,
			positionX = (packPlacement.pageX - packPlacement.trimTop).toFloat(),
			positionY = (packPlacement.pageY + packPlacement.trimWidth + packPlacement.trimLeft).toFloat(),
			scaleX = 1f,
			scaleY = 1f,
			rotationDegrees = QUARTER_TURN_DEGREES,
		)
	}
}

/**
 * Resolved inputs for atlas composition: pixels, trims, and tile-to-page affines.
 *
 * @property List items      Placed tiles' pixels keyed by tile id.
 * @property List placements Placed tiles' trims and affines.
 * @property Map  trimByTile Opaque trim rectangle per drawn tile.
 */
class AtlasDerivationPlan(
	val items: List<AtlasPackItem>,
	val placements: List<AtlasTilePlacement>,
	val trimByTile: Map<AtlasTileId, LayerBounds>,
)

/**
 * Resolves [model]'s atlas placements without composing page buffers.
 * Returns null only on document faults (missing page index, unreadable raster, or mismatched dimensions).
 * Thread-safe.
 *
 * @param PuppetModel      model      Model whose atlas to resolve.
 * @param SourceArtRasters artRasters Source-art pixel store.
 * @return AtlasDerivationPlan? Plan, or null if the atlas cannot be derived.
 */
fun planAtlasDerivation(model: PuppetModel, artRasters: SourceArtRasters): AtlasDerivationPlan? {
	val atlas = model.atlas
	val items = ArrayList<AtlasPackItem>()
	val placements = ArrayList<AtlasTilePlacement>()
	val trimByTile = HashMap<AtlasTileId, LayerBounds>()

	for (tile in atlas.tiles) {
		val placement = tile.placement ?: continue

		if (placement.pageIndex !in atlas.pages.indices) {
			return null
		}

		val raster = artRasters.decodeRaster(tile.id) ?: return null

		if (raster.width != tile.width || raster.height != tile.height) {
			return null
		}

		// Reconstruct the packer's opaque trim using the stored threshold.
		val trim = derivedTileTrim(raster, atlas.composition.alphaThreshold) ?: continue
		trimByTile[tile.id] = trim
		items.add(AtlasPackItem(tile.id.raw, raster.width, raster.height, raster.rgba))
		placements.add(AtlasTilePlacement(tile.id.raw, placement.pageIndex, trim, placementAffine(placement)))
	}

	return AtlasDerivationPlan(items, placements, trimByTile)
}

/**
 * Composes [PuppetTextures] from [model]'s authored placements and decoded source art.
 * For generated page sets, [PuppetTextures.atlases] is index-parallel to `PuppetAtlas.pages`.
 * Thread-safe.
 *
 * @param PuppetModel      model              Model whose atlas to compose.
 * @param SourceArtRasters artRasters         Source-art pixel store.
 * @param Boolean          premultipliedAlpha Texture-convention flag carried through.
 * @return PuppetTextures? Composed page set, or null if the atlas cannot be derived.
 */
fun deriveAtlasTextures(
	model: PuppetModel,
	artRasters: SourceArtRasters,
	premultipliedAlpha: Boolean,
): PuppetTextures? {
	val plan = planAtlasDerivation(model, artRasters) ?: return null
	val atlas = model.atlas
	val pages =
		composeAtlasPagesAffine(
			pageWidths = IntArray(atlas.pages.size) { pageIndex -> atlas.pages[pageIndex].width },
			pageHeights = IntArray(atlas.pages.size) { pageIndex -> atlas.pages[pageIndex].height },
			items = plan.items,
			placements = plan.placements,
			extrude = atlas.composition.extrude,
		)

	return generatedPuppetTextures(pages, model, premultipliedAlpha)
}

/**
 * Wraps composed [pages] as [PuppetTextures], index-parallel to `PuppetAtlas.pages`.
 * Includes placed tiles not currently referenced by any drawable.
 *
 * @param List        pages              Composed pages in model order.
 * @param PuppetModel model              Model supplying drawable bindings.
 * @param Boolean     premultipliedAlpha Texture-convention flag carried through.
 * @return PuppetTextures Wrapped page set.
 */
fun generatedPuppetTextures(
	pages: List<RasterImage>,
	model: PuppetModel,
	premultipliedAlpha: Boolean,
): PuppetTextures =
	PuppetTextures(
		atlases = pages.map { page -> DecodedImage(page.rgba, page.width, page.height) },
		atlasIndexByDrawableId = generatedAtlasIndexByDrawableId(model),
		premultipliedAlpha = premultipliedAlpha,
		atlasIndexByTileId = model.atlas.tiles.mapNotNull { tile -> tile.placement?.let { placement -> tile.id to placement.pageIndex } }.toMap(),
	)

/**
 * Maps each drawable bound to a placed tile to that tile's page index.
 *
 * @param PuppetModel model Model whose bindings to map.
 * @return Map Drawable raw id to page index.
 */
fun generatedAtlasIndexByDrawableId(model: PuppetModel): Map<String, Int> {
	val placementByTileId = model.atlas.tiles.associateBy({ tile -> tile.id }, { tile -> tile.placement })
	val atlasIndexByDrawableId = HashMap<String, Int>()

	for (drawable in model.drawables) {
		val tileId = drawable.atlasTileId ?: continue
		val placement = placementByTileId[tileId] ?: continue
		// Duplicated drawables look up their page under textureSourceId.
		atlasIndexByDrawableId[(drawable.textureSourceId ?: drawable.id).raw] = placement.pageIndex
	}

	return atlasIndexByDrawableId
}