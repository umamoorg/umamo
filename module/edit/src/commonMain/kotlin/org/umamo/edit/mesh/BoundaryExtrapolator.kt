package org.umamo.edit.mesh

import org.umamo.geometry.packVertexPair

/**
 * How what an old mesh's vertices hold continues past its own boundary, for new vertices that fall
 * outside it.
 *
 * A vertex outside the old mesh is anchored at the nearest point of the boundary, which lies on a
 * boundary FEATURE (one old vertex, or one old edge), and moves away from it by a linear map: the
 * 2x2 linear part of a least-squares affine fit from the old vertices' points to the values they hold over
 * the old vertices nearest that feature.  The fit spans a neighbourhood rather than one triangle, so
 * the thin sliver triangles real meshes carry at their edges cannot blow it up, and it is exact
 * wherever the values are an affine map of the points.
 *
 * One fit per feature, kept for the next vertex anchored there, so every vertex along one boundary
 * edge moves by the same map.  Ties between equally near vertices go to the lower index, so the
 * result is a function of the old mesh alone.
 *
 * @param FloatArray       points     Where the old vertices are, in pixels, x0, y0, ...
 * @param List<FloatArray> values     What they hold, each array two per vertex.
 * @param IntArray         candidates The old vertices some triangle uses, ascending - the only ones a fit may lean on.
 */
