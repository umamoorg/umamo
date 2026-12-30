package org.umamo.interop.skinning

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Tests the by-weight triangle rule, where a triangle goes to an influence that holds all three of
 * its corners, the largest weight sum winning and a tie going to the influence nearest the root.
 */
class TrianglesByWeightTest {
	/** Four vertices' weights to three influences; NaN where a vertex is not weighted to one. */
	private val weights =
		arrayOf(
			floatArrayOf(1f, 0.75f, 0.5f, Float.NaN),
			floatArrayOf(Float.NaN, 0.25f, 0.5f, 1f),
			floatArrayOf(Float.NaN, Float.NaN, Float.NaN, Float.NaN),
		)

	/**
	 * The rule over [triangles] with this test's weights.
	 *
	 * @param IntArray triangles The triangles.
	 * @return TrianglesByWeight Each triangle's influence.
	 */
	private fun byWeight(triangles: IntArray): TrianglesByWeight = trianglesByWeight(triangles, weights.size) { vertexIndex, influenceIndex -> weights[influenceIndex][vertexIndex] }

	/** Only an influence that holds all three corners can take a triangle. */
	@Test
	fun aTriangleGoesToAnInfluenceThatHoldsEveryCorner() {
		assertContentEquals(intArrayOf(0, 1), byWeight(intArrayOf(0, 1, 2, 1, 2, 3)).owner)
	}

	/** Between two influences that hold every corner, the larger weight sum wins, and a later triangle is judged on its own. */
	@Test
	fun theLargerWeightSumWins() {
		val heavier = arrayOf(floatArrayOf(0.25f, 0.25f, 0.25f), floatArrayOf(0.75f, 0.75f, 0.75f))
		val result = trianglesByWeight(intArrayOf(0, 1, 2), heavier.size) { vertexIndex, influenceIndex -> heavier[influenceIndex][vertexIndex] }

		assertContentEquals(intArrayOf(1), result.owner)
		assertEquals(0, result.tiedTriangles)
	}

	/** A tie goes to the influence listed first, and is counted. */
	@Test
	fun aTieGoesToTheInfluenceNearestTheRoot() {
		val even = arrayOf(floatArrayOf(0.5f, 0.5f, 0.5f), floatArrayOf(0.5f, 0.5f, 0.5f), floatArrayOf(0.25f, 0.25f, 0.25f))
		val result = trianglesByWeight(intArrayOf(0, 1, 2, 0, 1, 2), even.size) { vertexIndex, influenceIndex -> even[influenceIndex][vertexIndex] }

		assertContentEquals(intArrayOf(0, 0), result.owner)
		assertEquals(2, result.tiedTriangles)
	}

	/** A tie among the losers is not a tie: a later influence that beats both takes the triangle alone. */
	@Test
	fun aTieBelowTheWinnerIsNotCounted() {
		val late = arrayOf(floatArrayOf(0.25f, 0.25f, 0.25f), floatArrayOf(0.25f, 0.25f, 0.25f), floatArrayOf(0.5f, 0.5f, 0.5f))
		val result = trianglesByWeight(intArrayOf(0, 1, 2), late.size) { vertexIndex, influenceIndex -> late[influenceIndex][vertexIndex] }

		assertContentEquals(intArrayOf(2), result.owner)
		assertEquals(0, result.tiedTriangles)
	}

	/** A triangle whose corners no one influence holds has no owner. */
	@Test
	fun aTriangleNoInfluenceHoldsHasNoOwner() {
		assertContentEquals(intArrayOf(NO_TRIANGLE_OWNER), byWeight(intArrayOf(0, 1, 3)).owner)
	}
}