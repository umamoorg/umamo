package org.umamo.runtime.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Authored atlas placements and affine transforms between source-art and atlas-page coordinates.
 *
 * Lives in :runtime because the renderer, UV editor, and CMO3 export all need it, and :interop cannot
 * depend on :render.
 */

/**
 * Where one tile's upright source art sits on an atlas page, as translation, scale, and rotation.
 *
 * Stored as TRS because source formats carry arbitrary rotation and scale.  Rotation is in degrees
 * counter-clockwise about the layer origin, applied after scale, in page pixels with y running down
 * (v = 0 is the top row).
 *
 * [pageIndex] indexes [PuppetAtlas.pages] in document order.  For imported documents this is separate
 * from the renderer's page numbering, which collects pages in drawable-encounter order and renumbers
 * when a decode fails.  For Umamo-generated page sets, both lists are index-parallel.
 *
 * @property Int   pageIndex       The atlas page the art packs onto, indexing [PuppetAtlas.pages].
 * @property Float positionX       The packing origin's x on the page, in pixels (fractional in real files).
 * @property Float positionY       The packing origin's y on the page, in pixels.
 * @property Float scaleX          The horizontal scale the packer applied (negative mirrors).
 * @property Float scaleY          The vertical scale the packer applied (negative mirrors).
 * @property Float rotationDegrees The rotation the packer applied, counter-clockwise degrees.
 */
data class AtlasPlacement(
	val pageIndex: Int,
	val positionX: Float,
	val positionY: Float,
	val scaleX: Float,
	val scaleY: Float,
	val rotationDegrees: Float,
)

/**
 * One drawable's resolved link to its source art and the atlas-to-layer coordinate mapping.
 *
 * A null [placement] means the drawable samples its art directly, so its stored UVs already address
 * the tile image and the mapping is the identity.
 *
 * @property String          layerKey   The tile this drawable samples.
 * @property AtlasPlacement? placement  The packing transform, or null when the drawable samples the art directly.
 * @property Int             pageWidth  The atlas page's width in pixels.
 * @property Int             pageHeight The atlas page's height in pixels.
 */
data class DrawableLayerBinding(
	val layerKey: String,
	val placement: AtlasPlacement?,
	val pageWidth: Int,
	val pageHeight: Int,
)

/**
 * Returns the inverse of [placement] as a 2x3 affine (m00, m01, m02, m10, m11, m12) mapping page
 * pixels back to layer pixels.
 *
 * @param AtlasPlacement placement The packing transform to invert.
 * @return FloatArray? The inverse affine, or null when the placement is degenerate (a zero scale).
 */
fun inversePlacementAffine(placement: AtlasPlacement): FloatArray? {
	if (placement.scaleX == 0f || placement.scaleY == 0f) {
		return null
	}

	val radians = placement.rotationDegrees.toDouble() * PI / 180.0
	val cosine = cos(radians)
	val sine = sin(radians)
	// R(-angle) then S^-1, i.e. rows scaled by the inverse scale after the transposed rotation.
	val m00 = (cosine / placement.scaleX).toFloat()
	val m01 = (sine / placement.scaleX).toFloat()
	val m10 = (-sine / placement.scaleY).toFloat()
	val m11 = (cosine / placement.scaleY).toFloat()

	return floatArrayOf(
		m00,
		m01,
		-(m00 * placement.positionX + m01 * placement.positionY),
		m10,
		m11,
		-(m10 * placement.positionX + m11 * placement.positionY),
	)
}

/**
 * Returns the forward transform of [placement] as a 2x3 affine (m00, m01, m02, m10, m11, m12) mapping
 * layer pixels to page pixels.
 *
 * @param AtlasPlacement placement The packing transform.
 * @return FloatArray The forward affine.
 */
