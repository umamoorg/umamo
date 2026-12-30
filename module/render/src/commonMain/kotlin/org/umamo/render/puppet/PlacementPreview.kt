package org.umamo.render.puppet

import org.umamo.render.DecodedImage
import org.umamo.runtime.model.PuppetAtlas

/**
 * One tile crop quad for a placement preview.  Samples the tile's resident layer texture when present;
 * otherwise uploads [crop] so drags avoid decoding the tile twice.
 *
 * @property String        tileKey      Atlas tile id identifying the layer texture to reuse.
 * @property DecodedImage? crop         Straight-alpha trim pixels uploaded if no layer texture is resident, or null.
 * @property FloatArray    quadToWorld  Unit-corner-to-display affine, row-major (m00 m01 m02 m10 m11 m12).
 * @property FloatArray    sampleAffine V-flipped quad-to-tile UV affine, row-major; uploaded [crop] uses identity.
 */
class PlacementCropQuad(
	val tileKey: String,
	val crop: DecodedImage?,
	val quadToWorld: FloatArray,
	val sampleAffine: FloatArray,
)

/**
 * Placement drag preview drawn over a UV scene's page and under its islands: scrims over old trims,
 * moved tile crops, and ghost crops for a committed move while its pages compose.  Compared by identity.
 *
 * @property OverlayColor            scrimColor Scrim straight-alpha color.
 * @property List<FloatArray>        scrimQuads Old trims as row-major unit-corner-to-display affines.
 * @property List<PlacementCropQuad> crops      Mover crops at their new placements.
 * @property PuppetAtlas?            ghostAtlas Atlas containing the committed ghost crops, or null.
 * @property List<PlacementCropQuad> ghostCrops Committed move crops at their committed placements.
 */
class PlacementPreview(
	val scrimColor: OverlayColor,
	val scrimQuads: List<FloatArray>,
	val crops: List<PlacementCropQuad>,
	val ghostAtlas: PuppetAtlas?,
	val ghostCrops: List<PlacementCropQuad>,
) {
	/**
	 * Returns the preview without its ghost, representing what a frame draws once the pages it applies are the ghost's.
	 *
	 * @return PlacementPreview The preview with no ghost crops.
	 */
	fun withoutGhost(): PlacementPreview = PlacementPreview(scrimColor, scrimQuads, crops, null, emptyList())
}