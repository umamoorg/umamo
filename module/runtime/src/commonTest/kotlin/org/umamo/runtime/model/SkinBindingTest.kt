package org.umamo.runtime.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins a skin's own arithmetic and rules: the weight each vertex leaves its parent and the tolerance that weight is
 * read through, the count of deformers a vertex is weighted to, the rewrite of the members' rest positions, the
 * deformers that carry a drawable, the lookup of the drawables a deformer influences, and each rule a skin can break.
 */
class SkinBindingTest {
	private val parent = DeformerId("parent")
	private val upper = DeformerId("upper")
	private val lower = DeformerId("lower")

	/**
	 * An influence over [vertices] with a rest position of (index, index) per member.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @param IntArray   vertices   The member vertices.
	 * @param FloatArray weights    One weight per member.
	 * @return SkinInfluence The influence.
	 */
	private fun influence(deformerId: DeformerId, vertices: IntArray, weights: FloatArray): SkinInfluence =
		SkinInfluence(deformerId, vertices, weights, FloatArray(vertices.size * 2) { componentIndex -> (componentIndex / 2).toFloat() })

	/**
	 * A four-vertex drawable under [parent] with the given skin.
	 *
	 * @param SkinBinding? skin The skin.
	 * @param DrawableId   id   The drawable's id.
	 * @return Drawable The drawable.
	 */
	private fun drawable(skin: SkinBinding?, id: DrawableId = DrawableId("strip")): Drawable =
		Drawable(
			id = id,
			name = id.raw,
			parentDeformerId = parent,
			blendMode = BlendMode.Normal,
			maskedBy = emptyList(),
			mesh = DrawableMesh.withLocalEqualToCanvas(FloatArray(8), FloatArray(8), intArrayOf(0, 1, 2, 1, 2, 3)),
			geometryGrid = null,
			skin = skin,
		)

	@Test
	fun aVertexLeavesItsParentWhatItsInfluencesDoNotTake() {
		val skin =
			SkinBinding(
				listOf(
					influence(upper, intArrayOf(0, 1), floatArrayOf(1f, 0.25f)),
					influence(lower, intArrayOf(1, 2), floatArrayOf(0.5f, 0.25f)),
				),
			)

		assertEquals(0f, skin.parentWeightAt(0))
		assertEquals(0.25f, skin.parentWeightAt(1))
		assertEquals(0.75f, skin.parentWeightAt(2))
		assertEquals(1f, skin.parentWeightAt(3), "a vertex in no influence stays with the parent whole")
		assertContentEquals(floatArrayOf(0f, 0.25f, 0.75f, 1f), skin.parentWeights(4))
		assertTrue(skin.parentKeepsWeight(4))
	}

	@Test
	fun weightsOneFloatStepShortOfOneLeaveTheParentNone() {
		val weights = floatArrayOf(2f / 24f, 17f / 24f, 5f / 24f)
		val skin =
			SkinBinding(
				listOf(
					influence(upper, intArrayOf(0, 1), floatArrayOf(weights[0], 1f)),
					influence(lower, intArrayOf(0), floatArrayOf(weights[1])),
					influence(DeformerId("third"), intArrayOf(0), floatArrayOf(weights[2])),
				),
			)

		// The premise: these three sum short of 1 as floats, so it is the tolerance that leaves the parent none.
		assertTrue(weights[0] + weights[1] + weights[2] < 1f)
		assertEquals(0f, skin.parentWeightAt(0))
		assertTrue(!skin.parentKeepsWeight(2))
		assertNull(skin.parentWeights(2), "no vertex leaves the parent any weight")
		assertTrue(skin.parentKeepsWeight(3), "a third vertex is a member of nothing")
	}

	@Test
	fun twoWeightsOnTheTwentyFourthGridSumToExactlyOne() {
		for (numerator in 1..23) {
			assertEquals(1f, numerator / 24f + (24 - numerator) / 24f, "$numerator / 24 and its complement")
		}
	}

