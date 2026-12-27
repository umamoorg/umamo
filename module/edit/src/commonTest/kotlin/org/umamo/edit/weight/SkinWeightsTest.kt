package org.umamo.edit.weight

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinShareWeights
import org.umamo.runtime.model.skinProblems
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The weight rules on the rig's six-vertex strip: what setting one deformer's weight on a vertex does to the vertex's
 * other weights with and without Auto Normalize, what a lock holds, how a vertex joins and leaves a group, and the
 * edits over all of a vertex's weights.
 */
class SkinWeightsTest {
	private val normalizing = WeightEditRules(autoNormalize = true)
	private val plain = WeightEditRules(autoNormalize = false)

	/** Where every mesh vertex rests under the deformer a test has vertices join. */
	private val joinRests = FloatArray(WEIGHT_RIG_VERTEX_COUNT * 2) { componentIndex -> weightRigRest(componentIndex / 2, 500f)[componentIndex % 2] }

	/**
	 * One deformer's weight set on some vertices of a skin over the strip.
	 *
	 * @param SkinBinding     skin       The skin.
	 * @param DeformerId      deformerId The deformer.
	 * @param Float           weight     The weight.
	 * @param WeightEditRules rules      How the other weights are treated.
	 * @param Int             vertices   The vertices.
	 * @return SkinBinding The edited skin.
	 */
	private fun assigned(skin: SkinBinding, deformerId: DeformerId, weight: Float, rules: WeightEditRules, vararg vertices: Int): SkinBinding =
		skin.withGroupWeights(deformerId, vertices, WEIGHT_RIG_VERTEX_COUNT, rules, joinRests) { _, _ -> weight }

	/**
	 * A deformer's weight on a vertex.
	 *
	 * @param SkinBinding skin        The skin.
	 * @param DeformerId  deformerId  The deformer.
	 * @param Int         vertexIndex The vertex.
	 * @return Float? The weight, or null when the vertex is not a member.
	 */
	private fun weightOf(skin: SkinBinding, deformerId: DeformerId, vertexIndex: Int): Float? = skin.weightsAt(vertexIndex).firstOrNull { entry -> entry.deformerId == deformerId }?.weight

	/**
	 * Asserts a skin over the strip breaks none of a skin's rules.
	 *
	 * @param SkinBinding skin The skin.
	 */
	private fun assertSound(skin: SkinBinding) {
		assertEquals(emptyList(), weightRigStrip(skin).skinProblems())
	}

