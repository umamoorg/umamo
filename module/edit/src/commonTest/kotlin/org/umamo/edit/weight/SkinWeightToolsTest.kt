package org.umamo.edit.weight

import org.umamo.edit.WeightTool
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.skinProblems
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The weight tools on the rig's six-vertex strip: what each makes of a deformer's weights, which vertices it puts in and
 * takes out, how the vertex's other weights and its locks are treated, and the same tools over the parent's share.
 */
class SkinWeightToolsTest {
	private val normalizing = WeightEditRules(autoNormalize = true)
	private val plain = WeightEditRules(autoNormalize = false)
	private val everyVertex = IntArray(WEIGHT_RIG_VERTEX_COUNT) { vertexIndex -> vertexIndex }
	private val upperAlone = setOf(WEIGHT_RIG_UPPER)
	private val everyBone = setOf(WEIGHT_RIG_UPPER, WEIGHT_RIG_LOWER, WEIGHT_RIG_SIDE)

	/** Where every mesh vertex rests under the deformer a test has vertices join. */
	private val joinRests = FloatArray(WEIGHT_RIG_VERTEX_COUNT * 2) { componentIndex -> weightRigRest(componentIndex / 2, 500f)[componentIndex % 2] }

	/** The six vertices in a row, each joined to the one before it and the one after. */
	private val inARow = List(WEIGHT_RIG_VERTEX_COUNT) { vertexIndex -> listOf(vertexIndex - 1, vertexIndex + 1).filter { neighbor -> neighbor in 0 until WEIGHT_RIG_VERTEX_COUNT }.toIntArray() }

	/**
	 * A tool run over a skin, with the vertices in a row and a place at hand for any vertex that joins.
	 *
	 * @param SkinBinding     skin        The skin.
	 * @param WeightTool      tool        The tool.
	 * @param Set<DeformerId> deformerIds The deformers it works on.
	 * @param WeightEditRules rules       How the other weights are treated.
	 * @param IntArray        vertices    The vertices it acts on.
	 * @return SkinBinding The edited skin, which breaks none of a skin's rules.
	 */
	private fun ran(skin: SkinBinding, tool: WeightTool, deformerIds: Set<DeformerId> = upperAlone, rules: WeightEditRules = plain, vertices: IntArray = everyVertex): SkinBinding {
		val edited = skin.withWeightTool(tool, deformerIds, vertices, WEIGHT_RIG_VERTEX_COUNT, inARow, rules) { joinRests }
		assertEquals(emptyList(), weightRigStrip(edited).skinProblems(), "$tool leaves a sound skin")

		return edited
	}

	/**
	 * Asserts a deformer's weights over the mesh.
	 *
	 * @param List<Float?> expected   One weight per vertex, null where it is not a member.
	 * @param SkinBinding  skin       The skin.
	 * @param DeformerId   deformerId The deformer.
	 * @param String?      label      What is being checked.
	 */
	private fun assertWeights(expected: List<Float?>, skin: SkinBinding, deformerId: DeformerId = WEIGHT_RIG_UPPER, label: String? = null) {
		val actual = assertNotNull(skin.groupWeights(deformerId, WEIGHT_RIG_VERTEX_COUNT)).map { weight -> weight.takeUnless { held -> held.isNaN() } }

		assertEquals(expected.map { weight -> weight == null }, actual.map { weight -> weight == null }, "$label: the members of $deformerId, whose weights are $actual")

		for ((vertexIndex, weight) in expected.withIndex()) {
			if (weight != null) {
				assertEquals(weight, assertNotNull(actual[vertexIndex]), 1e-6f, "$label: $deformerId on vertex $vertexIndex")
			}
		}
	}