	@Test
	fun aWeightJustOverTheToleranceStaysWithTheParent() {
		val kept = SKIN_WEIGHT_TOLERANCE * 4f
		val skin = SkinBinding(listOf(influence(upper, intArrayOf(0), floatArrayOf(1f - kept))))

		assertTrue(skin.parentWeightAt(0) > 0f)
		assertTrue(skin.parentKeepsWeight(1))
	}

	@Test
	fun anInfluenceWithNoMembersTakesNothing() {
		val skin = SkinBinding(listOf(influence(upper, IntArray(0), FloatArray(0))))

		assertContentEquals(floatArrayOf(1f, 1f), skin.parentWeights(2))
		assertContentEquals(intArrayOf(1, 1), skin.influenceCounts(2))
		assertTrue(drawable(skin).skinProblems().isEmpty())
	}

	@Test
	fun aVertexCountsItsInfluencesAndItsParentWhereTheParentKeepsWeight() {
		val skin =
			SkinBinding(
				listOf(
					influence(upper, intArrayOf(0, 1, 2), floatArrayOf(0.5f, 0.25f, 0f)),
					influence(lower, intArrayOf(0, 1), floatArrayOf(0.5f, 0.25f)),
				),
			)

		// Vertex 0: two bones.  Vertex 1: two bones and the parent.  Vertex 2: the parent alone, a member at weight 0.
		assertContentEquals(intArrayOf(2, 3, 1, 1), skin.influenceCounts(4))
		assertEquals(listOf(1), skin.verticesOverInfluenceLimit(4, limit = 2))
		assertEquals(emptyList(), skin.verticesOverInfluenceLimit(4, limit = 3))
	}

	@Test
	fun anInfluenceIsFoundByItsDeformer() {
		val first = influence(upper, intArrayOf(0), floatArrayOf(1f))
		val skin = SkinBinding(listOf(first))

		assertSame(first, skin.influenceOf(upper))
		assertNull(skin.influenceOf(lower))
	}

	@Test
	fun theDrawablesADeformerInfluencesAreThoseWhoseSkinNamesIt() {
		val skinned = drawable(SkinBinding(listOf(influence(upper, intArrayOf(0), floatArrayOf(1f)))), DrawableId("skinned"))
		val other = drawable(SkinBinding(listOf(influence(lower, intArrayOf(0), floatArrayOf(1f)))), DrawableId("other"))
		val plain = drawable(null, DrawableId("plain"))
		val model = PuppetModel(emptyList(), emptyList(), emptyList(), listOf(skinned, other, plain), emptyList(), null)

		assertEquals(listOf(skinned), model.drawablesInfluencedBy(upper))
		assertEquals(emptyList(), model.drawablesInfluencedBy(parent), "a parent is not an influence")
	}

	@Test
	fun aCopyReplacesOnlyTheFieldsItIsGiven() {
		val original = influence(upper, intArrayOf(0, 1), floatArrayOf(0.5f, 0.5f))
		val moved = FloatArray(4) { 9f }
		val copy = original.copy(restPositions = moved)

		assertEquals(upper, copy.deformerId)
		assertSame(original.vertices, copy.vertices)
		assertSame(original.weights, copy.weights)
		assertSame(moved, copy.restPositions)
		assertNull(copy.offsetGrid)
	}

	@Test
	fun newRestPositionsRewriteTheInfluencesTheyMove() {
		val first = influence(upper, intArrayOf(0, 1), floatArrayOf(1f, 1f))
		val second = influence(lower, intArrayOf(2), floatArrayOf(1f))
		val skin = SkinBinding(listOf(first, second))
		val moved = floatArrayOf(5f, 6f, 7f, 8f)

		val rested = skin.withRestPositions(listOf(moved, second.restPositions))

		assertSame(moved, rested.influences[0].restPositions, "the moved influence holds the array it was given")
		assertSame(first.vertices, rested.influences[0].vertices)
		assertSame(first.weights, rested.influences[0].weights)
		assertSame(second, rested.influences[1], "an influence given the array it holds is carried over")
		assertSame(skin, skin.withRestPositions(listOf(first.restPositions, second.restPositions)), "the arrays it holds change nothing")
		assertSame(skin, skin.withRestPositions(listOf(moved)), "a list of another count changes nothing")
		assertSame(skin, skin.withRestPositions(listOf(moved, second.restPositions, FloatArray(2))), "a longer one included")
		assertSame(skin, skin.withRestPositions(listOf(FloatArray(2), second.restPositions)), "an array of another length changes nothing")
	}