fun placementAffine(placement: AtlasPlacement): FloatArray {
	val radians = placement.rotationDegrees.toDouble() * PI / 180.0
	val cosine = cos(radians)
	val sine = sin(radians)

	return floatArrayOf(
		(cosine * placement.scaleX).toFloat(),
		(-sine * placement.scaleY).toFloat(),
		placement.positionX,
		(sine * placement.scaleX).toFloat(),
		(cosine * placement.scaleY).toFloat(),
		placement.positionY,
	)
}

/**
 * The atlas-page pixel a layer pixel packs to (the forward transform).
 *
 * @param AtlasPlacement placement The packing transform.
 * @param Float          layerX    The layer-local x in pixels.
 * @param Float          layerY    The layer-local y in pixels.
 * @return FloatArray The (x, y) page pixel.
 */
fun atlasPixelOf(placement: AtlasPlacement, layerX: Float, layerY: Float): FloatArray {
	val radians = placement.rotationDegrees.toDouble() * PI / 180.0
	val cosine = cos(radians)
	val sine = sin(radians)
	val scaledX = layerX * placement.scaleX
	val scaledY = layerY * placement.scaleY

	return floatArrayOf(
		(cosine * scaledX - sine * scaledY).toFloat() + placement.positionX,
		(sine * scaledX + cosine * scaledY).toFloat() + placement.positionY,
	)
}

/**
 * The layer pixel an atlas-page pixel came from (the inverse transform).
 *
 * @param AtlasPlacement placement The packing transform.
 * @param Float          atlasX    The page x in pixels.
 * @param Float          atlasY    The page y in pixels.
 * @return FloatArray? The (x, y) layer pixel, or null when the placement is degenerate.
 */
fun layerPixelOf(placement: AtlasPlacement, atlasX: Float, atlasY: Float): FloatArray? {
	val inverse = inversePlacementAffine(placement) ?: return null

	return floatArrayOf(
		inverse[0] * atlasX + inverse[1] * atlasY + inverse[2],
		inverse[3] * atlasX + inverse[4] * atlasY + inverse[5],
	)
}

/**
 * Returns the normalized atlas-UV to layer-UV mapping for [binding] as a 2x3 affine.
 *
 * A binding with no placement returns the identity affine.
 *
 * @param DrawableLayerBinding binding     The drawable's binding.
 * @param Int                  layerWidth  The source tile's width in pixels.
 * @param Int                  layerHeight The source tile's height in pixels.
 * @return FloatArray? The atlas-uv to layer-uv affine, or null when it cannot be formed.
 */
fun layerUvAffineOf(binding: DrawableLayerBinding, layerWidth: Int, layerHeight: Int): FloatArray? {
	val placement = binding.placement ?: return identityAffine()

	if (layerWidth <= 0 || layerHeight <= 0) {
		return null
	}

	val inverse = inversePlacementAffine(placement) ?: return null

	return floatArrayOf(
		inverse[0] * binding.pageWidth / layerWidth,
		inverse[1] * binding.pageHeight / layerWidth,
		inverse[2] / layerWidth,
		inverse[3] * binding.pageWidth / layerHeight,
		inverse[4] * binding.pageHeight / layerHeight,
		inverse[5] / layerHeight,
	)
}

/**
 * Maps a drawable's stored texture coordinates into its source tile's own [0,1] frame - the mapping a
 * layer view draws.
 *
 * @param FloatArray           atlasUvs    The drawable's stored texture coordinates, interleaved (u, v).
 * @param DrawableLayerBinding binding     The drawable's binding.
 * @param Int                  layerWidth  The source tile's width in pixels.
 * @param Int                  layerHeight The source tile's height in pixels.
 * @return FloatArray? The layer-frame uvs, or null when the mapping cannot be formed.
 */
fun layerUvsFromAtlasUvs(
	atlasUvs: FloatArray,
	binding: DrawableLayerBinding,
	layerWidth: Int,
	layerHeight: Int,
): FloatArray? {
	val affine = layerUvAffineOf(binding, layerWidth, layerHeight) ?: return null

	return applyAffine(atlasUvs, affine)
}