package org.umamo.runtime.model

import kotlin.math.roundToInt

/**
 * Where a piece of source art sits on the document canvas, in source pixels.
 *
 * @property Int left   Its left edge.
 * @property Int top    Its top edge, with y running down as in [ArtSourceLayer.top].
 * @property Int width  Its width.
 * @property Int height Its height.
 */
data class ArtFrame(
	val left: Int,
	val top: Int,
	val width: Int,
	val height: Int,
)

/**
 * The affine that carries texture coordinates from one piece of art to the art that replaces it, each still naming the
 * canvas pixel it named.  The mesh then stays where it is, and shows what the new art has there.  Coordinates on both
 * sides are normalized to their own art.
 *
 * @param ArtFrame from The art the coordinates are over.
 * @param ArtFrame to   The art that replaces it.
 * @return FloatArray The affine.
 * @pre [to] has a width and a height.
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
 * Where a piece of art sits on the canvas, worked out from the meshes over it, for art no artwork file says it of: the
 * mean offset between each vertex and the art pixel its coordinates name, in whole pixels as a layer's place is.
 *
 * @param List<Pair<FloatArray, FloatArray>> meshes Each mesh's canvas positions with its texture coordinates, normalized
 *   to the art.
 * @param Int                                width  The art's width.
 * @param Int                                height The art's height.
 * @return ArtFrame The place, at the canvas corner when there is no mesh to read it from.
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