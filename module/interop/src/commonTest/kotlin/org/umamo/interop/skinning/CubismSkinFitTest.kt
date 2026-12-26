package org.umamo.interop.skinning

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.SkinShareWeights
import org.umamo.runtime.model.limitVertexShares
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** How many quads a side the random skins' mesh has. */
private const val GRID_SIDE = 6

/** How many random skins each kind is tried with. */
private const val RANDOM_SKINS = 150

/**
 * A skin's shares held to what a Cubism file can hold: two a vertex, and one that all three corners of every triangle
 * have, with the least weight given up for it.
 */
class CubismSkinFitTest {
	/** The shares of these tests: the parent, then influences that only stand for their place among the shares. */
	private val shares = listOf<SkinInfluence?>(null) + List(5) { shareIndex -> SkinInfluence(DeformerId("share${shareIndex + 1}"), IntArray(0), FloatArray(0), FloatArray(0)) }

	/**
	 * Shares from each vertex's holds.
	 *
	 * @param Map<Int, Float> holds Per vertex, the weight each share that holds it gives it.
	 * @return SkinShareWeights The shares.
	 */
	private fun sharesOf(vararg holds: Map<Int, Float>): SkinShareWeights =
		SkinShareWeights(shares, shares.indices.map { shareIndex -> FloatArray(holds.size) { vertexIndex -> holds[vertexIndex][shareIndex] ?: Float.NaN } })

	/**
	 * What holds a vertex.
	 *
	 * @param SkinShareWeights shareWeights The shares.
	 * @param Int              vertexIndex  The vertex.
	 * @return Map<Int, Float> The weight each share that holds it gives it.
	 */
	private fun holdsOf(shareWeights: SkinShareWeights, vertexIndex: Int): Map<Int, Float> =
		shareWeights.weights.indices.filter { shareIndex -> !shareWeights.weights[shareIndex][vertexIndex].isNaN() }.associateWith { shareIndex -> shareWeights.weights[shareIndex][vertexIndex] }

	@Test
	fun aTriangleItsCornersShareIsLeftAsItIs() {
		val shareWeights = sharesOf(mapOf(1 to 0.75f, 2 to 0.25f), mapOf(1 to 1f), mapOf(1 to 0.5f, 3 to 0.5f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2))

		assertContentEquals(intArrayOf(1), fit.triangleOwner)
		assertFalse(fit.losesWeight)
		assertEquals(mapOf(1 to 1f), holdsOf(shareWeights, 1), "no copy is made that nothing needs")
	}

	@Test
	fun cornersWithRoomTakeCopiesAtNoWeight() {
		val shareWeights = sharesOf(mapOf(1 to 0.5f, 2 to 0.5f), mapOf(3 to 1f), mapOf(3 to 1f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2))

		// The third share weighs most, but the first corner has no room for it.
		assertContentEquals(intArrayOf(1), fit.triangleOwner)
		assertFalse(fit.losesWeight)
		assertEquals(mapOf(1 to 0f, 3 to 1f), holdsOf(shareWeights, 1))
		assertEquals(mapOf(1 to 0f, 3 to 1f), holdsOf(shareWeights, 2))
	}

	/** The corner with no room gives its smaller weight to the share that takes the triangle, where that share can carry it. */
	@Test
	fun aWeightGivenUpGoesToTheShareThatTakesTheTriangle() {
		val shareWeights = sharesOf(mapOf(1 to 0.5f, 2 to 0.5f), mapOf(3 to 0.75f, 4 to 0.25f), mapOf(1 to 1f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2)) { _, _ -> true }

		assertContentEquals(intArrayOf(1), fit.triangleOwner)
		assertEquals(mapOf(1 to 0.25f, 3 to 0.75f), holdsOf(shareWeights, 1))
		assertContentEquals(intArrayOf(0), fit.reducedTriangles)
		assertContentEquals(intArrayOf(1), fit.reducedVertices)
		assertContentEquals(IntArray(0), fit.limitedVertices)
		assertTrue(fit.losesWeight)
	}

