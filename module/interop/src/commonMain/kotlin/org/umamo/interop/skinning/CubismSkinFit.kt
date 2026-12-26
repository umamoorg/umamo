package org.umamo.interop.skinning

import org.umamo.runtime.model.SKIN_WEIGHT_TOLERANCE
import org.umamo.runtime.model.SkinShareWeights
import org.umamo.runtime.model.limitVertexShares
import org.umamo.runtime.model.rescaleVertexShares
import kotlin.math.abs

/*
 * A skin held to what a Cubism file can hold of it (CMO3 §3 Skinning Chains).
 *
 * A file welds a vertex between two meshes at most and draws a triangle from one mesh.  So a vertex has two shares at
 * most, and every triangle needs one share that holds all three of its corners.  Where the shares of three deformers
 * meet, that cannot hold: the vertex they meet at would need all three.  One of them has to run between the other two
 * for as far as those touch, so a triangle with no share in common is settled along the whole line it lies on and
 * never on its own.
 *
 * The export runs the rule, and the app runs it over a skin a rigger limits, so a skin fitted there has nothing left
 * for the export to take.
 */

/**
 * The most deformers one vertex may be weighted to in a Cubism file, the drawable's own parent counted when it keeps
 * weight there: a file welds a vertex between two meshes (CMO3 §3 Skinning Chains), so a vertex under three has no
 * exact form in it.
 */
const val CUBISM_INFLUENCE_LIMIT = 2

/** How many times weight may change hands while a skin's triangles are fitted.  One is nearly always enough. */
private const val FITTING_ROUNDS = 8

/**
 * What it took to hold a skin's shares to what a Cubism file can hold.
 *
 * @property IntArray triangleOwner    The share each triangle is drawn by, one that holds all three of its corners.
 * @property IntArray limitedVertices  The vertices that gave a weight up for being held by more than
 *   [CUBISM_INFLUENCE_LIMIT] shares, ascending.
 * @property IntArray reducedTriangles The triangles a corner of gave a weight up for, ascending.
 * @property IntArray reducedVertices  Those corners, ascending.
 */
class CubismSkinFit(
	val triangleOwner: IntArray,
	val limitedVertices: IntArray,
	val reducedTriangles: IntArray,
	val reducedVertices: IntArray,
) {
	/** Whether any vertex gave a weight above 0 up. */
	val losesWeight: Boolean get() = limitedVertices.isNotEmpty() || reducedTriangles.isNotEmpty()
}

/**
 * Holds these shares to what a Cubism file can hold: each vertex to [CUBISM_INFLUENCE_LIMIT] of them
 * ([limitVertexShares]), and each triangle to one that all three of its corners are held by.
 *
 * A triangle whose corners have no share in common costs nothing where the corners have room: they take copies at
 * weight 0 in a share one of them has.  Where they have none, one share is spread from the triangle until every
 * triangle it touches fits, each vertex without room letting go of its smallest weight.  It is the share of the
 * corners' that loses the least weight that way, the one the corners weigh most in between equals, and the one
 * nearest the root after that.
 *
 * The weight a vertex lets go of goes to the share that is spread, so it stays blended across the line.  A share can
 * only carry it where it is known where the vertex rests under that share, and otherwise what the vertex keeps
 * carries it whole.  The weights are rewritten in place.
 *
 * @param IntArray triangles     The triangles to give a share, three vertex indices each.
 * @param Function carriesWeight Whether a share (first argument) can carry weight on a vertex (second) that joins it.  The
 *   parent alone can unless it is given: its base holds every vertex, and an influence knows only where its members rest.
 * @return CubismSkinFit The share each triangle is drawn by, and what gave weight up.
 */
fun SkinShareWeights.fitToCubism(
	triangles: IntArray,
	carriesWeight: (shareIndex: Int, vertexIndex: Int) -> Boolean = { shareIndex, _ -> shares[shareIndex] == null },
): CubismSkinFit {
	val vertexCount = weights.firstOrNull()?.size ?: 0
	val limitedVertices = ArrayList<Int>()

	for (vertexIndex in 0 until vertexCount) {
		settleVertexShares(weights, vertexIndex)

		if (limitVertexShares(weights, vertexIndex, CUBISM_INFLUENCE_LIMIT)) {
			limitedVertices.add(vertexIndex)
		}
	}

	val sharing = TriangleSharing(triangles, weights, vertexCount, carriesWeight)
	sharing.shareEveryTriangle()

	return CubismSkinFit(
		triangleOwner = trianglesByWeight(triangles, weights.size) { vertexIndex, shareIndex -> weights[shareIndex][vertexIndex] }.owner,
		limitedVertices = limitedVertices.toIntArray(),
		reducedTriangles = sharing.reducedTriangles.sorted().toIntArray(),
		reducedVertices = sharing.reducedVertices.sorted().toIntArray(),
	)
}