	/** The upper bone on four vertices, one of them at 0, and no other bone. */
	private fun oneBone(): SkinBinding = SkinBinding(listOf(weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1, 2, 3), floatArrayOf(0.5f, 0.25f, 0.1f, 0f), base = 100f, keyed = true)))

	/** Two bones that carry vertices 1 to 3 whole between them, vertex 2 three quarters to a quarter. */
	private fun seam(): SkinBinding =
		SkinBinding(
			listOf(
				weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(1, 2), floatArrayOf(1f, 0.75f), base = 100f),
				weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(2, 3), floatArrayOf(0.25f, 1f), base = 200f, keyed = true),
			),
		)

	@Test
	fun normalizeBringsTheLargestWeightToOneAndTheOthersWithIt() {
		assertWeights(listOf(1f, 0.5f, 0.2f, 0f, null, null), ran(oneBone(), WeightTool.Normalize))
		assertWeights(listOf(0.5f, 1f, 0.4f, 0f, null, null), ran(oneBone(), WeightTool.Normalize, vertices = intArrayOf(1, 2, 3, 4)), label = "the largest of the vertices acted on")

		val whole = seam()

		assertSame(whole, ran(whole, WeightTool.Normalize), "the upper bone's largest is 1 already")
		assertSame(whole, ran(whole, WeightTool.Normalize, vertices = intArrayOf(0, 4)), "and there is none among vertices it does not hold")
	}

	@Test
	fun levelsAddsThenMultipliesAndHoldsToZeroAndOne() {
		assertWeights(listOf(1f, 0.75f, 0.45f, 0.25f, null, null), ran(oneBone(), WeightTool.Levels(offset = 0.125f, gain = 2f)), label = "each is raised, then doubled")
		assertWeights(listOf(0.3f, 0.05f, 0f, 0f, null, null), ran(oneBone(), WeightTool.Levels(offset = -0.2f)), label = "a weight brought to 0 stays")

		val skin = oneBone()

		assertSame(skin, ran(skin, WeightTool.Levels()), "at its defaults it changes nothing")
	}

	@Test
	fun quantizeRoundsEachWeightToTheNearestStep() {
		assertWeights(listOf(0.5f, 0.25f, 0f, 0f, null, null), ran(oneBone(), WeightTool.Quantize()), label = "quarters")
		assertWeights(listOf(0.6f, 0.2f, 0.2f, 0f, null, null), ran(oneBone(), WeightTool.Quantize(steps = 5)), label = "fifths, a half step rounding up")
		assertWeights(listOf(1f, 0f, 0f, 0f, null, null), ran(oneBone(), WeightTool.Quantize(steps = 1)), label = "one step is all or nothing")
	}

	@Test
	fun invertPutsInTheVerticesTheBoneDoesNotHoldAndTakesOutTheOnesItHeldWhole() {
		val skin = SkinBinding(listOf(weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.25f, 0f), base = 100f, keyed = true)))
		val inverted = ran(skin, WeightTool.Invert())

		assertWeights(listOf(null, 0.75f, 1f, 1f, 1f, 1f), inverted)

		val influence = assertNotNull(inverted.influenceOf(WEIGHT_RIG_UPPER))

		assertContentEquals(weightRigRest(1, 100f), influence.restPositions.copyOfRange(0, 2), "a vertex that stayed rests where it did")
		assertContentEquals(weightRigRest(3, 500f), influence.restPositions.copyOfRange(4, 6), "and one that joined, where it was given")
		assertContentEquals(floatArrayOf(0f, 0f), assertNotNull(influence.offsetGrid).cells[1].form.positionDeltas.copyOfRange(4, 6), "with no offset on any key")

		assertWeights(listOf(null, 0.75f, 1f, null, null, null), ran(skin, WeightTool.Invert(addWeights = false)), label = "with no vertex put in")
		assertWeights(listOf(0f, 0.75f, 1f, 1f, 1f, 1f), ran(skin, WeightTool.Invert(removeWeights = false)), label = "with none taken out")
	}

	@Test
	fun cleanTakesOutTheVerticesAtOrUnderTheLimit() {
		assertWeights(listOf(0.5f, 0.25f, 0.1f, null, null, null), ran(oneBone(), WeightTool.Clean()), label = "at 0, only a weight of nothing")
		assertWeights(listOf(0.5f, null, null, null, null, null), ran(oneBone(), WeightTool.Clean(limit = 0.25f)), label = "the limit itself is taken out")
		assertWeights(listOf(0.5f, 0.25f, 0.1f, 0f, null, null), ran(oneBone(), WeightTool.Clean(limit = 0.25f, keepSingle = true)), label = "and stays where it is the vertex's last")

		val skin = seam()

		assertSame(skin, ran(skin, WeightTool.Clean()), "a skin with no weight of nothing is left as it is")
	}

	/** Keep Single keeps the group a vertex has most weight in, whichever comes first, and only where no other holds it. */
	@Test
	fun keepSingleKeepsTheLargestWeightOfAVertexThatWouldLeaveEveryGroup() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1), floatArrayOf(0.1f, 0.1f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(0, 1), floatArrayOf(0.2f, 0.7f)),
				),
			)
		val cleaned = ran(skin, WeightTool.Clean(limit = 0.3f, keepSingle = true), everyBone)

		assertWeights(listOf(null, null, null, null, null, null), cleaned)
		assertWeights(listOf(0.2f, 0.7f, null, null, null, null), cleaned, WEIGHT_RIG_LOWER)
		assertWeights(listOf(null, 0.7f, null, null, null, null), ran(skin, WeightTool.Clean(limit = 0.3f), everyBone), WEIGHT_RIG_LOWER, "without it the vertex leaves both")

		val upperOnly = ran(skin, WeightTool.Clean(limit = 0.3f, keepSingle = true))

		assertWeights(listOf(null, null, null, null, null, null), upperOnly, label = "the lower bone, which is not being cleaned, still holds the vertex")
	}

	/** With Auto Normalize the bones that stay fill what a vertex gave up, and a vertex that left at 0 gave up nothing. */
	@Test
	fun cleanHasTheOtherBonesFillOnlyWhatAVertexGaveUp() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1), floatArrayOf(0.1f, 0f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(0, 1), floatArrayOf(0.5f, 0.5f)),
				),
			)
		val cleaned = ran(skin, WeightTool.Clean(limit = 0.1f), everyBone, normalizing)

		assertWeights(listOf(null, null, null, null, null, null), cleaned)
		assertWeights(listOf(1f, 0.5f, null, null, null, null), cleaned, WEIGHT_RIG_LOWER, "the lower bone fills the first vertex, as when it is taken out by hand")
		assertWeights(listOf(0.5f, 0.5f, null, null, null, null), ran(skin, WeightTool.Clean(limit = 0.1f), everyBone), WEIGHT_RIG_LOWER, "without Auto Normalize the parent takes it")
	}

	@Test
	fun smoothBlendsEachWeightWithItsNeighborsAndSpreadsPastTheEdge() {
		val skin = SkinBinding(listOf(weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1), floatArrayOf(1f, 1f), base = 100f)))

		assertWeights(listOf(1f, 0.75f, 0.25f, null, null, null), ran(skin, WeightTool.Smooth()))
		assertWeights(listOf(1f, 0.5f, 0.5f, null, null, null), ran(skin, WeightTool.Smooth(factor = 1f)), label = "the whole way to the mean")
		assertWeights(listOf(0.875f, 0.6875f, 0.3125f, 0.0625f, null, null), ran(skin, WeightTool.Smooth(iterations = 2)), label = "each time reads what the time before left")
		assertWeights(listOf(1f, 1f, 0.25f, null, null, null), ran(skin, WeightTool.Smooth(), vertices = intArrayOf(2)), label = "the vertices beside the one acted on are read and not written")

		val untouched = ran(skin, WeightTool.Smooth(factor = 0f))

		assertSame(skin, untouched, "a factor of 0 changes nothing")
		assertSame(skin, skin.withWeightTool(WeightTool.Smooth(), upperAlone, everyVertex, WEIGHT_RIG_VERTEX_COUNT, List(WEIGHT_RIG_VERTEX_COUNT) { IntArray(0) }, plain) { joinRests }, "nor do vertices no edge joins")
	}

	/** Expand leaves out the smaller weights around a vertex, so an edge moves out; below 0 it leaves out the larger ones. */
	@Test
	fun expandGrowsOrShrinksWhatIsSmoothed() {
		val skin = SkinBinding(listOf(weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1), floatArrayOf(1f, 1f), base = 100f)))

		assertWeights(listOf(1f, 1f, 0.25f, null, null, null), ran(skin, WeightTool.Smooth(expand = 1f)), label = "nothing gives way")
		assertWeights(listOf(1f, 0.75f, null, null, null, null), ran(skin, WeightTool.Smooth(expand = -1f)), label = "nothing spreads")
		// Vertex 1 reads 1 whole, and at half its share a 0 that counts as a half: a mean of 1.25 over 1.5.
		assertWeights(listOf(1f, 0.5f + 0.5f * 1.25f / 1.5f, 0.25f, null, null, null), ran(skin, WeightTool.Smooth(expand = 0.5f)), label = "half way")
	}

	/** A vertex a smoothing leaves at 0 leaves the group with nothing else of it changed. */
	@Test
	fun aMemberOfNoWeightThatSmoothingLeavesAtZeroLeavesAlone() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(4), floatArrayOf(0f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(4), floatArrayOf(0.5f)),
				),
			)
		val smoothed = ran(skin, WeightTool.Smooth(), rules = normalizing)

		assertWeights(listOf(null, null, null, null, null, null), smoothed)
		assertWeights(listOf(null, null, null, null, 0.5f, null), smoothed, WEIGHT_RIG_LOWER, "the lower bone does not fill what nothing gave up")
	}

	@Test
	fun withAutoNormalizeTheBonesNotWorkedOnFillWhatATooLLeaves() {
		val skin = seam()
		val halved = ran(skin, WeightTool.Levels(gain = 0.5f), rules = normalizing)

		assertWeights(listOf(null, 0.5f, 0.375f, null, null, null), halved)
		assertWeights(listOf(null, null, 0.625f, 1f, null, null), halved, WEIGHT_RIG_LOWER)
		assertEquals(0.5f, halved.parentWeightAt(1), "a vertex no other bone holds goes to the parent")

		val left = ran(skin, WeightTool.Levels(gain = 0.5f))

		assertWeights(listOf(null, null, 0.25f, 1f, null, null), left, WEIGHT_RIG_LOWER, "without it the lower bone stays")
		assertEquals(0.375f, left.parentWeightAt(2), "and the parent takes the difference")
	}

	/** A vertex whose own weight a tool does not move keeps its other weights, though they do not sum to 1. */
	@Test
	fun aVertexTheToolDoesNotMoveIsNotNormalized() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1), floatArrayOf(0.5f, 0.3f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(0, 1), floatArrayOf(0.25f, 0.25f)),
				),
			)
		val quantized = ran(skin, WeightTool.Quantize(), rules = normalizing)

		assertWeights(listOf(0.5f, 0.25f, null, null, null, null), quantized)
		assertWeights(listOf(0.25f, 0.75f, null, null, null, null), quantized, WEIGHT_RIG_LOWER)
	}

	/** Over several bones each is read as the skin stood, so the result is the same whichever is listed first. */
	@Test
	fun aToolOverEveryBoneDoesNotDependOnTheirOrder() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.5f, 0.2f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(1, 2, 3), floatArrayOf(0.25f, 0.5f, 1f)),
					weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(2, 4), floatArrayOf(0.3f, 0.6f)),
				),
			)
		val reversed = SkinBinding(skin.influences.reversed())

		for (tool in listOf(WeightTool.Normalize, WeightTool.Invert(), WeightTool.Clean(0.3f), WeightTool.Quantize(), WeightTool.Levels(0.1f, 1.2f), WeightTool.Smooth(iterations = 3, expand = 0.2f))) {
			for (rules in listOf(normalizing, plain, normalizing.copy(locked = setOf(WEIGHT_RIG_SIDE)))) {
				val inOrder = ran(skin, tool, everyBone, rules)
				val inReverse = ran(reversed, tool, everyBone, rules)

				for (deformerId in everyBone) {
					assertWeights(assertNotNull(inReverse.groupWeights(deformerId, WEIGHT_RIG_VERTEX_COUNT)).map { weight -> weight.takeUnless { held -> held.isNaN() } }, inOrder, deformerId, "$tool under $rules")
				}
			}
		}
	}

	/** The bones a tool works on do not fill for one another: what they leave together is the parent's, and past 1 they come down together. */
	@Test
	fun aToolOverEveryBoneLeavesTheParentWhatTheyLeave() {
		val halved = ran(seam(), WeightTool.Levels(gain = 0.5f), everyBone, normalizing)

		assertWeights(listOf(null, 0.5f, 0.375f, null, null, null), halved)
		assertWeights(listOf(null, null, 0.125f, 0.5f, null, null), halved, WEIGHT_RIG_LOWER)
		assertEquals(0.5f, halved.parentWeightAt(2))

		val doubled = ran(seam(), WeightTool.Levels(gain = 2f), everyBone)

		assertWeights(listOf(null, 1f, 1f / 1.5f, null, null, null), doubled, label = "1 and a half between them")
		assertWeights(listOf(null, null, 0.5f / 1.5f, 1f, null, null), doubled, WEIGHT_RIG_LOWER)
	}

	/** Smoothing every bone at once blends the parent's share with them, and leaves none where the bones held every vertex. */
	@Test
	fun smoothingEveryBoneKeepsAVertexAsWholeAsItsNeighbors() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1, 2), floatArrayOf(1f, 1f, 1f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(3, 4, 5), floatArrayOf(1f, 1f, 1f)),
				),
			)
		val smoothed = ran(skin, WeightTool.Smooth(iterations = 3), everyBone, normalizing)

		for (vertexIndex in everyVertex) {
			assertEquals(0f, smoothed.parentWeightAt(vertexIndex), "vertex $vertexIndex is still the bones' whole")
		}

		assertTrue(smoothed.weightsAt(2).size == 2 && smoothed.weightsAt(3).size == 2, "and the seam is shared")
	}

	@Test
	fun aLockedBoneIsNeitherWorkedOnNorMadeToGiveWay() {
		val skin = seam()
		val lowerLocked = plain.copy(locked = setOf(WEIGHT_RIG_LOWER))
		val inverted = ran(skin, WeightTool.Invert(), everyBone, lowerLocked)

		assertWeights(listOf(null, null, 0.25f, 1f, null, null), inverted, WEIGHT_RIG_LOWER)
		assertWeights(listOf(1f, null, 0.25f, null, 1f, 1f), inverted, label = "vertex 3 has no room for the upper bone, so it does not join")
		assertSame(skin, ran(skin, WeightTool.Invert(), everyBone, lowerLocked, intArrayOf(3)), "nor is a vertex that found no room a change")
		assertSame(skin, ran(skin, WeightTool.Levels(gain = 0.5f), upperAlone, plain.copy(locked = upperAlone)), "a tool over a locked bone alone changes nothing")
	}

	/** Rests are asked for the bones a vertex is to join and no other, once each, and a bone with none takes no vertex. */
	@Test
	fun restsAreAskedOnlyWhereAVertexJoins() {
		val asked = ArrayList<DeformerId>()

		/**
		 * A tool run with every request for rests noted and none given.
		 *
		 * @param SkinBinding skin The skin.
		 * @param WeightTool  tool The tool.
		 * @return SkinBinding The edited skin.
		 */
		fun ranWithNoRests(skin: SkinBinding, tool: WeightTool): SkinBinding =
			skin.withWeightTool(tool, everyBone, everyVertex, WEIGHT_RIG_VERTEX_COUNT, inARow, plain) { deformerId ->
				asked.add(deformerId)
				null
			}

		ranWithNoRests(oneBone(), WeightTool.Levels(gain = 0.5f))
		ranWithNoRests(seam(), WeightTool.Clean(limit = 0.5f))
		ranWithNoRests(oneBone(), WeightTool.Invert(addWeights = false))

		assertEquals(emptyList(), asked, "nothing joined")

		val inverted = ranWithNoRests(seam(), WeightTool.Invert())

		assertEquals(listOf(WEIGHT_RIG_UPPER, WEIGHT_RIG_LOWER), asked)
		assertWeights(listOf(null, null, 0.25f, null, null, null), inverted, label = "the members are inverted, and no vertex joined")
	}

	/** A vertex whose place is not a number stays out of the group, and a tool puts the others in. */
	@Test
	fun aVertexWithNoPlaceToRestDoesNotJoin() {
		val outOfReach = joinRests.copyOf().also { rests -> rests[8] = Float.NaN }
		val inverted = oneBone().withWeightTool(WeightTool.Invert(), upperAlone, everyVertex, WEIGHT_RIG_VERTEX_COUNT, inARow, plain) { outOfReach }

		assertWeights(listOf(0.5f, 0.75f, 0.9f, 1f, null, 1f), inverted, label = "vertex 4 has no place to rest at")
		assertEquals(emptyList(), weightRigStrip(inverted).skinProblems())
	}

	@Test
	fun theToolsWorkOnWhatTheParentKeepsByScalingTheBones() {
		val skin =
			SkinBinding(
				listOf(
					weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1, 2), floatArrayOf(0.3f, 0.75f, 0.9f)),
					weightRigInfluence(WEIGHT_RIG_LOWER, intArrayOf(0), floatArrayOf(0.3f)),
				),
			)

		/**
		 * A tool run over the parent's share of the skin.
		 *
		 * @param WeightTool tool The tool.
		 * @return SkinBinding The edited skin.
		 */
		fun ranOnParent(tool: WeightTool): SkinBinding {
			val edited = skin.withWeightToolOnParent(tool, everyVertex, WEIGHT_RIG_VERTEX_COUNT, inARow, emptySet())
			assertEquals(emptyList(), weightRigStrip(edited).skinProblems())

			return edited
		}

		val inverted = ranOnParent(WeightTool.Invert())

		assertEquals(0.6f, inverted.parentWeightAt(0), 1e-6f)
		assertWeights(listOf(0.2f, 0.25f, 0.1f, null, null, null), inverted, label = "the two bones of the first vertex come down alike")
		assertEquals(1f, inverted.parentWeightAt(5), "a vertex no bone holds has none to give it to")

		val cleaned = ranOnParent(WeightTool.Clean(limit = 0.25f))

		assertWeights(listOf(0.3f, 1f, 1f, null, null, null), cleaned, label = "the bones take the little the parent had")
		assertEquals(0.4f, cleaned.parentWeightAt(0), 1e-6f, "and what is over the limit stays")
		assertEquals(0.5f, ranOnParent(WeightTool.Quantize(steps = 2)).parentWeightAt(0), 1e-6f)
		assertSame(skin, ranOnParent(WeightTool.Levels()), "and at settings that do nothing it is the same skin")
	}
}