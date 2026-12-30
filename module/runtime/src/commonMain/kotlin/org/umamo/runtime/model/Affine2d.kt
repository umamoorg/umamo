package org.umamo.runtime.model

import kotlin.math.cos
import kotlin.math.sin

/*
 * The 2x3 affine algebra every 2D transform in the project shares: an atlas placement, a uv frame, a whole
 * object moved in world space, a warp's every lattice moved as one.  Each affine is row-major
 * (m00, m01, m02, m10, m11, m12): x' = m00 x + m01 y + m02, y' = m10 x + m11 y + m12, in whatever space the
 * caller's points are in - the builders here know no frame, so a y-down page and a z-up world read them alike.
 */

/**
 * How flat a point set may be and still be fitted ([fitAffine]): about 30000 times as long as it is wide.  Points on one
 * line stay under it whatever way the line runs, since storing them as floats puts them only that far off it.
 */
private const val FLATTEST_FITTED_SPREAD = 1e-9

/**
 * The affine that changes nothing.
 *
 * @return FloatArray The affine.
 */
fun identityAffine(): FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)

/**
 * Whether [affine] changes nothing: the identity to the last digit, which is what a move by no distance, a turn by no
 * angle, and a scale by 1 each build.
 *
 * @param FloatArray affine The affine (m00, m01, m02, m10, m11, m12).
 * @return Boolean True for the identity.
 */
fun isIdentityAffine(affine: FloatArray): Boolean =
	affine[0] == 1f && affine[1] == 0f && affine[2] == 0f && affine[3] == 0f && affine[4] == 1f && affine[5] == 0f

/**
 * The translation by ([deltaX], [deltaY]).
 *
 * @param Float deltaX The move along the space's first axis.
 * @param Float deltaY The move along its second axis.
 * @return FloatArray The affine.
 */
fun translationAffine(deltaX: Float, deltaY: Float): FloatArray = floatArrayOf(1f, 0f, deltaX, 0f, 1f, deltaY)

/**
 * The rotation by [radians] about ([pivotX], [pivotY]), turning the first axis toward the second.
 *
 * @param Float pivotX  The pivot on the first axis.
 * @param Float pivotY  The pivot on the second axis.
 * @param Float radians The angle.
 * @return FloatArray The affine.
 */
fun rotationAboutAffine(pivotX: Float, pivotY: Float, radians: Float): FloatArray {
	val cosine = cos(radians)
	val sine = sin(radians)

	return floatArrayOf(
		cosine,
		-sine,
		pivotX - cosine * pivotX + sine * pivotY,
		sine,
		cosine,
		pivotY - sine * pivotX - cosine * pivotY,
	)
}

/**
 * The scale by ([factorX], [factorY]) about ([pivotX], [pivotY]), along the space's own axes.
 *
 * @param Float pivotX  The pivot on the first axis.
 * @param Float pivotY  The pivot on the second axis.
 * @param Float factorX The factor along the first axis.
 * @param Float factorY The factor along the second axis.
 * @return FloatArray The affine.
 */
fun scaleAboutAffine(pivotX: Float, pivotY: Float, factorX: Float, factorY: Float): FloatArray =
	floatArrayOf(factorX, 0f, pivotX - factorX * pivotX, 0f, factorY, pivotY - factorY * pivotY)

/**
 * Composes two 2x3 affines: the result applies [inner] first, then [outer].
 *
 * @param FloatArray outer The affine applied second.
 * @param FloatArray inner The affine applied first.
 * @return FloatArray The composition, a fresh array.
 */
fun composeAffine(outer: FloatArray, inner: FloatArray): FloatArray =
	floatArrayOf(
		outer[0] * inner[0] + outer[1] * inner[3],
		outer[0] * inner[1] + outer[1] * inner[4],
		outer[0] * inner[2] + outer[1] * inner[5] + outer[2],
		outer[3] * inner[0] + outer[4] * inner[3],
		outer[3] * inner[1] + outer[4] * inner[4],
		outer[3] * inner[2] + outer[4] * inner[5] + outer[5],
	)

/**
 * Inverts a 2x3 affine, turning a mapping into a frame into the mapping back out of it.
 *
 * @param FloatArray affine The affine to invert (m00, m01, m02, m10, m11, m12).
 * @return FloatArray? The inverse, or null when the affine is degenerate (a zero determinant).
 */