/**
 * Gives some vertices the weights an export would leave them with ([fitToCubism]), so that it takes nothing more from
 * them.  The whole mesh is judged as the export judges it, and only these vertices change.  A vertex joins a share only
 * at a weight above 0: an export makes the copies at weight 0 it needs, and they cost nothing.
 *
 * An export starts without the copies a run here worked with, and may take another way through the triangles.  So the
 * weights are run over again until a run takes nothing from these vertices.
 *
 * @param IntArray triangles     The mesh's triangles, three vertex indices each.
 * @param IntArray vertices      The vertices whose weights may change.
 * @param Int      limit         The most shares each of those vertices has been held to.  Over [CUBISM_INFLUENCE_LIMIT] an
 *   export reduces the skin either way, so nothing is changed.
 * @param Function carriesWeight Whether a share (first argument) can carry weight on a vertex (second) that joins it.
 */
fun SkinShareWeights.fitVerticesToCubism(triangles: IntArray, vertices: IntArray, limit: Int, carriesWeight: (shareIndex: Int, vertexIndex: Int) -> Boolean) {
	if (limit > CUBISM_INFLUENCE_LIMIT) {
		return
	}

	val changeable = vertices.toHashSet()
	var round = 0

	while (true) {
		val tried = SkinShareWeights(shares, weights.map { held -> held.copyOf() })
		// Past the last round no weight changes hands, so each run leaves fewer weights than there were and one comes to an end.
		val weightChangesHands = round < FITTING_ROUNDS
		// The rest of the mesh is left to the export, which gives weight to the parent alone.
		val fit = tried.fitToCubism(triangles) { shareIndex, vertexIndex -> if (vertexIndex in changeable) weightChangesHands && carriesWeight(shareIndex, vertexIndex) else shares[shareIndex] == null }
		val reduced = fit.reducedVertices.filter { vertexIndex -> vertexIndex in changeable }

		if (reduced.isEmpty()) {
			return
		}

		for (shareIndex in shares.indices) {
			for (vertexIndex in reduced) {
				val weight = tried.weights[shareIndex][vertexIndex]
				val isNewCopy = weight == 0f && weights[shareIndex][vertexIndex].isNaN()
				// The model reads a parent's weight that small as none.
				val isNoParentWeight = shares[shareIndex] == null && weight <= SKIN_WEIGHT_TOLERANCE
				weights[shareIndex][vertexIndex] = if (isNewCopy || isNoParentWeight) Float.NaN else weight
			}
		}

		round++
	}
}

/**
 * Brings a vertex's weights to sum to 1 where the model already takes them to: influence weights within
 * [SKIN_WEIGHT_TOLERANCE] of 1 leave the parent nothing, and a file's glue puts a vertex's two copies at one place
 * only when its pair of weights sums to 1 (CMO3 §3 Skinning Chains, "The glue"), to within [WEIGHT_SUM_SLACK].  A sum
 * already that near is left as it is.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @param Int              vertexIndex The vertex.
 */
private fun settleVertexShares(weights: List<FloatArray>, vertexIndex: Int) {
	val holders = holdersOf(weights, vertexIndex)

	if (holders.isEmpty()) {
		return
	}

	// Summed in single precision and in order, as a reader sums a pair.
	var sum = 0f
	holders.forEach { shareIndex -> sum += weights[shareIndex][vertexIndex] }

	if (abs(sum - 1f) > WEIGHT_SUM_SLACK) {
		rescaleVertexShares(weights, holders, vertexIndex)
	}
}

/**
 * The shares that hold a vertex.
 *
 * @param List<FloatArray> weights     Per share, its weight per vertex, NaN where it does not hold the vertex.
 * @param Int              vertexIndex The vertex.
 * @return List<Int> The shares, in order.
 */
private fun holdersOf(weights: List<FloatArray>, vertexIndex: Int): List<Int> = weights.indices.filter { shareIndex -> !weights[shareIndex][vertexIndex].isNaN() }

/**
 * Gives every triangle of a mesh a share that holds all three of its corners, over shares already held to
 * [CUBISM_INFLUENCE_LIMIT] a vertex.
 *
 * @property IntArray         triangles     The triangles.
 * @property List<FloatArray> weights       Per share, its weight per vertex, NaN where it does not hold the vertex; rewritten.
 * @property Int              vertexCount   The mesh's vertex count.
 * @property Function         carriesWeight Whether a share can carry weight on a vertex that joins it.
 */
