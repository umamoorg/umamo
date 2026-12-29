package org.umamo.runtime.model

import kotlin.math.roundToInt

/**
 * Placement and dimensions of a source-art layer on the document canvas, in source pixels.
 *
 * @property Int left   Left edge in canvas pixels.
 * @property Int top    Top edge in canvas pixels, with y pointing down as in [ArtSourceLayer.top].
 * @property Int width  Width in pixels.
 * @property Int height Height in pixels.
 */
data class ArtFrame(
	val left: Int,
	val top: Int,
	val width: Int,
	val height: Int,
)

/**
 * Computes the affine transform that remaps normalized texture coordinates from [from] to [to] so each
 * vertex continues to sample the same canvas pixel.
 *
 * @param ArtFrame from Source art frame.
 * @param ArtFrame to   Replacement art frame.
 * @return FloatArray The 2×3 row-major affine matrix.
 * @pre [to] has positive width and height.
 */
fun artUvCarryAffine(from: ArtFrame, to: ArtFrame): FloatArray =
	floatArrayOf(
		from.width.toFloat() / to.width,
		0f,
		(from.left - to.left).toFloat() / to.width,
		0f,
		from.height.toFloat() / to.height,
		(from.top - to.top).toFloat() / to.height,
	)

/**
 * Estimates a layer's canvas origin from the meshes that sample it, rounding the mean vertex-to-pixel
 * offset to whole pixels.  Used when no source artwork file supplies layer bounds.
 *
 * @param List<Pair<FloatArray, FloatArray>> meshes Pairs of canvas positions and normalized art UVs per mesh.
 * @param Int                                width  Art width in pixels.
 * @param Int                                height Art height in pixels.
 * @return ArtFrame Estimated frame, placed at (0, 0) when [meshes] contains no vertices.
 */
fun fittedArtFrame(meshes: List<Pair<FloatArray, FloatArray>>, width: Int, height: Int): ArtFrame {
	var sumX = 0.0
	var sumY = 0.0
	var vertexTotal = 0

	for ((positions, artUvs) in meshes) {
		val vertexCount = minOf(positions.size, artUvs.size) / 2

		for (vertexIndex in 0 until vertexCount) {
			sumX += positions[2 * vertexIndex] - artUvs[2 * vertexIndex].toDouble() * width
			sumY += positions[2 * vertexIndex + 1] - artUvs[2 * vertexIndex + 1].toDouble() * height
			vertexTotal++
		}
	}

	if (vertexTotal == 0) {
		return ArtFrame(0, 0, width, height)
	}

	return ArtFrame((sumX / vertexTotal).roundToInt(), (sumY / vertexTotal).roundToInt(), width, height)
}