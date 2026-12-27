package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A skinned drawable's shares: which there are and in what order, what each holds of a vertex, and the limit that
 * holds a vertex to so many of them.
 */
class SkinShareWeightsTest {
	/**
	 * The strip's shares under a skin of the given influences.
	 *
	 * @param SkinInfluence influences The skin's influences.
	 * @return SkinShareWeights The shares.
	 */
	private fun sharesOf(vararg influences: SkinInfluence): SkinShareWeights {
		val strip = weightRigStrip(SkinBinding(influences.toList()))

		return assertNotNull(skinShareWeightsOf(weightRigPuppet(strip), strip))
	}

	/** A skin that lists its lower bone first and holds a group with no member still reads parent, upper, lower. */
	@Test
	fun theSharesAreTheParentsAndEachInfluenceThatHoldsAVertexRootFirst() {
		val lower = weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2, 3), floatArrayOf(0.25f, 1f))
		val upper = weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(1, 2), floatArrayOf(1f, 0.5f))
		val shares = sharesOf(lower, weightRigInfluence(WEIGHT_RIG_SIDE, IntArray(0), FloatArray(0)), upper)

		assertEquals(listOf(null, upper, lower), shares.shares)
		assertEquals(0, shares.parentShare)
		// The parent holds a vertex only where the vertex leaves it weight.
		assertTrue(shares.weights[0][1].isNaN())
		assertEquals(0.25f, shares.weights[0][2])
		assertTrue(shares.weights[0][3].isNaN())
		assertEquals(1f, shares.weights[0][0], "a vertex in no influence is the parent's whole")
		assertEquals(0.5f, shares.weights[1][2])
		assertTrue(shares.weights[1][3].isNaN())
		assertEquals(0.25f, shares.weights[2][2])
	}

	@Test
	fun aDrawableWithNoSkinOrNoMeshHasNoShares() {
		val unskinned = weightRigStrip(null)

		assertNull(skinShareWeightsOf(weightRigPuppet(unskinned), unskinned))

		val meshless = weightRigStrip(SkinBinding(emptyList())).copy(mesh = null)

		assertNull(skinShareWeightsOf(weightRigPuppet(meshless), meshless))
	}

	@Test
	fun aBoneIsTheNearestRotationDeformerAtOrAboveADeformer() {
		val puppet = weightRigPuppet(weightRigStrip(null))

		assertEquals(WEIGHT_RIG_LOWER, nearestBone(puppet, WEIGHT_RIG_WARP), "a warp hangs from the bone above it")
		assertEquals(WEIGHT_RIG_LOWER, nearestBone(puppet, WEIGHT_RIG_LOWER), "a bone is its own")
		assertNull(nearestBone(puppet, DeformerId("absent")))
	}

	@Test
	fun aVertexOverTheLimitKeepsItsLargestWeightsScaledToOne() {
		val weights = listOf(floatArrayOf(0.5f), floatArrayOf(0.25f), floatArrayOf(0.125f), floatArrayOf(0.125f))

		assertTrue(limitVertexShares(weights, 0, 2))
		assertEquals(0.5f / 0.75f, weights[0][0])
		assertEquals(1f - 0.5f / 0.75f, weights[1][0], "the last share kept takes what the others leave")
		assertTrue(weights[2][0].isNaN())
		assertTrue(weights[3][0].isNaN())
	}

	@Test
	fun anEarlierShareWinsATie() {
		val weights = listOf(floatArrayOf(0.25f), floatArrayOf(0.5f), floatArrayOf(0.25f))

		assertTrue(limitVertexShares(weights, 0, 2))
		assertEquals(0.25f / 0.75f, weights[0][0], 1e-6f, "of two shares at a quarter the earlier one is kept")
		assertEquals(0.5f / 0.75f, weights[1][0], 1e-6f)
		assertTrue(weights[2][0].isNaN())
	}

	/** A share that holds the vertex at weight 0 carries nothing, so letting it go changes nothing that is kept. */
	@Test
	fun aShareAtNoWeightIsLetGoAndTheRestStandsAsItWas() {
		val third = 1f / 3f
		val weights = listOf(floatArrayOf(third), floatArrayOf(0f), floatArrayOf(1f - third), floatArrayOf(0f))

		assertFalse(limitVertexShares(weights, 0, 2), "no weight above 0 was given up")
		assertEquals(third, weights[0][0], "what is kept is not scaled")
		assertEquals(1f - third, weights[2][0])
		assertTrue(weights[1][0].isNaN())
		assertTrue(weights[3][0].isNaN())
	}

	/** With more shares at 0 than the limit has room for, the earlier of them stays. */
	@Test
	fun aShareAtNoWeightStaysWhereTheLimitHasRoomForIt() {
		val weights = listOf(floatArrayOf(1f), floatArrayOf(0f), floatArrayOf(0f))

		assertFalse(limitVertexShares(weights, 0, 2))
		assertContentEquals(floatArrayOf(1f), weights[0])
		assertContentEquals(floatArrayOf(0f), weights[1])
		assertTrue(weights[2][0].isNaN())
	}

	@Test
	fun aVertexWithinTheLimitIsLeftAlone() {
		val weights = listOf(floatArrayOf(0.4f, 0.5f), floatArrayOf(0.4f, Float.NaN), floatArrayOf(Float.NaN, 0.3f))

		assertFalse(limitVertexShares(weights, 0, 2))
		assertFalse(limitVertexShares(weights, 1, 2))
		assertContentEquals(floatArrayOf(0.4f, 0.5f), weights[0], "weights that do not sum to 1 are not scaled either")
	}

	/** Only the asked vertex is read: the one beside it stays over the limit. */
	@Test
	fun theLimitIsHeldOneVertexAtATime() {
		val weights = listOf(floatArrayOf(0.5f, 0.5f), floatArrayOf(0.25f, 0.25f), floatArrayOf(0.25f, 0.25f))

		assertTrue(limitVertexShares(weights, 1, 2))
		assertEquals(0.25f, weights[2][0])
		assertTrue(weights[2][1].isNaN())
	}
}