private class TriangleSharing(
	private val triangles: IntArray,
	private val weights: List<FloatArray>,
	private val vertexCount: Int,
	private val carriesWeight: (Int, Int) -> Boolean,
) {
	/** The triangles a corner gave a weight up for. */
	val reducedTriangles = LinkedHashSet<Int>()

	/** The vertices that gave a weight up. */
	val reducedVertices = LinkedHashSet<Int>()

	/** One weight as it stood before a spread changed it. */
	private class WeightBefore(val shareIndex: Int, val vertexIndex: Int, val weight: Float)

	/** What a spread changed, in order, so a spread that was only tried can be taken back. */
	private val changes = ArrayList<WeightBefore>()

	/** Per vertex, the triangles it is a corner of. */
	private val trianglesAt: List<List<Int>> by lazy(LazyThreadSafetyMode.NONE) {
		val around = List(vertexCount) { ArrayList<Int>() }
		triangles.forEachIndexed { cornerIndex, vertexIndex -> around[vertexIndex].add(cornerIndex / 3) }

		around
	}

	/**
	 * Gives every triangle a share, first by the copies that cost nothing and then by spreading a share from each
	 * triangle they could not reach.  A spread leaves no triangle it touched without a share, so each one leaves
	 * fewer to settle than there were.
	 */
	fun shareEveryTriangle() {
		val unshared = (0 until triangles.size / 3).filter { triangleIndex -> !isShared(triangleIndex) && !copyWhereThereIsRoom(triangleIndex) }

		for (triangleIndex in unshared) {
			if (!isShared(triangleIndex)) {
				spreadLeastCostly(triangleIndex)
			}
		}
	}

	/**
	 * A triangle's corners.
	 *
	 * @param Int triangleIndex The triangle.
	 * @return IntArray The three vertices.
	 */
	private fun cornersOf(triangleIndex: Int): IntArray = triangles.copyOfRange(triangleIndex * 3, triangleIndex * 3 + 3)

	/**
	 * Whether some share holds all three corners of a triangle.
	 *
	 * @param Int triangleIndex The triangle.
	 * @return Boolean True when one does.
	 */
	private fun isShared(triangleIndex: Int): Boolean {
		val corners = cornersOf(triangleIndex)

		return weights.any { held -> corners.none { vertexIndex -> held[vertexIndex].isNaN() } }
	}

	/**
	 * What the corners that hold a share weigh in it together.
	 *
	 * @param IntArray corners    The corners.
	 * @param Int      shareIndex The share.
	 * @return Double The weight sum.
	 */
	private fun weightIn(corners: IntArray, shareIndex: Int): Double = corners.sumOf { vertexIndex -> weights[shareIndex][vertexIndex].let { weight -> if (weight.isNaN()) 0.0 else weight.toDouble() } }

	/**
	 * The shares at least one of the corners has.
	 *
	 * @param IntArray corners The corners.
	 * @return List<Int> The shares, in order.
	 */
	private fun sharesAt(corners: IntArray): List<Int> = weights.indices.filter { shareIndex -> corners.any { vertexIndex -> !weights[shareIndex][vertexIndex].isNaN() } }

	/**
	 * Gives a triangle the share its corners weigh most in, among those every other corner has room to take a copy
	 * in, each such corner taking the copy at weight 0.  That changes nothing: welded at weights 0 and 1, the copy
	 * lands on the vertex's other copy.
	 *
	 * @param Int triangleIndex The triangle.
	 * @return Boolean True when a share had the room.
	 */
	private fun copyWhereThereIsRoom(triangleIndex: Int): Boolean {
		val corners = cornersOf(triangleIndex)
		val hasRoom = corners.map { vertexIndex -> holdersOf(weights, vertexIndex).size < CUBISM_INFLUENCE_LIMIT }
		val taker =
			sharesAt(corners)
				.filter { shareIndex -> corners.indices.all { corner -> hasRoom[corner] || !weights[shareIndex][corners[corner]].isNaN() } }
				.maxByOrNull { shareIndex -> weightIn(corners, shareIndex) }
				?: return false

		for (vertexIndex in corners) {
			if (weights[taker][vertexIndex].isNaN()) {
				weights[taker][vertexIndex] = 0f
			}
		}

		return true
	}

	/**
	 * Spreads one of the corners' shares from a triangle: the one that loses the least weight, then the one the
	 * corners weigh most in, then the one nearest the root.  Weights as near as [SKIN_WEIGHT_TOLERANCE] are equal, so
	 * rounding does not decide.
	 *
	 * @param Int triangleIndex The triangle.
	 */
	private fun spreadLeastCostly(triangleIndex: Int) {
		val corners = cornersOf(triangleIndex)
		var best = -1
		var bestLoss = Double.POSITIVE_INFINITY
		var bestWeight = 0.0

		for (shareIndex in sharesAt(corners)) {
			val cornerWeight = weightIn(corners, shareIndex)
			val loss = spread(triangleIndex, shareIndex, bestLoss + SKIN_WEIGHT_TOLERANCE)
			takeBack()
			val isNoWorse = loss <= bestLoss + SKIN_WEIGHT_TOLERANCE

			if (loss < bestLoss - SKIN_WEIGHT_TOLERANCE || (isNoWorse && cornerWeight > bestWeight + SKIN_WEIGHT_TOLERANCE)) {
				best = shareIndex
				bestLoss = loss
				bestWeight = cornerWeight
			}
		}

		spread(triangleIndex, best, Double.POSITIVE_INFINITY, keepsRecord = true)
		changes.clear()
	}

	/**
	 * Makes every corner of a triangle hold a share, and every corner of each triangle that leaves without one, until
	 * none is left.  A corner with no room lets go of its smallest weight, the later share on a tie.  It ends since a
	 * vertex joins the share once at most.
	 *
	 * @param Int     from        The triangle to start from.
	 * @param Int     shareIndex  The share.
	 * @param Double  mostLoss    The loss past which to stop, for a spread that is only tried.
	 * @param Boolean keepsRecord Whether what gave weight up is noted in [reducedTriangles] and [reducedVertices].
	 * @return Double The weight let go of, or what it had come to when it passed [mostLoss].
	 */
	private fun spread(from: Int, shareIndex: Int, mostLoss: Double, keepsRecord: Boolean = false): Double {
		val waiting = ArrayDeque<Int>()
		waiting.add(from)
		var loss = 0.0

		while (waiting.isNotEmpty() && loss <= mostLoss) {
			val triangleIndex = waiting.removeLast()

			if (isShared(triangleIndex)) {
				continue
			}

			for (vertexIndex in cornersOf(triangleIndex)) {
				if (!weights[shareIndex][vertexIndex].isNaN()) {
					continue
				}

				val holders = holdersOf(weights, vertexIndex)

				if (holders.size < CUBISM_INFLUENCE_LIMIT) {
					put(shareIndex, vertexIndex, 0f)

					continue
				}

				val given = letGoOfSmallest(holders, vertexIndex, shareIndex)
				waiting.addAll(trianglesAt[vertexIndex])
				loss += given

				if (keepsRecord && given > 0f) {
					reducedTriangles.add(triangleIndex)
					reducedVertices.add(vertexIndex)
				}
			}
		}

		return loss
	}

	/**
	 * Gives a share a vertex's smallest weight, in place of the share that had it.  Where the joining share cannot
	 * carry it, what the vertex keeps is scaled to carry the vertex whole, and the share holds a copy at weight 0.
	 *
	 * @param List<Int> holders     The shares that hold the vertex.
	 * @param Int       vertexIndex The vertex.
	 * @param Int       joining     The share the vertex joins.
	 * @return Float The weight that was let go of, 0 when the smallest hold carried nothing.
	 */
	private fun letGoOfSmallest(holders: List<Int>, vertexIndex: Int, joining: Int): Float {
		val smallest = holders.reversed().minBy { shareIndex -> weights[shareIndex][vertexIndex] }
		val given = weights[smallest][vertexIndex]
		val joiningCarries = given > 0f && carriesWeight(joining, vertexIndex)
		put(smallest, vertexIndex, Float.NaN)
		put(joining, vertexIndex, if (joiningCarries) given else 0f)

		if (given > 0f && !joiningCarries) {
			val kept = holders - smallest
			kept.forEach { shareIndex -> put(shareIndex, vertexIndex, weights[shareIndex][vertexIndex]) }
			rescaleVertexShares(weights, kept, vertexIndex)
		}

		return given
	}

	/**
	 * Sets a weight, keeping what it was for [takeBack].
	 *
	 * @param Int   shareIndex  The share.
	 * @param Int   vertexIndex The vertex.
	 * @param Float weight      The weight, or NaN for none.
	 */
	private fun put(shareIndex: Int, vertexIndex: Int, weight: Float) {
		changes.add(WeightBefore(shareIndex, vertexIndex, weights[shareIndex][vertexIndex]))
		weights[shareIndex][vertexIndex] = weight
	}

	/** Puts every weight the last spread changed back as it was. */
	private fun takeBack() {
		for (change in changes.asReversed()) {
			weights[change.shareIndex][change.vertexIndex] = change.weight
		}

		changes.clear()
	}
}