fun invertAffine(affine: FloatArray): FloatArray? {
	if (affine.size < 6) {
		return null
	}

	val determinant = affine[0] * affine[4] - affine[1] * affine[3]

	if (determinant == 0f) {
		return null
	}

	val m00 = affine[4] / determinant
	val m01 = -affine[1] / determinant
	val m10 = -affine[3] / determinant
	val m11 = affine[0] / determinant

	return floatArrayOf(
		m00,
		m01,
		-(m00 * affine[2] + m01 * affine[5]),
		m10,
		m11,
		-(m10 * affine[2] + m11 * affine[5]),
	)
}

/**
 * The affine that carries [from] closest to [to], point by point, by least squares: the exact one where an affine relates
 * the two at all.
 *
 * @param FloatArray from The interleaved (x, y) pairs to carry.
 * @param FloatArray to   Where each should land, as many pairs.
 * @return FloatArray? The affine, or null when [from] lies on one line or in one place, which fixes no affine, or the two
 *                     hold different numbers of points.
 */
fun fitAffine(from: FloatArray, to: FloatArray): FloatArray? {
	val pointCount = from.size / 2

	if (from.size != to.size || pointCount < 3) {
		return null
	}

	var fromMeanX = 0.0
	var fromMeanY = 0.0
	var toMeanX = 0.0
	var toMeanY = 0.0

	for (pointIndex in 0 until pointCount) {
		fromMeanX += from[pointIndex * 2]
		fromMeanY += from[pointIndex * 2 + 1]
		toMeanX += to[pointIndex * 2]
		toMeanY += to[pointIndex * 2 + 1]
	}

	fromMeanX /= pointCount
	fromMeanY /= pointCount
	toMeanX /= pointCount
	toMeanY /= pointCount

	// About their means the translation drops out, which leaves one 2x2 system for each row of the affine.
	var spreadXX = 0.0
	var spreadXY = 0.0
	var spreadYY = 0.0
	var crossXToX = 0.0
	var crossYToX = 0.0
	var crossXToY = 0.0
	var crossYToY = 0.0

	for (pointIndex in 0 until pointCount) {
		val fromX = from[pointIndex * 2] - fromMeanX
		val fromY = from[pointIndex * 2 + 1] - fromMeanY
		val toX = to[pointIndex * 2] - toMeanX
		val toY = to[pointIndex * 2 + 1] - toMeanY
		spreadXX += fromX * fromX
		spreadXY += fromX * fromY
		spreadYY += fromY * fromY
		crossXToX += fromX * toX
		crossYToX += fromY * toX
		crossXToY += fromX * toY
		crossYToY += fromY * toY
	}

	val determinant = spreadXX * spreadYY - spreadXY * spreadXY
	val spread = spreadXX + spreadYY

	if (determinant <= FLATTEST_FITTED_SPREAD * spread * spread) {
		return null
	}

	val m00 = (spreadYY * crossXToX - spreadXY * crossYToX) / determinant
	val m01 = (spreadXX * crossYToX - spreadXY * crossXToX) / determinant
	val m10 = (spreadYY * crossXToY - spreadXY * crossYToY) / determinant
	val m11 = (spreadXX * crossYToY - spreadXY * crossXToY) / determinant

	return floatArrayOf(
		m00.toFloat(),
		m01.toFloat(),
		(toMeanX - m00 * fromMeanX - m01 * fromMeanY).toFloat(),
		m10.toFloat(),
		m11.toFloat(),
		(toMeanY - m10 * fromMeanX - m11 * fromMeanY).toFloat(),
	)
}

/**
 * Applies a 2x3 affine to a whole interleaved point array.  A trailing odd component is left out rather than
 * half-mapped: the arrays are interleaved pairs, so an odd length is malformed input.
 *
 * @param FloatArray points The interleaved (x, y) pairs to map.
 * @param FloatArray affine The affine to apply.
 * @return FloatArray The mapped pairs, a fresh array of the same length.
 */
fun applyAffine(points: FloatArray, affine: FloatArray): FloatArray {
	val mapped = FloatArray(points.size)
	var componentIndex = 0

	while (componentIndex + 1 < points.size) {
		val x = points[componentIndex]
		val y = points[componentIndex + 1]
		mapped[componentIndex] = affine[0] * x + affine[1] * y + affine[2]
		mapped[componentIndex + 1] = affine[3] * x + affine[4] * y + affine[5]
		componentIndex += 2
	}

	return mapped
}