	/** An influence does not know where a vertex it does not hold rests, so unless it is told to it takes only a copy. */
	@Test
	fun aShareThatCannotCarryAWeightTakesACopyAndTheVertexKeepsTheRestWhole() {
		val shareWeights = sharesOf(mapOf(1 to 0.5f, 2 to 0.5f), mapOf(3 to 0.75f, 4 to 0.25f), mapOf(1 to 1f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2))

		assertContentEquals(intArrayOf(1), fit.triangleOwner)
		assertEquals(mapOf(1 to 0f, 3 to 1f), holdsOf(shareWeights, 1))
		assertContentEquals(intArrayOf(1), fit.reducedVertices)
	}

	@Test
	fun theParentCanAlwaysCarryAWeight() {
		val shareWeights = sharesOf(mapOf(0 to 0.5f, 2 to 0.5f), mapOf(3 to 0.75f, 4 to 0.25f), mapOf(0 to 1f))
		shareWeights.fitToCubism(intArrayOf(0, 1, 2))

		assertEquals(mapOf(0 to 0.25f, 3 to 0.75f), holdsOf(shareWeights, 1))
	}

	/** The first share weighs most at the corners and would cost 0.4; the second costs 0.1. */
	@Test
	fun theShareThatLosesTheLeastTakesTheTriangleThoughAnotherWeighsMore() {
		val shareWeights = sharesOf(mapOf(1 to 0.9f, 4 to 0.1f), mapOf(2 to 0.6f, 3 to 0.4f), mapOf(1 to 0.5f, 2 to 0.5f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2)) { _, _ -> true }

		assertContentEquals(intArrayOf(2), fit.triangleOwner)
		assertEquals(mapOf(1 to 0.9f, 2 to 0.1f), holdsOf(shareWeights, 0))
		assertContentEquals(intArrayOf(0), fit.reducedVertices)
	}

	/** Two shares that cost the same and weigh the same: the one nearer the root takes the triangle. */
	@Test
	fun aTieGoesToTheShareNearestTheRoot() {
		val shareWeights = sharesOf(mapOf(3 to 0.5f, 4 to 0.5f), mapOf(1 to 0.5f, 2 to 0.5f), mapOf(1 to 0.5f, 3 to 0.5f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2)) { _, _ -> true }

		assertContentEquals(intArrayOf(1), fit.triangleOwner)
		assertEquals(mapOf(1 to 0.5f, 3 to 0.5f), holdsOf(shareWeights, 0))
	}

	/** Two shares that cost the same: the one the corners weigh most in takes the triangle, though the other is nearer the root. */
	@Test
	fun ofTwoSharesThatCostTheSameTheOneTheCornersWeighMostInTakesTheTriangle() {
		val shareWeights = sharesOf(mapOf(3 to 0.6f, 4 to 0.4f), mapOf(1 to 0.6f, 2 to 0.4f), mapOf(1 to 0.3f, 3 to 0.7f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2)) { _, _ -> true }

		assertContentEquals(intArrayOf(3), fit.triangleOwner)
		assertEquals(mapOf(1 to 0.6f, 3 to 0.4f), holdsOf(shareWeights, 1))
	}

	/** The first share weighs more and would cost nothing either, but the first corner would have to leave a deformer it is held by. */
	@Test
	fun aCopyWhereThereIsRoomComesBeforeLettingGoOfAHoldAtNoWeight() {
		val shareWeights = sharesOf(mapOf(3 to 1f, 4 to 0f), mapOf(1 to 1f), mapOf(1 to 1f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2)) { _, _ -> true }

		assertContentEquals(intArrayOf(3), fit.triangleOwner)
		assertEquals(mapOf(3 to 1f, 4 to 0f), holdsOf(shareWeights, 0))
	}