	@Test
	fun aBindingDiffersOnlyInRestPositionsWhenEveryOtherArrayIsTheOneItHeld() {
		val first = influence(upper, intArrayOf(0, 1), floatArrayOf(1f, 1f))
		val second = influence(lower, intArrayOf(2), floatArrayOf(1f))
		val skin = SkinBinding(listOf(first, second))

		assertTrue(skin.differsOnlyInRestPositions(skin))
		assertTrue(skin.withRestPositions(listOf(FloatArray(4), second.restPositions)).differsOnlyInRestPositions(skin), "one influence resting elsewhere")
		assertFalse(SkinBinding(listOf(first.copy(weights = first.weights.copyOf()), second)).differsOnlyInRestPositions(skin), "new weights, though equal")
		assertFalse(SkinBinding(listOf(first.copy(vertices = first.vertices.copyOf()), second)).differsOnlyInRestPositions(skin), "new members, though equal")
		assertFalse(SkinBinding(listOf(first.copy(deformerId = parent), second)).differsOnlyInRestPositions(skin), "another deformer")
		assertFalse(SkinBinding(listOf(first.copy(restPositions = FloatArray(6)), second)).differsOnlyInRestPositions(skin), "rest positions of another length")
		assertFalse(SkinBinding(listOf(first)).differsOnlyInRestPositions(skin), "an influence fewer")
		assertFalse(SkinBinding(listOf(second, first)).differsOnlyInRestPositions(skin), "the influences in another order")
		val keyed = first.copy(offsetGrid = KeyformGrid(listOf(KeyformAxis(ParameterId("P"), floatArrayOf(0f))), listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(4))))))
		assertFalse(SkinBinding(listOf(keyed, second)).differsOnlyInRestPositions(skin), "keyed offsets gained")
	}

	@Test
	fun aDrawableIsCarriedByItsParentAndItsInfluences() {
		val skin = SkinBinding(listOf(influence(upper, intArrayOf(0), floatArrayOf(1f)), influence(lower, intArrayOf(1), floatArrayOf(1f))))

		assertEquals(listOf(parent, upper, lower), drawable(skin).carryingDeformers())
		assertEquals(listOf(parent), drawable(null).carryingDeformers())
		assertEquals(listOf(upper, lower), drawable(skin).copy(parentDeformerId = null).carryingDeformers())
		assertTrue(drawable(null).copy(parentDeformerId = null).carryingDeformers().isEmpty())
	}

	@Test
	fun aSoundSkinHasNoProblems() {
		val offsets =
			KeyformGrid(
				listOf(KeyformAxis(ParameterId("Param"), floatArrayOf(0f, 1f))),
				listOf(KeyformCell(intArrayOf(0), MeshDeltaForm(FloatArray(4))), KeyformCell(intArrayOf(1), MeshDeltaForm(FloatArray(4) { 1f }))),
			)
		val skin =
			SkinBinding(
				listOf(
					influence(upper, intArrayOf(0, 1), floatArrayOf(1f, 0.5f)).copy(offsetGrid = offsets),
					influence(lower, intArrayOf(1, 3), floatArrayOf(0.5f, 0f)),
				),
			)

		assertEquals(emptyList(), drawable(skin).skinProblems())
		assertEquals(emptyList(), drawable(null).skinProblems())
	}

	@Test
	fun eachBrokenRuleIsNamed() {
		val sound = influence(upper, intArrayOf(0, 1), floatArrayOf(0.5f, 0.5f))
		val shortCell = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), MeshDeltaForm(FloatArray(2)))))
		val cases: List<Pair<SkinBinding, SkinProblem>> =
			listOf(
				SkinBinding(listOf(influence(parent, intArrayOf(0), floatArrayOf(1f)))) to SkinProblem.InfluenceNamesTheParent(parent),
				SkinBinding(listOf(sound, influence(upper, intArrayOf(2), floatArrayOf(1f)))) to SkinProblem.InfluenceRepeated(upper),
				SkinBinding(listOf(SkinInfluence(upper, intArrayOf(0, 1), floatArrayOf(1f), FloatArray(4)))) to SkinProblem.InfluenceSizesDisagree(upper),
				SkinBinding(listOf(SkinInfluence(upper, intArrayOf(0, 1), floatArrayOf(1f, 1f), FloatArray(2)))) to SkinProblem.InfluenceSizesDisagree(upper),
				SkinBinding(listOf(sound.copy(offsetGrid = shortCell))) to SkinProblem.InfluenceSizesDisagree(upper),
				SkinBinding(listOf(influence(upper, intArrayOf(0, 4), floatArrayOf(1f, 1f)))) to SkinProblem.MemberOutOfRange(upper, 4),
				SkinBinding(listOf(influence(upper, intArrayOf(-1, 0), floatArrayOf(1f, 1f)))) to SkinProblem.MemberOutOfRange(upper, -1),
				SkinBinding(listOf(influence(upper, intArrayOf(1, 0), floatArrayOf(0.5f, 0.5f)))) to SkinProblem.MembersNotAscending(upper),
				SkinBinding(listOf(influence(upper, intArrayOf(1, 1), floatArrayOf(0.25f, 0.25f)))) to SkinProblem.MembersNotAscending(upper),
				SkinBinding(listOf(influence(upper, intArrayOf(2), floatArrayOf(1.5f)))) to SkinProblem.WeightOutOfRange(upper, 2),
				SkinBinding(listOf(influence(upper, intArrayOf(2), floatArrayOf(-0.25f)))) to SkinProblem.WeightOutOfRange(upper, 2),
				SkinBinding(listOf(influence(upper, intArrayOf(2), floatArrayOf(Float.NaN)))) to SkinProblem.WeightOutOfRange(upper, 2),
				SkinBinding(listOf(influence(upper, intArrayOf(3), floatArrayOf(0.75f)), influence(lower, intArrayOf(3), floatArrayOf(0.5f)))) to SkinProblem.WeightsExceedOne(3),
				SkinBinding(listOf(SkinInfluence(upper, intArrayOf(0), floatArrayOf(1f), floatArrayOf(Float.NaN, 0f)))) to SkinProblem.PositionNotFinite(upper),
				SkinBinding(listOf(influence(upper, intArrayOf(0), floatArrayOf(1f)).copy(offsetGrid = KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), MeshDeltaForm(floatArrayOf(0f, Float.POSITIVE_INFINITY)))))))) to
					SkinProblem.PositionNotFinite(upper),
			)

		for ((skin, expected) in cases) {
			assertEquals(listOf(expected), drawable(skin).skinProblems(), "the skin that should break only: $expected")
		}
	}

	@Test
	fun aSkinOnADrawableWithNoMeshIsAProblem() {
		val meshless = drawable(SkinBinding(listOf(influence(upper, intArrayOf(0), floatArrayOf(1f))))).copy(mesh = null)

		assertEquals(listOf<SkinProblem>(SkinProblem.DrawableHasNoMesh), meshless.skinProblems())
	}

	@Test
	fun weightsSummingToOneWithinTheToleranceAreSound() {
		val skin =
			SkinBinding(
				listOf(
					influence(upper, intArrayOf(0), floatArrayOf(0.5f + SKIN_WEIGHT_TOLERANCE / 4f)),
					influence(lower, intArrayOf(0), floatArrayOf(0.5f + SKIN_WEIGHT_TOLERANCE / 4f)),
				),
			)

		assertEquals(emptyList(), drawable(skin).skinProblems())
	}
}