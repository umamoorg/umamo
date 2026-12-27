package org.umamo.runtime.model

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