	/** A hold at weight 0 carries nothing, so a corner lets go of it with nothing given up. */
	@Test
	fun aHoldAtNoWeightIsLetGoWithNothingLost() {
		val shareWeights = sharesOf(mapOf(1 to 0.5f, 2 to 0.5f), mapOf(3 to 1f, 4 to 0f), mapOf(1 to 1f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2)) { _, _ -> true }

		assertFalse(fit.losesWeight)
		assertContentEquals(intArrayOf(1), fit.triangleOwner)
		assertEquals(mapOf(1 to 0f, 3 to 1f), holdsOf(shareWeights, 1))
	}

	/**
	 * Settling the first triangle takes the fourth share from v1, which the second triangle was drawn by, so whichever
	 * share takes the first is spread on to the second.  The first share weighs three times the second at the first
	 * triangle and both cost 0.2 there, but at the second triangle v4 has the second share already, so it costs less.
	 */
	@Test
	fun aShareIsSpreadOverTheTrianglesAChangeLeavesWithoutOneAndCostsWhatTheyAllGiveUp() {
		val shareWeights =
			sharesOf(
				mapOf(1 to 0.5f, 2 to 0.5f),
				mapOf(3 to 0.8f, 4 to 0.2f),
				mapOf(1 to 1f),
				mapOf(4 to 0.9f, 5 to 0.1f),
				mapOf(4 to 0.7f, 2 to 0.3f),
			)
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2, 1, 3, 4)) { _, _ -> true }

		assertContentEquals(intArrayOf(2, 2), fit.triangleOwner)
		assertEquals(mapOf(2 to 0.2f, 3 to 0.8f), holdsOf(shareWeights, 1))
		assertEquals(mapOf(1 to 1f, 2 to 0f), holdsOf(shareWeights, 2), "a corner with room takes a copy")
		assertEquals(mapOf(2 to 0.1f, 4 to 0.9f), holdsOf(shareWeights, 3))
		assertEquals(mapOf(2 to 0.3f, 4 to 0.7f), holdsOf(shareWeights, 4), "v4 has the share as it is")
		assertContentEquals(intArrayOf(0, 1), fit.reducedTriangles)
		assertContentEquals(intArrayOf(1, 3), fit.reducedVertices)
	}

	@Test
	fun aVertexOverTheLimitIsNamedApartFromTheTriangles() {
		val shareWeights = sharesOf(mapOf(1 to 0.5f, 2 to 0.25f, 3 to 0.25f), mapOf(1 to 1f), mapOf(1 to 1f))
		val fit = shareWeights.fitToCubism(intArrayOf(0, 1, 2))

		assertContentEquals(intArrayOf(0), fit.limitedVertices)
		assertContentEquals(IntArray(0), fit.reducedTriangles)
		assertTrue(fit.losesWeight)
	}

	/** Only the triangles handed over are settled: the corners of another keep what they have. */
	@Test
	fun aTriangleThatIsNotAskedForCostsNothing() {
		val shareWeights = sharesOf(mapOf(1 to 0.5f, 2 to 0.5f), mapOf(3 to 0.75f, 4 to 0.25f), mapOf(1 to 1f))

		assertFalse(shareWeights.fitToCubism(IntArray(0)).losesWeight)
		assertEquals(mapOf(3 to 0.75f, 4 to 0.25f), holdsOf(shareWeights, 1))
	}

	/** Whatever the weights, a fitted skin is one a file can hold, each vertex still sums to 1, and a second run takes nothing. */
	@Test
	fun anySkinIsFitted() {
		var skinsThatLost = 0

		for (seed in 0 until RANDOM_SKINS) {
			val random = Random(seed)
			val holds = Array((GRID_SIDE + 1) * (GRID_SIDE + 1)) { randomHolds(random) }
			val triangles = gridTriangles()
			val carries = seed % 3
			val shareWeights = sharesOf(*holds)
			val fit = shareWeights.fitToCubism(triangles) { shareIndex, vertexIndex -> carries == 0 || (carries == 1 && (shareIndex + vertexIndex) % 2 == 0) }

			for (vertexIndex in holds.indices) {
				val held = holdsOf(shareWeights, vertexIndex)

				assertTrue(held.size <= CUBISM_INFLUENCE_LIMIT, "seed $seed: v$vertexIndex is held by ${held.size}")
				assertTrue(abs(held.values.sum() - 1f) <= 1e-6f, "seed $seed: v$vertexIndex sums to ${held.values.sum()}")
			}

			for (triangleIndex in fit.triangleOwner.indices) {
				assertTrue(fit.triangleOwner[triangleIndex] != NO_TRIANGLE_OWNER, "seed $seed: triangle $triangleIndex has a share")
			}

			assertFalse(shareWeights.fitToCubism(triangles).losesWeight, "seed $seed: nothing is left to give up")
			assertEquals(fit.reducedTriangles.isEmpty(), fit.reducedVertices.isEmpty())
			skinsThatLost += if (fit.reducedTriangles.isNotEmpty()) 1 else 0
		}

		assertTrue(skinsThatLost > RANDOM_SKINS / 2, "the skins put triangles in conflict: $skinsThatLost of $RANDOM_SKINS")
	}

	/** Weight goes to the share the triangle is drawn by, and the corner that only needs a copy is not made to hold it. */
	@Test
	fun fittingVerticesChangesOnlyWhatAnExportWouldTake() {
		val holds = arrayOf(mapOf(1 to 0.5f, 2 to 0.5f), mapOf(3 to 0.75f, 4 to 0.25f), mapOf(3 to 1f), mapOf(1 to 1f))
		val shareWeights = sharesOf(*holds)
		shareWeights.fitVerticesToCubism(intArrayOf(0, 1, 2, 0, 1, 3), intArrayOf(0, 1, 2, 3), 2) { _, _ -> true }

		assertEquals(holds[0], holdsOf(shareWeights, 0))
		assertEquals(mapOf(1 to 0.25f, 3 to 0.75f), holdsOf(shareWeights, 1))
		assertEquals(holds[2], holdsOf(shareWeights, 2), "an export makes the copy it needs here")
		assertEquals(holds[3], holdsOf(shareWeights, 3))
		assertFalse(shareWeights.fitToCubism(intArrayOf(0, 1, 2, 0, 1, 3)).losesWeight)
	}

	/** An export takes the smallest weight here from v1.  It gives it up when it is asked for, and no other vertex does in its place. */
	@Test
	fun onlyTheVerticesAskedForChangeWhateverTheTriangleTheyAreIn() {
		val holds = arrayOf(mapOf(1 to 0.5f, 2 to 0.5f), mapOf(3 to 0.75f, 4 to 0.25f), mapOf(1 to 1f))
		val shareWeights = sharesOf(*holds)
		shareWeights.fitVerticesToCubism(intArrayOf(0, 1, 2), intArrayOf(0, 2), 2) { _, _ -> true }

		assertEquals(holds.toList(), holds.indices.map { vertexIndex -> holdsOf(shareWeights, vertexIndex) }, "v1 is not asked for")

		shareWeights.fitVerticesToCubism(intArrayOf(0, 1, 2), intArrayOf(0, 1, 2), 3) { _, _ -> true }

		assertEquals(holds.toList(), holds.indices.map { vertexIndex -> holdsOf(shareWeights, vertexIndex) }, "an export reduces a skin held to more than it can hold either way")

		shareWeights.fitVerticesToCubism(intArrayOf(0, 1, 2), intArrayOf(1), 2) { _, _ -> true }

		assertEquals(listOf(holds[0], mapOf(1 to 0.25f, 3 to 0.75f), holds[2]), holds.indices.map { vertexIndex -> holdsOf(shareWeights, vertexIndex) }, "v1 alone settles the triangle")
		assertFalse(shareWeights.fitToCubism(intArrayOf(0, 1, 2)).losesWeight)
	}

	/**
	 * Whatever the skin and the vertices asked for, an export takes nothing more from them once they are fitted, and the
	 * other vertices are left as they were.
	 */
	@Test
	fun anExportTakesNothingMoreFromTheVerticesThatWereFitted() {
		var changed = 0

		for (seed in 0 until RANDOM_SKINS) {
			val random = Random(seed)
			val triangles = gridTriangles()
			val holds = Array((GRID_SIDE + 1) * (GRID_SIDE + 1)) { randomHolds(random) }
			val asked = holds.indices.filter { random.nextInt(3) > 0 }
			val shareWeights = sharesOf(*holds)
			asked.forEach { vertexIndex -> limitVertexShares(shareWeights.weights, vertexIndex, CUBISM_INFLUENCE_LIMIT) }
			val limited = holds.indices.map { vertexIndex -> holdsOf(shareWeights, vertexIndex) }
			shareWeights.fitVerticesToCubism(triangles, asked.toIntArray(), CUBISM_INFLUENCE_LIMIT) { shareIndex, vertexIndex -> seed % 2 == 0 || (shareIndex + vertexIndex) % 2 == 0 }
			val fitted = holds.indices.map { vertexIndex -> holdsOf(shareWeights, vertexIndex) }

			assertEquals(emptyList(), holds.indices.filter { vertexIndex -> vertexIndex !in asked && fitted[vertexIndex] != limited[vertexIndex] }, "seed $seed: the others are as they were")
			changed += holds.indices.count { vertexIndex -> fitted[vertexIndex] != limited[vertexIndex] }

			val export = shareWeights.fitToCubism(triangles)

			assertEquals(emptyList(), asked.filter { vertexIndex -> vertexIndex in export.limitedVertices || vertexIndex in export.reducedVertices }, "seed $seed: an export takes nothing from these")
		}

		assertTrue(changed > RANDOM_SKINS, "the triangles take weight from the vertices asked for: $changed")
	}

	/** The model reads a parent's weight under its tolerance as none, so none that small is left with it. */
	@Test
	fun aWeightTooSmallForTheParentToKeepIsNotLeftWithIt() {
		val shareWeights = sharesOf(mapOf(0 to 0.5f, 2 to 0.5f), mapOf(3 to 0.999998f, 4 to 0.000002f), mapOf(0 to 1f))
		shareWeights.fitVerticesToCubism(intArrayOf(0, 1, 2), intArrayOf(0, 1, 2), 2) { _, _ -> true }

		assertEquals(setOf(3), holdsOf(shareWeights, 1).keys)
	}

	/**
	 * A vertex's holds at random, one to three shares that sum to 1, some at weight 0.
	 *
	 * @param Random random The source.
	 * @return Map<Int, Float> The holds.
	 */
	private fun randomHolds(random: Random): Map<Int, Float> {
		val held = shares.indices.shuffled(random).take(1 + random.nextInt(3))
		val drawn = held.mapIndexed { heldIndex, _ -> if (heldIndex > 0 && random.nextInt(8) == 0) 0f else 0.05f + random.nextFloat() }

		return held.indices.associate { heldIndex -> held[heldIndex] to drawn[heldIndex] / drawn.sum() }
	}

	/**
	 * The triangles of a square grid, [GRID_SIDE] quads a side, the quads' diagonals turning about.
	 *
	 * @return IntArray The triangles.
	 */
	private fun gridTriangles(): IntArray {
		val corners = ArrayList<Int>()

		for (row in 0 until GRID_SIDE) {
			for (column in 0 until GRID_SIDE) {
				val first = row * (GRID_SIDE + 1) + column
				val below = first + GRID_SIDE + 1
				corners.addAll(if ((row + column) % 2 == 0) listOf(first, first + 1, below, first + 1, below + 1, below) else listOf(first, first + 1, below + 1, first, below + 1, below))
			}
		}

		return corners.toIntArray()
	}
}