internal class BoundaryExtrapolator(
	private val points: FloatArray,
	private val values: List<FloatArray>,
	private val candidates: IntArray,
) {
	/**
	 * The linear maps a feature's neighbourhood fits, from points to values.
	 *
	 * @property List<DoubleArray> jacobians One map per array of values, row-major (dxdu, dxdv, dydu, dydv).
	 */
	class Fit(val jacobians: List<DoubleArray>)

	// Fits by feature, the two corner indices packed low-high; a lookup table only, never iterated.
	private val fitsByFeature = HashMap<Long, Fit?>()

	/**
	 * The fit for a boundary feature: one old vertex (both corners the same) or one old edge.
	 *
	 * @param Int firstCorner  One end of the feature.
	 * @param Int secondCorner The other end; equal to the first for a vertex.
	 * @return Fit? The fit, or null when even the whole mesh is too thin to fit (under a pixel across).
	 */
	fun fitFor(firstCorner: Int, secondCorner: Int): Fit? {
		val low = minOf(firstCorner, secondCorner)
		val high = maxOf(firstCorner, secondCorner)
		val key = packVertexPair(low, high)

		if (key in fitsByFeature) {
			return fitsByFeature[key]
		}

		val fit = computeFit(low, high)
		fitsByFeature[key] = fit

		return fit
	}

	/**
	 * Fits the neighbourhood of one feature, widening it until it spreads enough.
	 *
	 * @param Int low  The feature's lower corner.
	 * @param Int high The feature's higher corner.
	 * @return Fit? The fit, or null when no neighbourhood spreads enough.
	 */
	private fun computeFit(low: Int, high: Int): Fit? {
		val centerX = (points[2 * low].toDouble() + points[2 * high]) / 2.0
		val centerY = (points[2 * low + 1].toDouble() + points[2 * high + 1]) / 2.0
		val nearestFirst = candidatesByDistance(centerX, centerY)
		var neighbourCount = minOf(INITIAL_NEIGHBOURS, nearestFirst.size)

		while (true) {
			val fit = fitOver(nearestFirst, neighbourCount)

			if (fit != null) {
				return fit
			}

			if (neighbourCount >= nearestFirst.size) {
				return null
			}

			neighbourCount = minOf(neighbourCount * 2, nearestFirst.size)
		}
	}

	/**
	 * The candidate vertices ordered nearest first from a point, ties to the lower index.
	 *
	 * @param Double centerX The point's x.
	 * @param Double centerY The point's y.
	 * @return IntArray The candidates, nearest first.
	 */
	private fun candidatesByDistance(centerX: Double, centerY: Double): IntArray {
		val distances =
			DoubleArray(candidates.size) { position ->
				val vertex = candidates[position]
				val deltaX = points[2 * vertex] - centerX
				val deltaY = points[2 * vertex + 1] - centerY

				deltaX * deltaX + deltaY * deltaY
			}
		// Candidates are ascending, and the sort is stable, so equal distances keep the lower index first.
		val order = candidates.indices.sortedBy { position -> distances[position] }

		return IntArray(order.size) { rank -> candidates[order[rank]] }
	}

	/**
	 * The least-squares fit over the first vertices of a nearest-first list, when they spread enough.
	 *
	 * @param IntArray nearestFirst   The candidates, nearest first.
	 * @param Int      neighbourCount How many of them to fit over.
	 * @return Fit? The fit, or null when the neighbourhood is under a pixel across in some direction.
	 */
	private fun fitOver(nearestFirst: IntArray, neighbourCount: Int): Fit? {
		var meanU = 0.0
		var meanV = 0.0

		for (rank in 0 until neighbourCount) {
			meanU += points[2 * nearestFirst[rank]]
			meanV += points[2 * nearestFirst[rank] + 1]
		}

		meanU /= neighbourCount
		meanV /= neighbourCount
		var spreadUu = 0.0
		var spreadUv = 0.0
		var spreadVv = 0.0

		for (rank in 0 until neighbourCount) {
			val offsetU = points[2 * nearestFirst[rank]] - meanU
			val offsetV = points[2 * nearestFirst[rank] + 1] - meanV
			spreadUu += offsetU * offsetU
			spreadUv += offsetU * offsetV
			spreadVv += offsetV * offsetV
		}

		// The covariance's smaller eigenvalue is at least MINIMUM_SPREAD_SQUARED exactly when both of
		// these hold (for a symmetric 2x2: (a - t)(b - t) >= 0 with a + b >= 2t), with no square root.
		val covarianceUu = spreadUu / neighbourCount
		val covarianceUv = spreadUv / neighbourCount
		val covarianceVv = spreadVv / neighbourCount
		val trace = covarianceUu + covarianceVv
		val determinant = covarianceUu * covarianceVv - covarianceUv * covarianceUv
		val spreadsEnough = trace >= 2.0 * MINIMUM_SPREAD_SQUARED && determinant - MINIMUM_SPREAD_SQUARED * trace + MINIMUM_SPREAD_SQUARED * MINIMUM_SPREAD_SQUARED >= 0.0

		if (!spreadsEnough) {
			return null
		}

		val spreadDeterminant = spreadUu * spreadVv - spreadUv * spreadUv
		// The inverse of the spread matrix [[uu, uv], [uv, vv]].
		val inverseUu = spreadVv / spreadDeterminant
		val inverseUv = -spreadUv / spreadDeterminant
		val inverseVv = spreadUu / spreadDeterminant

		return Fit(values.map { held -> jacobianOf(held, nearestFirst, neighbourCount, meanU, meanV, inverseUu, inverseUv, inverseVv) })
	}

	/**
	 * The linear part of the least-squares affine map from the neighbourhood's points to one array of
	 * values: the cross-covariance times the inverse spread.
	 *
	 * @param FloatArray held           The values, x0, y0, ...
	 * @param IntArray   nearestFirst   The candidates, nearest first.
	 * @param Int        neighbourCount How many of them to fit over.
	 * @param Double     meanU          The neighbourhood's mean x.
	 * @param Double     meanV          The neighbourhood's mean y.
	 * @param Double     inverseUu      The inverse spread's first diagonal entry.
	 * @param Double     inverseUv      Its off-diagonal entry.
	 * @param Double     inverseVv      Its second diagonal entry.
	 * @return DoubleArray The map, row-major (dxdu, dxdv, dydu, dydv).
	 */
	private fun jacobianOf(
		held: FloatArray,
		nearestFirst: IntArray,
		neighbourCount: Int,
		meanU: Double,
		meanV: Double,
		inverseUu: Double,
		inverseUv: Double,
		inverseVv: Double,
	): DoubleArray {
		var meanX = 0.0
		var meanY = 0.0

		for (rank in 0 until neighbourCount) {
			meanX += held[2 * nearestFirst[rank]]
			meanY += held[2 * nearestFirst[rank] + 1]
		}

		meanX /= neighbourCount
		meanY /= neighbourCount
		var crossXu = 0.0
		var crossXv = 0.0
		var crossYu = 0.0
		var crossYv = 0.0

		for (rank in 0 until neighbourCount) {
			val vertex = nearestFirst[rank]
			val offsetU = points[2 * vertex] - meanU
			val offsetV = points[2 * vertex + 1] - meanV
			val offsetX = held[2 * vertex] - meanX
			val offsetY = held[2 * vertex + 1] - meanY
			crossXu += offsetX * offsetU
			crossXv += offsetX * offsetV
			crossYu += offsetY * offsetU
			crossYv += offsetY * offsetV
		}

		return doubleArrayOf(
			crossXu * inverseUu + crossXv * inverseUv,
			crossXu * inverseUv + crossXv * inverseVv,
			crossYu * inverseUu + crossYv * inverseUv,
			crossYu * inverseUv + crossYv * inverseVv,
		)
	}

	private companion object {
		/** The neighbourhood a fit starts from. */
		const val INITIAL_NEIGHBOURS: Int = 8

		/** The least variance, in square pixels, a neighbourhood must have in every direction. */
		const val MINIMUM_SPREAD_SQUARED: Double = 1.0
	}
}