	/** Two bones that share vertex 2, three quarters and a quarter, and each holds one vertex whole. */
	private fun seam(): SkinBinding =
		SkinBinding(
			listOf(
				weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(1, 2), floatArrayOf(1f, 0.75f), base = 100f),
				weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2, 3), floatArrayOf(0.25f, 1f), base = 200f, keyed = true),
			),
		)

	@Test
	fun withAutoNormalizeTheOtherBonesFillWhatTheEditedOneLeaves() {
		val lowered = assigned(seam(), WEIGHT_RIG_UPPER, 0.5f, normalizing, 2)

		assertEquals(0.5f, weightOf(lowered, WEIGHT_RIG_UPPER, 2))
		assertEquals(0.5f, weightOf(lowered, WEIGHT_RIG_LOWER, 2), "the seam stays between its two bones")
		assertEquals(0f, lowered.parentWeightAt(2))

		val raised = assigned(seam(), WEIGHT_RIG_LOWER, 0.875f, normalizing, 2)

		assertEquals(0.125f, weightOf(raised, WEIGHT_RIG_UPPER, 2))
		assertSound(lowered)
		assertSound(raised)
	}

	/** A vertex one bone holds is not pushed back to 1: the parent keeps what no bone takes. */
	@Test
	fun withAutoNormalizeAndNoOtherBoneTheParentTakesTheRest() {
		val lowered = assigned(seam(), WEIGHT_RIG_UPPER, 0.25f, normalizing, 1)

		assertEquals(0.25f, weightOf(lowered, WEIGHT_RIG_UPPER, 1))
		assertEquals(0.75f, lowered.parentWeightAt(1))
		assertSound(lowered)
	}

	@Test
	fun withoutAutoNormalizeTheParentTakesOrGivesTheDifference() {
		val lowered = assigned(seam(), WEIGHT_RIG_UPPER, 0.25f, plain, 2)

		assertEquals(0.25f, weightOf(lowered, WEIGHT_RIG_LOWER, 2), "the other bone is left as it was")
		assertEquals(0.5f, lowered.parentWeightAt(2))

		val raisedAgain = assigned(lowered, WEIGHT_RIG_UPPER, 0.5f, plain, 2)

		assertEquals(0.25f, weightOf(raisedAgain, WEIGHT_RIG_LOWER, 2), "there is room, so nothing else moves")
		assertEquals(0.25f, raisedAgain.parentWeightAt(2))
		assertSound(lowered)
		assertSound(raisedAgain)
	}

	@Test
	fun withoutAutoNormalizeTheOtherBonesComeDownOnlyAsFarAsTheSumHasTo() {
		val raised = assigned(seam(), WEIGHT_RIG_LOWER, 0.5f, plain, 2)

		assertEquals(0.5f, weightOf(raised, WEIGHT_RIG_LOWER, 2))
		assertEquals(0.5f, weightOf(raised, WEIGHT_RIG_UPPER, 2), "three quarters comes down to the half that is left")
		assertSound(raised)
	}

	/** Under either setting: the locked half stays, the wanted weight is held to what it leaves, and the unlocked rest gives way. */
	@Test
	fun aLockedWeightNeverGivesWay() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2), floatArrayOf(0.25f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2), floatArrayOf(0.5f)),
					weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(2), floatArrayOf(0.25f)),
				),
			)

		for (rules in listOf(normalizing, plain)) {
			val edited = assigned(skin, WEIGHT_RIG_UPPER, 0.875f, rules.copy(locked = setOf(WEIGHT_RIG_LOWER)), 2)

			assertEquals(0.5f, weightOf(edited, WEIGHT_RIG_LOWER, 2), "the locked weight stays")
			assertEquals(0.5f, weightOf(edited, WEIGHT_RIG_UPPER, 2), "the wanted weight is held to what the lock leaves")
			assertEquals(0f, weightOf(edited, WEIGHT_RIG_SIDE, 2), "and the unlocked one gives way, still a member")
			assertSame(skin.influences[1], edited.influences[1], "a locked influence is the instance it was")
			assertSound(edited)
		}
	}

	@Test
	fun aLockedDeformersOwnWeightIsNotSet() {
		val skin = seam()

		assertSame(skin, assigned(skin, WEIGHT_RIG_UPPER, 0.5f, normalizing.copy(locked = setOf(WEIGHT_RIG_UPPER)), 2))
		assertSame(skin, skin.withoutMembers(WEIGHT_RIG_UPPER, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, plain.copy(locked = setOf(WEIGHT_RIG_UPPER))))
	}

	@Test
	fun anEditThatChangesNothingGivesTheSameSkin() {
		val skin = seam()

		assertSame(skin, assigned(skin, WEIGHT_RIG_UPPER, 0.75f, normalizing, 2), "the weight it already has")
		assertSame(skin, assigned(skin, WEIGHT_RIG_SIDE, 1f, normalizing, 2), "a deformer the skin has no group of")
		assertSame(skin, assigned(skin, WEIGHT_RIG_UPPER, 1f, normalizing, 99), "a vertex the mesh does not have")
		assertSame(skin, skin.normalizedAll(intArrayOf(1, 2, 3), WEIGHT_RIG_VERTEX_COUNT, emptySet()), "bones that already carry their vertices whole")
	}

	@Test
	fun aWeightBroughtToNothingStaysAMember() {
		val skin = seam()
		val whole = assigned(skin, WEIGHT_RIG_UPPER, 1f, normalizing, 2)
		val lower = whole.influences[1]

		assertEquals(0f, weightOf(whole, WEIGHT_RIG_LOWER, 2))
		assertSame(skin.influences[1].vertices, lower.vertices, "its members are the ones it had")
		assertSame(skin.influences[1].restPositions, lower.restPositions)
		assertSame(skin.influences[1].offsetGrid, lower.offsetGrid)
		assertSound(whole)
	}

	/** A joining vertex takes its place among the members in vertex order, rests where it is told, and has no offset on any key. */
	@Test
	fun aVertexJoinsRestingWhereItIsGivenWithNoOffsetOnAnyKey() {
		val skin = seam()
		val joined = assigned(skin, WEIGHT_RIG_LOWER, 0.5f, normalizing, 0, 5)
		val lower = joined.influences[1]

		assertContentEquals(intArrayOf(0, 2, 3, 5), lower.vertices)
		assertContentEquals(floatArrayOf(0.5f, 0.25f, 1f, 0.5f), lower.weights)
		assertContentEquals(weightRigRest(0, 500f) + weightRigRest(2, 200f) + weightRigRest(3, 200f) + weightRigRest(5, 500f), lower.restPositions)

		val before = assertNotNull(skin.influences[1].offsetGrid)
		val after = assertNotNull(lower.offsetGrid)

		assertSame(before.axes, after.axes)

		for (cellIndex in before.cells.indices) {
			val kept = before.cells[cellIndex].form.positionDeltas

			assertContentEquals(floatArrayOf(0f, 0f) + kept + floatArrayOf(0f, 0f), after.cells[cellIndex].form.positionDeltas, "cell $cellIndex")
		}

		assertEquals(0.5f, joined.parentWeightAt(0), "a vertex no other bone holds leaves the parent the rest")
		assertSame(skin.influences[0], joined.influences[0])
		assertSound(joined)
	}

	@Test
	fun withNoRestsOnlyMembersAreSet() {
		val skin = seam()
		val edited = skin.withGroupWeights(WEIGHT_RIG_LOWER, intArrayOf(0, 2), WEIGHT_RIG_VERTEX_COUNT, plain, null) { _, _ -> 0.125f }

		assertContentEquals(intArrayOf(2, 3), edited.influences[1].vertices, "vertex 0 has nowhere to rest, so it does not join")
		assertEquals(0.125f, weightOf(edited, WEIGHT_RIG_LOWER, 2))
		// Vertex 3 is the lower bone's whole, and the upper bone cannot take it, so the lower bone gives none of it up.
		assertSame(skin, skin.withGroupWeights(WEIGHT_RIG_UPPER, intArrayOf(3), WEIGHT_RIG_VERTEX_COUNT, normalizing, null) { _, _ -> 0.5f })
	}

	/** The wanted weight is asked per vertex with the weight it has, and NaN passes a vertex over. */
	@Test
	fun theWantedWeightIsAskedPerVertex() {
		val seen = HashMap<Int, Float>()
		val edited =
			seam().withGroupWeights(WEIGHT_RIG_UPPER, intArrayOf(0, 1, 2), WEIGHT_RIG_VERTEX_COUNT, plain, joinRests) { vertexIndex, current ->
				seen[vertexIndex] = current

				if (current.isNaN() || vertexIndex == 1) Float.NaN else current / 2f
			}

		assertTrue(assertNotNull(seen[0]).isNaN(), "a vertex that is not a member has no weight yet")
		assertEquals(1f, seen[1])
		assertEquals(0.75f, seen[2])
		assertNull(weightOf(edited, WEIGHT_RIG_UPPER, 0), "passed over, it did not join")
		assertEquals(1f, weightOf(edited, WEIGHT_RIG_UPPER, 1), "a member passed over keeps the weight it has")
		assertEquals(0.375f, weightOf(edited, WEIGHT_RIG_UPPER, 2))
	}

	@Test
	fun aWantedWeightIsHeldToZeroAndOne() {
		assertEquals(1f, weightOf(assigned(seam(), WEIGHT_RIG_UPPER, 7f, plain, 1), WEIGHT_RIG_UPPER, 1))
		assertEquals(0f, weightOf(assigned(seam(), WEIGHT_RIG_UPPER, -1f, plain, 1), WEIGHT_RIG_UPPER, 1))
	}

	@Test
	fun theParentsWeightIsSetByScalingTheBones() {
		val skin = seam()
		val half = skin.withParentWeights(intArrayOf(0, 2), WEIGHT_RIG_VERTEX_COUNT, emptySet()) { _, _ -> 0.5f }

		assertEquals(0.375f, weightOf(half, WEIGHT_RIG_UPPER, 2), "each bone keeps its share of what the parent leaves")
		assertEquals(0.125f, weightOf(half, WEIGHT_RIG_LOWER, 2))
		assertEquals(0.5f, half.parentWeightAt(2))
		assertEquals(1f, half.parentWeightAt(0), "a vertex no bone holds has nothing to scale")
		assertSound(half)

		val lockedLower = skin.withParentWeights(intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, setOf(WEIGHT_RIG_LOWER)) { _, _ -> 1f }

		assertEquals(0.25f, weightOf(lockedLower, WEIGHT_RIG_LOWER, 2), "the locked weight stays")
		assertEquals(0f, weightOf(lockedLower, WEIGHT_RIG_UPPER, 2))
		assertEquals(0.75f, lockedLower.parentWeightAt(2), "so the parent takes only what the lock leaves")
		assertSound(lockedLower)

		val threeBones =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2), floatArrayOf(0.5f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2), floatArrayOf(0.25f)),
					weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(2), floatArrayOf(0.125f)),
				),
			)
		val tooMuch = threeBones.withParentWeights(intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, setOf(WEIGHT_RIG_SIDE)) { _, _ -> 7f }

		assertEquals(0f, weightOf(tooMuch, WEIGHT_RIG_UPPER, 2), "more than there is to take is all there is")
		assertEquals(0f, weightOf(tooMuch, WEIGHT_RIG_LOWER, 2))
		assertEquals(0.875f, tooMuch.parentWeightAt(2))
		assertSound(tooMuch)

		val lessThanNone = threeBones.withParentWeights(intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, setOf(WEIGHT_RIG_SIDE)) { _, _ -> -1f }

		assertEquals(0f, lessThanNone.parentWeightAt(2), "less than nothing is nothing")
		assertEquals(0.125f, weightOf(lessThanNone, WEIGHT_RIG_SIDE, 2))
		assertSound(lessThanNone)
	}

	@Test
	fun aVertexTakenOutLosesItsWeightItsRestAndItsOffsets() {
		val skin = seam()
		val taken = skin.withoutMembers(WEIGHT_RIG_LOWER, intArrayOf(1, 2), WEIGHT_RIG_VERTEX_COUNT, plain)
		val lower = taken.influences[1]

		assertContentEquals(intArrayOf(3), lower.vertices)
		assertContentEquals(floatArrayOf(1f), lower.weights)
		assertContentEquals(weightRigRest(3, 200f), lower.restPositions)

		for ((cellIndex, cell) in assertNotNull(lower.offsetGrid).cells.withIndex()) {
			assertContentEquals(assertNotNull(skin.influences[1].offsetGrid).cells[cellIndex].form.positionDeltas.copyOfRange(2, 4), cell.form.positionDeltas)
		}

		assertEquals(0.75f, weightOf(taken, WEIGHT_RIG_UPPER, 2), "without Auto Normalize the other bone is left as it was")
		assertEquals(0.25f, taken.parentWeightAt(2))
		assertSound(taken)

		val filled = skin.withoutMembers(WEIGHT_RIG_LOWER, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, normalizing)

		assertEquals(1f, weightOf(filled, WEIGHT_RIG_UPPER, 2), "with it the other bone fills what the vertex gave")
		assertSound(filled)

		val withSide =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2), floatArrayOf(0.5f), base = 100f),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2), floatArrayOf(0.25f), base = 200f),
					weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(2), floatArrayOf(0.25f), base = 300f),
				),
			)
		val aroundALock = withSide.withoutMembers(WEIGHT_RIG_SIDE, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, normalizing.copy(locked = setOf(WEIGHT_RIG_LOWER)))

		assertEquals(0.25f, weightOf(aroundALock, WEIGHT_RIG_LOWER, 2), "a locked weight stays")
		assertEquals(0.75f, weightOf(aroundALock, WEIGHT_RIG_UPPER, 2), "and the other bone fills only what it leaves")
		assertSound(aroundALock)
	}

	/** A vertex at weight 0 gives nothing up when it leaves, so what the parent holds of it stays the parent's. */
	@Test
	fun aVertexTakenOutAtNoWeightLeavesItsOtherWeightsAlone() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2), floatArrayOf(0.5f), base = 100f),
					weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(2), floatArrayOf(0f), base = 300f),
				),
			)
		val taken = skin.withoutMembers(WEIGHT_RIG_SIDE, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, normalizing)

		assertNull(weightOf(taken, WEIGHT_RIG_SIDE, 2), "the vertex left the group")
		assertEquals(0.5f, weightOf(taken, WEIGHT_RIG_UPPER, 2), "and the other bone is left as it was")
		assertEquals(0.5f, taken.parentWeightAt(2))
		assertSound(taken)
	}

	@Test
	fun aGroupMayBeLeftWithNoMember() {
		val emptied = seam().withoutMembers(WEIGHT_RIG_UPPER, intArrayOf(1, 2), WEIGHT_RIG_VERTEX_COUNT, plain)

		assertEquals(2, emptied.influences.size, "the group stays")
		assertEquals(0, emptied.influences[0].memberCount)
		assertSound(emptied)
	}

	@Test
	fun takingVerticesOutOfEveryGroupLeavesTheLockedOnes() {
		val skin = seam()
		val taken = skin.withoutMembersOfAnyGroup(intArrayOf(2, 3), WEIGHT_RIG_VERTEX_COUNT, setOf(WEIGHT_RIG_LOWER))

		assertContentEquals(intArrayOf(1), taken.influences[0].vertices)
		assertSame(skin.influences[1], taken.influences[1])
		assertSame(skin, skin.withoutMembersOfAnyGroup(intArrayOf(0, 4), WEIGHT_RIG_VERTEX_COUNT, emptySet()), "vertices in no group")
		assertSound(taken)
	}

	@Test
	fun normalizeAllBringsAVertexsBoneWeightsToOne() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(1, 2, 3, 4), floatArrayOf(0.25f, 0.25f, 0f, 0.5f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2, 3, 4), floatArrayOf(0.25f, 0f, 0.25f)),
				),
			)
		val normalized = skin.normalizedAll(intArrayOf(0, 1, 2, 3), WEIGHT_RIG_VERTEX_COUNT, emptySet())

		assertEquals(1f, weightOf(normalized, WEIGHT_RIG_UPPER, 1), "a lone weight above 0 carries the vertex whole")
		assertEquals(0.5f, weightOf(normalized, WEIGHT_RIG_UPPER, 2))
		assertEquals(0.5f, weightOf(normalized, WEIGHT_RIG_LOWER, 2))
		assertEquals(0f, weightOf(normalized, WEIGHT_RIG_UPPER, 3), "weights that are all 0 have no share to scale by")
		assertEquals(1f, normalized.parentWeightAt(3))
		assertEquals(0.5f, weightOf(normalized, WEIGHT_RIG_UPPER, 4), "a vertex that was not asked for is left alone")
		assertSound(normalized)

		val aroundALock = skin.normalizedAll(intArrayOf(4), WEIGHT_RIG_VERTEX_COUNT, setOf(WEIGHT_RIG_LOWER))

		assertEquals(0.25f, weightOf(aroundALock, WEIGHT_RIG_LOWER, 4))
		assertEquals(0.75f, weightOf(aroundALock, WEIGHT_RIG_UPPER, 4), "the unlocked weight fills what the locked one leaves")
		assertSound(aroundALock)
	}

	/**
	 * The strip's skin limited to so many deformers a vertex.
	 *
	 * @param SkinBinding skin     The skin.
	 * @param Int         limit    The limit.
	 * @param Int         vertices The vertices to limit.
	 * @return SkinBinding The limited skin.
	 */
	private fun limited(skin: SkinBinding, limit: Int, vararg vertices: Int): SkinBinding {
		val strip = weightRigStrip(skin)

		return assertNotNull(weightRigPuppet(strip).skinLimitedTo(strip, vertices, limit))
	}

	@Test
	fun aVertexOverTheLimitKeepsItsLargestWeightsAndLeavesTheOtherGroups() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2, 3), floatArrayOf(0.5f, 0.5f), base = 100f),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2, 3), floatArrayOf(0.25f, 0.25f), base = 200f),
					weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(2, 3), floatArrayOf(0.25f, 0.25f), base = 300f),
				),
			)
		val limitedSkin = limited(skin, 2, 2)

		assertEquals(0.5f / 0.75f, assertNotNull(weightOf(limitedSkin, WEIGHT_RIG_UPPER, 2)), 1e-6f)
		assertEquals(0.25f / 0.75f, assertNotNull(weightOf(limitedSkin, WEIGHT_RIG_LOWER, 2)), 1e-6f)
		assertNull(weightOf(limitedSkin, WEIGHT_RIG_SIDE, 2), "the later of the two quarters goes")
		assertContentEquals(intArrayOf(3), limitedSkin.influences[2].vertices)
		assertContentEquals(weightRigRest(3, 300f), limitedSkin.influences[2].restPositions)
		assertEquals(0.25f, weightOf(limitedSkin, WEIGHT_RIG_SIDE, 3), "a vertex that was not asked for stays over the limit")
		assertEquals(0f, limitedSkin.parentWeightAt(2))
		assertSound(limitedSkin)
	}

	/** The parent is one of the deformers a vertex is weighted to wherever the vertex leaves it weight. */
	@Test
	fun theParentCountsTowardTheLimitWhereItKeepsWeight() {
		val parentSmallest =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2), floatArrayOf(0.5f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2), floatArrayOf(0.375f)),
				),
			)
		val bonesOnly = limited(parentSmallest, 2, 2)

		assertEquals(0.5f / 0.875f, assertNotNull(weightOf(bonesOnly, WEIGHT_RIG_UPPER, 2)), 1e-6f)
		assertEquals(0f, bonesOnly.parentWeightAt(2), "the parent's eighth was the smallest, so the bones carry the vertex whole")
		assertSound(bonesOnly)

		val boneSmallest =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2), floatArrayOf(0.5f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2), floatArrayOf(0.125f)),
				),
			)
		val parentKept = limited(boneSmallest, 2, 2)

		assertNull(weightOf(parentKept, WEIGHT_RIG_LOWER, 2))
		assertEquals(0.5f / 0.875f, assertNotNull(weightOf(parentKept, WEIGHT_RIG_UPPER, 2)), 1e-6f)
		assertEquals(0.375f / 0.875f, parentKept.parentWeightAt(2), 1e-6f)
		assertSound(parentKept)
	}

	/** A member at weight 0 over the limit leaves its group, and nothing else about the skin changes. */
	@Test
	fun aMemberAtNoWeightOverTheLimitLeavesWithNothingElseChanged() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(2), floatArrayOf(1f / 3f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2), floatArrayOf(1f - 1f / 3f)),
					weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(2, 3), floatArrayOf(0f, 1f)),
				),
			)
		val limitedSkin = limited(skin, 2, 2)

		assertSame(skin.influences[0], limitedSkin.influences[0], "what is kept is not scaled")
		assertSame(skin.influences[1], limitedSkin.influences[1])
		assertContentEquals(intArrayOf(3), limitedSkin.influences[2].vertices)
		assertSound(limitedSkin)
	}

	@Test
	fun aSkinWithinTheLimitIsTheSameSkin() {
		val skin = seam()
		val strip = weightRigStrip(skin)

		assertSame(skin, weightRigPuppet(strip).skinLimitedTo(strip, IntArray(WEIGHT_RIG_VERTEX_COUNT) { vertexIndex -> vertexIndex }, 2))
		assertNull(weightRigPuppet(strip).skinLimitedTo(weightRigStrip(null), intArrayOf(0), 2))
	}

	@Test
	fun aLimitOfOneGivesEachVertexToItsHeaviestDeformer() {
		val one = limited(seam(), 1, 2)

		assertEquals(1f, weightOf(one, WEIGHT_RIG_UPPER, 2))
		assertNull(weightOf(one, WEIGHT_RIG_LOWER, 2))
		assertSound(one)
	}

	/**
	 * A rule that gives the upper bone whatever the parent keeps of a vertex, where that bone can carry it, and notes the
	 * vertices and the limit it was handed.
	 */
	private class UpperTakesTheParentsShare : SkinShareRule {
		val handed = ArrayList<Pair<List<Int>, Int>>()

		override fun apply(mesh: DrawableMesh, shareWeights: SkinShareWeights, vertices: IntArray, limit: Int, carriesWeight: (Int, Int) -> Boolean) {
			handed.add(vertices.toList() to limit)
			val parent = shareWeights.parentShare
			val upper = shareWeights.shares.indexOfFirst { influence -> influence?.deformerId == WEIGHT_RIG_UPPER }
			assertTrue(vertices.all { vertexIndex -> carriesWeight(parent, vertexIndex) }, "the parent's base holds every vertex")

			for (vertexIndex in vertices.filter { vertexIndex -> !shareWeights.weights[parent][vertexIndex].isNaN() && carriesWeight(upper, vertexIndex) }) {
				shareWeights.weights[upper][vertexIndex] = shareWeights.weights[parent][vertexIndex]
				shareWeights.weights[parent][vertexIndex] = Float.NaN
			}
		}
	}

	/** The side bone holds v1, v2, and v3 at three quarters, and the upper bone holds v0 alone and is keyed. */
	private fun besideTheParent(): SkinBinding =
		SkinBinding(listOf(weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0), floatArrayOf(1f), base = 100f, keyed = true), weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(1, 2, 3), floatArrayOf(0.75f, 0.75f, 0.75f), base = 300f)))

	/** The rule reads the skin once it is limited, and a vertex it has join a group rests where it was measured to. */
	@Test
	fun aRuleReworksTheLimitedSkinAndAVertexJoinsWhereItRests() {
		val strip = weightRigStrip(besideTheParent())
		val rule = UpperTakesTheParentsShare()
		val rests = joinRests.copyOf().also { places -> places[2 * 2] = Float.NaN }
		val reworked = assertNotNull(weightRigPuppet(strip).skinLimitedTo(strip, intArrayOf(1, 2, 99), 2, rule) { rests })

		assertEquals(listOf(listOf(1, 2) to 2), rule.handed, "a vertex the mesh does not have is not handed over")
		assertEquals(0.25f, weightOf(reworked, WEIGHT_RIG_UPPER, 1))
		assertEquals(0f, reworked.parentWeightAt(1))
		assertContentEquals(weightRigRest(1, 500f), reworked.influences[0].restPositions.copyOfRange(2, 4))
		assertContentEquals(floatArrayOf(0f, 0f), assertNotNull(reworked.influences[0].offsetGrid).cells[1].form.positionDeltas.copyOfRange(2, 4), "with no offset on any key")
		assertNull(weightOf(reworked, WEIGHT_RIG_UPPER, 2), "the bone has no place for v2")
		assertNull(weightOf(reworked, WEIGHT_RIG_UPPER, 3), "a vertex that was not asked for is left alone")
		assertSame(strip.skin?.influences?.get(1), reworked.influences[1], "a group nothing joined or left is the same group")
		assertSound(reworked)
	}

	@Test
	fun withNoRestsNoVertexJoinsAGroup() {
		val strip = weightRigStrip(besideTheParent())

		assertSame(strip.skin, weightRigPuppet(strip).skinLimitedTo(strip, intArrayOf(1, 2, 3), 2, UpperTakesTheParentsShare()))
	}

	@Test
	fun aGroupIsAddedWithNoMemberAndTakenOutWhole() {
		val skin = seam()
		val added = skin.withGroup(WEIGHT_RIG_SIDE)

		assertEquals(listOf(WEIGHT_RIG_UPPER, WEIGHT_RIG_LOWER, WEIGHT_RIG_SIDE), added.influences.map { influence -> influence.deformerId })
		assertEquals(0, added.influences[2].memberCount)
		assertSame(added, added.withGroup(WEIGHT_RIG_SIDE), "a deformer has one group")
		assertSound(added)

		val removed = added.withoutGroup(WEIGHT_RIG_UPPER)

		assertEquals(listOf(WEIGHT_RIG_LOWER, WEIGHT_RIG_SIDE), removed.influences.map { influence -> influence.deformerId })
		assertEquals(1f, removed.parentWeightAt(1), "what the group held goes back to the parent")
		assertSame(removed, removed.withoutGroup(WEIGHT_RIG_UPPER))
	}

	/** Rests for the bones a copied vertex may join, each bone's its own. */
	private val restsByBone =
		mapOf(
			WEIGHT_RIG_UPPER to joinRests,
			WEIGHT_RIG_LOWER to FloatArray(WEIGHT_RIG_VERTEX_COUNT * 2) { componentIndex -> weightRigRest(componentIndex / 2, 700f)[componentIndex % 2] },
		)

	/**
	 * Each bone's weight on a vertex.
	 *
	 * @param SkinBinding skin        The skin.
	 * @param Int         vertexIndex The vertex.
	 * @return Map<DeformerId, Float> The weights by bone.
	 */
	private fun weightsOf(skin: SkinBinding, vertexIndex: Int): Map<DeformerId, Float> = skin.weightsAt(vertexIndex).associate { held -> held.deformerId to held.weight }

	/** A copy leaves each vertex as the one it was copied from: joined where that one is a member, and out of the rest. */
	@Test
	fun copiedWeightsMatchTheVertexTheyCameFrom() {
		val skin = seam()
		val spread = skin.withWeightsCopied(2, intArrayOf(0, 2, 3), WEIGHT_RIG_VERTEX_COUNT, emptySet(), restsByBone)

		for (vertexIndex in listOf(0, 2, 3)) {
			assertEquals(mapOf(WEIGHT_RIG_UPPER to 0.75f, WEIGHT_RIG_LOWER to 0.25f), weightsOf(spread, vertexIndex), "vertex $vertexIndex")
		}

		assertEquals(mapOf(WEIGHT_RIG_UPPER to 1f), weightsOf(spread, 1), "a vertex that was not named keeps its own")
		assertContentEquals(weightRigRest(0, 500f) + weightRigRest(1, 100f) + weightRigRest(2, 100f) + weightRigRest(3, 500f), spread.influences[0].restPositions, "each bone's rests are its own")
		assertContentEquals(weightRigRest(0, 700f) + weightRigRest(2, 200f) + weightRigRest(3, 200f), spread.influences[1].restPositions)
		assertSound(spread)

		val narrowed = skin.withWeightsCopied(1, intArrayOf(2, 3), WEIGHT_RIG_VERTEX_COUNT, emptySet(), restsByBone)

		assertEquals(mapOf(WEIGHT_RIG_UPPER to 1f), weightsOf(narrowed, 2), "out of the lower bone's group, not in it at 0")
		assertContentEquals(IntArray(0), narrowed.influences[1].vertices)
		assertSound(narrowed)

		val released = skin.withWeightsCopied(5, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, emptySet(), emptyMap())

		assertEquals(1f, released.parentWeightAt(2), "a vertex in no group hands on that it is its parent's")
		assertSound(released)
	}

	/** The parent's share comes along: what the source leaves its parent, the copy does. */
	@Test
	fun aCopyLeavesTheParentWhatTheSourceDoes() {
		val loose = SkinBinding(listOf(weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(1), floatArrayOf(0.25f)), weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(1, 2), floatArrayOf(0.25f, 1f))))
		val copied = loose.withWeightsCopied(1, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, emptySet(), restsByBone)

		assertEquals(mapOf(WEIGHT_RIG_UPPER to 0.25f, WEIGHT_RIG_LOWER to 0.25f), weightsOf(copied, 2))
		assertEquals(0.5f, copied.parentWeightAt(2))
	}

	/** A locked bone keeps its weight on every vertex, and what is copied beside it comes down to the room that is left. */
	@Test
	fun aCopyLeavesALockedWeightAndFitsBesideIt() {
		val copied = seam().withWeightsCopied(1, intArrayOf(2, 3), WEIGHT_RIG_VERTEX_COUNT, setOf(WEIGHT_RIG_LOWER), restsByBone)

		assertEquals(mapOf(WEIGHT_RIG_UPPER to 0.75f, WEIGHT_RIG_LOWER to 0.25f), weightsOf(copied, 2))
		assertEquals(mapOf(WEIGHT_RIG_UPPER to 0f, WEIGHT_RIG_LOWER to 1f), weightsOf(copied, 3), "there is no room beside a whole weight")
		assertSound(copied)
	}

	/** A vertex that would have to join a bone with no rest at hand keeps every weight it had, rather than taking some of them. */
	@Test
	fun aCopyThatCannotJoinAGroupLeavesTheVertexWhole() {
		val skin = seam()
		val copied = skin.withWeightsCopied(2, intArrayOf(1, 3), WEIGHT_RIG_VERTEX_COUNT, emptySet(), mapOf(WEIGHT_RIG_UPPER to joinRests))

		assertEquals(mapOf(WEIGHT_RIG_UPPER to 1f), weightsOf(copied, 1), "it would have to join the lower bone")
		assertEquals(mapOf(WEIGHT_RIG_UPPER to 0.75f, WEIGHT_RIG_LOWER to 0.25f), weightsOf(copied, 3), "and this one only the upper")
		assertSame(skin, skin.withWeightsCopied(2, intArrayOf(1), WEIGHT_RIG_VERTEX_COUNT, emptySet(), emptyMap()))
	}

	/** A place that is not a number is one the deformer cannot reach: that vertex stays out, and the others still join. */
	@Test
	fun aVertexWithNoPlaceToRestStaysOutAlone() {
		val outOfReach = joinRests.copyOf().also { rests -> rests[1] = Float.NaN }.also { rests -> rests[4] = Float.NaN }
		val skin = seam()
		val assigned = skin.withGroupWeights(WEIGHT_RIG_LOWER, intArrayOf(0, 2, 5), WEIGHT_RIG_VERTEX_COUNT, plain, outOfReach) { _, _ -> 0.125f }

		assertContentEquals(intArrayOf(2, 3, 5), assigned.influences[1].vertices, "vertex 0 has no place to rest at")
		assertEquals(0.125f, weightOf(assigned, WEIGHT_RIG_LOWER, 2), "a member needs none")
		assertContentEquals(weightRigRest(2, 200f) + weightRigRest(3, 200f) + weightRigRest(5, 500f), assigned.influences[1].restPositions)
		assertSound(assigned)

		val copied = skin.withWeightsCopied(1, intArrayOf(0, 3), WEIGHT_RIG_VERTEX_COUNT, emptySet(), mapOf(WEIGHT_RIG_UPPER to outOfReach))

		assertEquals(emptyMap(), weightsOf(copied, 0), "it cannot join the upper bone")
		assertEquals(mapOf(WEIGHT_RIG_UPPER to 1f), weightsOf(copied, 3))
		assertSound(copied)
	}

	@Test
	fun aCopyThatChangesNothingGivesTheSameSkin() {
		val skin = seam()

		assertSame(skin, skin.withWeightsCopied(2, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, emptySet(), restsByBone), "a vertex to itself")
		assertSame(skin, skin.withWeightsCopied(2, IntArray(0), WEIGHT_RIG_VERTEX_COUNT, emptySet(), restsByBone))
		assertSame(skin, skin.withWeightsCopied(WEIGHT_RIG_VERTEX_COUNT, intArrayOf(2), WEIGHT_RIG_VERTEX_COUNT, emptySet(), restsByBone), "a vertex the mesh has not got")
		assertSame(skin, skin.withWeightsCopied(4, intArrayOf(5, WEIGHT_RIG_VERTEX_COUNT), WEIGHT_RIG_VERTEX_COUNT, emptySet(), restsByBone))
	}

	@Test
	fun aVertexsWeightsAndAGroupsWeightsAreReadOut() {
		val skin = seam()

		assertEquals(listOf(VertexWeight(WEIGHT_RIG_UPPER, 0.75f), VertexWeight(WEIGHT_RIG_LOWER, 0.25f)), skin.weightsAt(2))
		assertEquals(emptyList(), skin.weightsAt(0))

		val lower = assertNotNull(skin.groupWeights(WEIGHT_RIG_LOWER, WEIGHT_RIG_VERTEX_COUNT))

		assertEquals(0.25f, lower[2])
		assertEquals(1f, lower[3])
		assertTrue(lower[0].isNaN() && lower[1].isNaN() && lower[4].isNaN() && lower[5].isNaN(), "NaN where the vertex is not a member")
		assertNull(skin.groupWeights(WEIGHT_RIG_SIDE, WEIGHT_RIG_VERTEX_COUNT))
	}

	/** Weights with no short binary form, set in every order under both settings, always leave a skin that breaks no rule. */
	@Test
	fun everyEditLeavesASoundSkin() {
		val deformers = listOf(WEIGHT_RIG_UPPER, WEIGHT_RIG_LOWER, WEIGHT_RIG_SIDE)
		val wanted = floatArrayOf(0.1f, 0.3f, 0.7f, 0.9f, 1f / 3f, 0.6f, 1f, 0f)

		for (rules in listOf(normalizing, plain, normalizing.copy(locked = setOf(WEIGHT_RIG_LOWER)), plain.copy(locked = setOf(WEIGHT_RIG_SIDE)))) {
			var skin = SkinBinding(deformers.map { deformerId -> weightRigInfluence(deformerId, IntArray(0), FloatArray(0)) })

			for ((step, weight) in wanted.withIndex()) {
				for ((deformerIndex, deformerId) in deformers.withIndex()) {
					skin = assigned(skin, deformerId, wanted[(step + deformerIndex * 3) % wanted.size] * weight + 0.05f * deformerIndex, rules, 0, 1, 2, 3, 4, 5)
					assertSound(skin)
				}

				assertSound(skin.normalizedAll(intArrayOf(0, 1, 2, 3, 4, 5), WEIGHT_RIG_VERTEX_COUNT, rules.locked))
				assertSound(limited(skin, 2, 0, 1, 2, 3, 4, 5))
				assertSound(skin.withParentWeights(intArrayOf(0, 1, 2, 3, 4, 5), WEIGHT_RIG_VERTEX_COUNT, rules.locked) { _, _ -> weight })
				assertSound(skin.withWeightsCopied(step % WEIGHT_RIG_VERTEX_COUNT, intArrayOf(0, 1, 2, 3, 4, 5), WEIGHT_RIG_VERTEX_COUNT, rules.locked, deformers.associateWith { joinRests }))
			}
		}
	}
}