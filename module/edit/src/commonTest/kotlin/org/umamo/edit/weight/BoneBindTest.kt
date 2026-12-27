package org.umamo.edit.weight

import org.umamo.geometry.weight.HeatWeights
import org.umamo.geometry.weight.WeightEnvelope
import org.umamo.geometry.weight.WeightSegment
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.skinProblems
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What a bind makes of a drawable's skin: whose weights are worked out, whose are kept, and where a joining vertex goes. */
class BoneBindTest {
	private val chain = setOf(LIMB_FIRST, LIMB_SECOND, LIMB_THIRD)

	/** Where along the limb a bone's middle is: the first bone's at 2, the second's at 6, the third's at 10. */
	private val middles = mapOf(LIMB_FIRST to 2, LIMB_SECOND to 6, LIMB_THIRD to 10)

	/**
	 * A bind of the limb's.
	 *
	 * @param Set            deformerIds     The chosen deformers.
	 * @param BindMethod     method          How the weights are worked out.
	 * @param Int            limit           The most deformers a vertex is left on.
	 * @param SkinShareRule? rule            What the skin is held to beside the limit.
	 * @param Boolean        parentTakesPart Whether the parent takes part where it is not chosen.
	 * @return BoneBind The bind.
	 */
	private fun bind(deformerIds: Set<DeformerId>, method: BindMethod = BindMethod.Automatic, limit: Int = 2, rule: SkinShareRule? = null, parentTakesPart: Boolean = false): BoneBind =
		BoneBind(deformerIds, method, limit, ::limbEnvelope, rule, parentTakesPart)

	/**
	 * Binds the limb in a puppet and holds the skin to the rules every skin keeps.
	 *
	 * @param PuppetModel  puppet The puppet.
	 * @param BoneBind     bind   The bind.
	 * @param BindDrawable art    The limb as it is drawn.
	 * @param Set          locked The locked groups.
	 * @param Function?    heatOf The heat's weights by segment, or null for the real ones.
	 * @return BoundSkin The result.
	 */
	private fun bound(puppet: PuppetModel, bind: BoneBind, art: BindDrawable = limbToBind(), locked: Set<DeformerId> = emptySet(), heatOf: ((List<WeightSegment>) -> HeatWeights)? = null): BoundSkin {
		val result = assertNotNull(if (heatOf == null) puppet.boundSkinOf(bind, art, locked) else puppet.boundSkinOf(bind, art, locked) { _, segments -> heatOf(segments) })
		assertEquals(emptyList(), puppet.drawables.single().copy(skin = result.skin).skinProblems())

		return result
	}

	/**
	 * A deformer's weight on a vertex.
	 *
	 * @param DeformerId deformerId  The deformer.
	 * @param Int        vertexIndex The vertex.
	 * @return Float The weight, 0 for a vertex that is no member.
	 */
	private fun SkinBinding.weight(deformerId: DeformerId, vertexIndex: Int): Float = weightsAt(vertexIndex).firstOrNull { held -> held.deformerId == deformerId }?.weight ?: 0f

	/**
	 * An influence over some of the limb's vertices, each resting where [limbRest] has it.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @param Map        weights    The weights by vertex.
	 * @param Boolean    keyed      Whether its members have offsets of their own.
	 * @return SkinInfluence The influence.
	 */
	private fun group(deformerId: DeformerId, weights: Map<Int, Float>, keyed: Boolean = false): SkinInfluence {
		val vertices = weights.keys.sorted().toIntArray()

		return SkinInfluence(
			deformerId,
			vertices,
			FloatArray(vertices.size) { memberIndex -> weights.getValue(vertices[memberIndex]) },
			// Apart from where a joining vertex would rest, so that a kept rest can be told from a new one.
			vertices.flatMap { vertexIndex -> limbRest(deformerId, vertexIndex).map { component -> component + 0.25f } }.toFloatArray(),
			if (keyed) limbOffsets(vertices, 7f) else null,
		)
	}

	/**
	 * Heat weights that are the same at every vertex.
	 *
	 * @param Float     weights  One weight per segment.
	 * @param List<Int> unsolved The segments with no solution.
	 * @return HeatWeights The weights.
	 */
	private fun evenHeat(vararg weights: Float, unsolved: List<Int> = emptyList()): HeatWeights = HeatWeights(weights.map { weight -> FloatArray(LIMB_VERTEX_COUNT) { weight } }, unsolved, 0)

	@Test
	fun automaticWeightsFollowTheBonesAndLeaveTheParentNothing() {
		val result = bound(limbPuppet(), bind(chain))
		val skin = result.skin

		assertEquals(listOf(LIMB_FIRST, LIMB_SECOND, LIMB_THIRD), skin.influences.map { influence -> influence.deformerId }, "one group per bone, in the model's order")

		for (vertexIndex in LIMB_VERTICES) {
			assertEquals(0f, skin.parentWeightAt(vertexIndex), "the bones carry vertex $vertexIndex whole")
			assertTrue(skin.weightsAt(vertexIndex).size <= 2, "vertex $vertexIndex is on no more than two")
		}

		for ((boneId, column) in middles) {
			assertTrue(skin.weight(boneId, limbVertex(column)) > 0.9f, "the middle of ${boneId.raw} is that bone's")
		}

		assertEquals(0.5f, skin.weight(LIMB_FIRST, limbVertex(4)), 0.02f, "a joint is shared evenly")
		assertEquals(0.5f, skin.weight(LIMB_SECOND, limbVertex(4)), 0.02f)
		assertTrue(result.findings.leftOut.isEmpty() && result.findings.warpsWithNoBone.isEmpty() && result.findings.outOfReach.isEmpty())
	}

	@Test
	fun aJoiningVertexRestsWhereItIsDrawnAndBringsTheKeyedShape() {
		val skin = bound(limbPuppet(), bind(chain), limbToBind(keyed = true)).skin

		for (influence in skin.influences) {
			assertContentEquals(influence.vertices.flatMap { vertexIndex -> limbRest(influence.deformerId, vertexIndex) }.toFloatArray(), influence.restPositions)
			val offsets = assertNotNull(influence.offsetGrid)
			val brought = limbOffsets(influence.vertices, limbDeformerNumber(influence.deformerId))
			assertEquals(LIMB_PARAMETER, offsets.axes.single().parameterId)
			assertContentEquals(brought.axes.single().keys, offsets.axes.single().keys)
			brought.cells.forEachIndexed { cellIndex, cell -> assertContentEquals(cell.form.positionDeltas, offsets.cells[cellIndex].form.positionDeltas, "${influence.deformerId.raw}, key $cellIndex") }
		}

		assertTrue(bound(limbPuppet(), bind(chain)).skin.influences.all { influence -> influence.offsetGrid == null }, "a drawable with no keyed shape brings none")
	}

	@Test
	fun emptyGroupsAreAddedBesideTheOnesThatAreThere() {
		val held = group(LIMB_SECOND, mapOf(0 to 0.5f))
		val skin = bound(limbPuppet(SkinBinding(listOf(held))), bind(chain + LIMB_HEAD + LIMB_WARP, BindMethod.EmptyGroups, limit = 1)).skin

		assertEquals(listOf(LIMB_SECOND, LIMB_FIRST, LIMB_THIRD, LIMB_WARP), skin.influences.map { influence -> influence.deformerId }, "the parent gets none")
		assertSame(held, skin.influences.first(), "and a group that is there stays as it is")
		assertTrue(skin.influences.drop(1).all { influence -> influence.memberCount == 0 && influence.offsetGrid == null })
	}

	@Test
	fun envelopesFadeIntoTheParentAndShareWhereTheyOverlap() {
		// Whole within half a unit of the line, and gone at two.
		val narrow = BoneBind(setOf(LIMB_FIRST), BindMethod.Envelope, 2, { boneId -> LIMB_BONES[boneId]?.let { bone -> WeightEnvelope(bone, 0.5, 0.5, 1.5) } })
		val alone = bound(limbPuppet(), narrow).skin

		assertEquals(1f, alone.weight(LIMB_FIRST, limbVertex(2)))
		assertEquals(1f - (0.5f / 1.5f) * (0.5f / 1.5f), alone.weight(LIMB_FIRST, limbVertex(2, row = 0)), 1e-6f, "a lone bone's fade is not brought up to 1")
		assertEquals((0.5f / 1.5f) * (0.5f / 1.5f), alone.parentWeightAt(limbVertex(2, row = 0)), 1e-6f)
		assertNull(alone.weightsAt(limbVertex(8)).firstOrNull(), "past the envelope a vertex is in no group")

		val both = bound(limbPuppet(), bind(setOf(LIMB_FIRST, LIMB_SECOND), BindMethod.Envelope)).skin

		assertEquals(0.5f, both.weight(LIMB_FIRST, limbVertex(4)), 1e-6f, "both are whole at the joint, and share it")
		assertEquals(0.5f, both.weight(LIMB_SECOND, limbVertex(4)), 1e-6f)
		assertEquals(0f, both.parentWeightAt(limbVertex(4)))
	}

	@Test
	fun whatASmallEnvelopeWeightGivesUpGoesToTheOtherEnvelopes() {
		// Both bones lie along the first, and give a vertex one unit from the line these weights.
		val weights = mapOf(LIMB_FIRST to 0.6, LIMB_SECOND to 0.02)
		val faint = BoneBind(weights.keys, BindMethod.Envelope, 2, { boneId -> weights[boneId]?.let { weight -> WeightEnvelope(LIMB_BONES.getValue(LIMB_FIRST), 0.0, 0.0, 1.0 / sqrt(1.0 - weight)) } })
		val skin = bound(limbPuppet(), faint).skin

		assertEquals(0f, skin.weight(LIMB_SECOND, limbVertex(2, row = 0)))
		assertEquals(0.62f, skin.weight(LIMB_FIRST, limbVertex(2, row = 0)), 1e-6f)
		assertEquals(0.38f, skin.parentWeightAt(limbVertex(2, row = 0)), 1e-6f, "the parent gets no more than the envelopes left it")
	}

	@Test
	fun anEnvelopeSharesAVertexWithTheOtherGroupsAsTheyWeighItNow() {
		val before = SkinBinding(listOf(group(LIMB_SECOND, mapOf(limbVertex(2) to 1f, limbVertex(3) to 0.25f, limbVertex(10) to 0.5f))))
		val skin = bound(limbPuppet(before), bind(setOf(LIMB_FIRST), BindMethod.Envelope)).skin

		assertEquals(0.5f, skin.weight(LIMB_FIRST, limbVertex(2)), 1e-6f)
		assertEquals(0.5f, skin.weight(LIMB_SECOND, limbVertex(2)), 1e-6f)
		assertEquals(0.8f, skin.weight(LIMB_FIRST, limbVertex(3)), 1e-6f)
		assertEquals(0.2f, skin.weight(LIMB_SECOND, limbVertex(3)), 1e-6f)
		assertEquals(0.5f, skin.weight(LIMB_SECOND, limbVertex(10)), "a vertex the envelope does not reach is left as it was")
	}

	@Test
	fun oneBoneIsWorkedOutAgainWithoutTakingFromTheOthers() {
		val whole = bound(limbPuppet(), bind(chain)).skin
		val again = bound(limbPuppet(whole), bind(setOf(LIMB_SECOND)))

		for (vertexIndex in LIMB_VERTICES) {
			for (boneId in chain) {
				assertEquals(whole.weight(boneId, vertexIndex), again.skin.weight(boneId, vertexIndex), 0.02f, "vertex $vertexIndex on ${boneId.raw}")
			}
		}

		assertSame(whole.influenceOf(LIMB_FIRST)?.restPositions, again.skin.influenceOf(LIMB_FIRST)?.restPositions, "the others keep their members")
	}

	@Test
	fun theOtherGroupsFillWhatABoneGivesUp() {
		// The second bone holds the whole limb with the first, far past where it lies.
		val before = SkinBinding(listOf(group(LIMB_FIRST, LIMB_VERTICES.associateWith { 0.25f }), group(LIMB_SECOND, LIMB_VERTICES.associateWith { 0.75f })))
		val skin = bound(limbPuppet(before), bind(setOf(LIMB_SECOND))).skin

		assertEquals(1f, skin.weight(LIMB_FIRST, limbVertex(0)), 1e-6f, "the parent takes none of what the second bone lets go of")
		assertTrue(skin.weight(LIMB_SECOND, limbVertex(6)) > 0.9f)
		assertTrue(LIMB_VERTICES.all { vertexIndex -> skin.parentWeightAt(vertexIndex) == 0f })
	}

	@Test
	fun aVertexInNoOtherGroupGoesToTheChosenBonesWhole() {
		// The third bone has a group, but holds only its own end.
		val before = SkinBinding(listOf(group(LIMB_THIRD, mapOf(limbVertex(12) to 1f))))
		val skin = bound(limbPuppet(before), bind(setOf(LIMB_FIRST))).skin

		assertEquals(1f, skin.weight(LIMB_FIRST, limbVertex(11)), "nearest to the third bone, whose group does not hold it")
		assertTrue(skin.weight(LIMB_THIRD, limbVertex(12)) > 0.9f, "and the vertex it does hold stays its")
	}

	@Test
	fun aVertexTheChosenBonesNeitherHeldNorGetIsLeftAlone() {
		val before = SkinBinding(listOf(group(LIMB_THIRD, mapOf(limbVertex(11) to 0.6f, limbVertex(12) to 0.6f))))
		val puppet = limbPuppet(before)
		val shares = { segments: List<WeightSegment> -> if (segments.size == 1) evenHeat(1f) else evenHeat(0.01f, 0.99f) }

		assertEquals(0.6f, bound(puppet, bind(setOf(LIMB_FIRST)), heatOf = shares).skin.weight(LIMB_THIRD, limbVertex(12)), "its parent's part among them")
		assertEquals(0.4f, bound(puppet, bind(setOf(LIMB_FIRST)), heatOf = shares).skin.parentWeightAt(limbVertex(12)), 1e-6f)
	}

	@Test
	fun aLockedGroupKeepsItsMembersAndWeights() {
		val held = group(LIMB_SECOND, mapOf(limbVertex(2) to 0.4f, limbVertex(6) to 1f, limbVertex(10) to 0.4f))
		val asked = ArrayList<IntArray>()
		val rule =
			SkinShareRule { _, shareWeights, vertices, _, carriesWeight ->
				asked.add(vertices)
				val lockedShare = shareWeights.shares.indexOfFirst { influence -> influence?.deformerId == LIMB_SECOND }
				assertTrue(vertices.none { vertexIndex -> carriesWeight(lockedShare, vertexIndex) }, "nor may a rule put a vertex in it")
			}

		for (chosen in listOf(chain, setOf(LIMB_FIRST, LIMB_THIRD))) {
			val skin = bound(limbPuppet(SkinBinding(listOf(held))), bind(chosen, limit = 1, rule = rule), locked = setOf(LIMB_SECOND)).skin

			assertSame(held, skin.influenceOf(LIMB_SECOND))
			assertEquals(0.6f, skin.weight(LIMB_FIRST, limbVertex(2)), 1e-6f, "the others fill what it leaves, over the limit or not")
			assertEquals(0.6f, skin.weight(LIMB_THIRD, limbVertex(10)), 1e-6f)
			assertEquals(1, skin.weightsAt(limbVertex(6)).size, "and a vertex it holds whole has no room for another")
			assertContentEquals((LIMB_VERTICES.toSet() - held.vertices.toSet()).toIntArray(), asked.removeLast())
		}
	}

	@Test
	fun theLimitTakesFromTheGroupsBesideALockedOne() {
		val held = group(LIMB_THIRD, mapOf(5 to 0.5f))
		val skin = bound(limbPuppet(SkinBinding(listOf(held))), bind(setOf(LIMB_FIRST, LIMB_SECOND)), locked = setOf(LIMB_THIRD), heatOf = { evenHeat(0.7f, 0.3f) }).skin

		assertSame(held, skin.influenceOf(LIMB_THIRD))
		assertEquals(0.5f, skin.weight(LIMB_FIRST, 5), 1e-6f, "the larger takes the weight of the one that goes")
		assertEquals(2, skin.weightsAt(5).size)
	}

	@Test
	fun theChosenParentTakesPartAndItsShareIsWhatTheGroupsLeave() {
		val skin = bound(limbPuppet(), bind(chain + LIMB_HEAD)).skin
		val without = bound(limbPuppet(), bind(chain)).skin

		assertNull(skin.influenceOf(LIMB_HEAD), "a skin never names the parent")
		assertTrue(skin.parentWeightAt(limbVertex(1, row = 2)) > 0.5f, "by the head's own line the head is nearest")
		assertEquals(0f, without.parentWeightAt(limbVertex(1, row = 2)), "and takes no part when it is not chosen")
		assertEquals(0f, skin.parentWeightAt(limbVertex(10)))
	}

	@Test
	fun theParentAloneTakesItsShareFromTheGroupsThatAreThere() {
		val before = bound(limbPuppet(), bind(chain)).skin
		val skin = bound(limbPuppet(before), bind(setOf(LIMB_HEAD))).skin

		assertTrue(skin.parentWeightAt(limbVertex(1, row = 2)) > 0.5f)
		assertEquals(before.weight(LIMB_THIRD, limbVertex(10)), skin.weight(LIMB_THIRD, limbVertex(10)), 1e-6f)

		assertTrue(bound(limbPuppet(), bind(setOf(LIMB_HEAD))).skin.influences.isEmpty(), "with no group there is nothing to share out")
	}

	@Test
	fun aParentThatTakesPartGetsWhatAChosenOneWould() {
		val before = SkinBinding(listOf(group(LIMB_FIRST, LIMB_VERTICES.associateWith { 0.25f }), group(LIMB_SECOND, LIMB_VERTICES.associateWith { 0.25f })))
		val chosen = setOf(LIMB_FIRST, LIMB_SECOND)
		val alongside = bound(limbPuppet(before), bind(chosen, parentTakesPart = true)).skin
		val asked = bound(limbPuppet(before), bind(chosen + LIMB_HEAD)).skin

		assertTrue(alongside.parentWeightAt(limbVertex(1, row = 2)) > 0.5f, "by the head's own line the head is nearest")
		assertEquals(0f, bound(limbPuppet(before), bind(chosen)).skin.parentWeightAt(limbVertex(1, row = 2)), "and without it the groups take the vertex whole")
		LIMB_VERTICES.forEach { vertexIndex -> assertEquals(asked.weightsAt(vertexIndex), alongside.weightsAt(vertexIndex), "vertex $vertexIndex") }
	}

	/** The parent keeps vertices from the chosen bone, and has no claim of its own on the ones that bone has nothing to do with. */
	@Test
	fun aParentThatTakesPartLeavesTheVerticesTheChosenBonesNeitherHoldNorGet() {
		val before = SkinBinding(listOf(group(LIMB_FIRST, LIMB_VERTICES.associateWith { 1f }), group(LIMB_THIRD, emptyMap())))
		val nearTheHead = limbVertex(1, row = 2)
		val puppet = limbPuppet(before)

		assertEquals(1f, bound(puppet, bind(setOf(LIMB_THIRD), parentTakesPart = true)).skin.weight(LIMB_FIRST, nearTheHead))
		assertTrue(bound(puppet, bind(setOf(LIMB_THIRD, LIMB_HEAD))).skin.weight(LIMB_FIRST, nearTheHead) < 0.5f, "where a chosen parent takes it")
		assertTrue(bound(puppet, bind(setOf(LIMB_THIRD), parentTakesPart = true)).skin.weight(LIMB_THIRD, limbVertex(10)) > 0.9f, "the chosen bone gets its end all the same")
	}

	/** The parent works nothing out on its own account: with the chosen groups locked not even the limit is applied. */
	@Test
	fun aParentThatTakesPartDoesNothingWithNoBoneToWorkOut() {
		val overTheLimit = SkinBinding(listOf(group(LIMB_FIRST, LIMB_VERTICES.associateWith { 0.5f }), group(LIMB_SECOND, LIMB_VERTICES.associateWith { 0.5f }), group(LIMB_THIRD, emptyMap())))

		assertSame(overTheLimit, bound(limbPuppet(overTheLimit), bind(setOf(LIMB_THIRD), limit = 1, parentTakesPart = true), locked = setOf(LIMB_THIRD)).skin)
	}

	@Test
	fun aParentThatFollowsAChosenBoneOrAGroupsBoneGivesWayToIt() {
		val start = SkinBinding(listOf(group(LIMB_FIRST, LIMB_VERTICES.associateWith { 0.25f }), group(LIMB_SECOND, LIMB_VERTICES.associateWith { 0.25f })))
		val puppet = limbPuppet(start, parentId = LIMB_WARP)

		for (chosen in listOf(setOf(LIMB_FIRST, LIMB_SECOND), setOf(LIMB_FIRST))) {
			val alongside = bound(puppet, bind(chosen, parentTakesPart = true)).skin
			val without = bound(puppet, bind(chosen)).skin

			LIMB_VERTICES.forEach { vertexIndex -> assertEquals(without.weightsAt(vertexIndex), alongside.weightsAt(vertexIndex), "$chosen, vertex $vertexIndex") }
			assertTrue(alongside.weight(LIMB_SECOND, limbVertex(6)) > 0.9f, "the warp's own bone keeps its middle")
		}
	}

	@Test
	fun onlyTheVerticesToWeightAreWeighted() {
		val before = SkinBinding(listOf(group(LIMB_FIRST, LIMB_VERTICES.associateWith { 0.25f }, keyed = true), group(LIMB_THIRD, LIMB_VERTICES.associateWith { 0.25f })))
		val vertices = intArrayOf(limbVertex(10), limbVertex(1), limbVertex(6))
		val asked = ArrayList<IntArray>()
		val rule = SkinShareRule { _, _, given, _, _ -> asked.add(given) }
		val whole = bound(limbPuppet(before), bind(chain, limit = 1)).skin
		val some = bound(limbPuppet(before), bind(chain, limit = 1, rule = rule), limbToBind(keyed = true, vertices = vertices)).skin

		for (vertexIndex in LIMB_VERTICES) {
			assertEquals((if (vertexIndex in vertices) whole else before).weightsAt(vertexIndex), some.weightsAt(vertexIndex), "vertex $vertexIndex")
		}

		assertContentEquals(intArrayOf(limbVertex(6)), some.influenceOf(LIMB_SECOND)?.vertices, "the weights are the ones the whole mesh gives, and only those vertices join")
		assertEquals(vertices.toSet(), asked.single().toSet(), "nor is the rule given any other")
	}

	@Test
	fun aWarpTakesTheWeightsOfTheBoneAboveItInThatBonesPlace() {
		val bones = bound(limbPuppet(), bind(chain)).skin

		for (chosen in listOf(setOf(LIMB_FIRST, LIMB_WARP, LIMB_THIRD), chain + LIMB_WARP)) {
			val result = bound(limbPuppet(), bind(chosen))

			assertNull(result.skin.influenceOf(LIMB_SECOND), "the bone the warp follows gets no group beside it")
			assertTrue(result.findings.warpsWithNoBone.isEmpty())
			LIMB_VERTICES.forEach { vertexIndex -> assertEquals(bones.weight(LIMB_SECOND, vertexIndex), result.skin.weight(LIMB_WARP, vertexIndex), 1e-6f, "vertex $vertexIndex") }
		}

		val bonesFirst = bound(limbPuppet(bones), bind(chain + LIMB_WARP)).skin

		assertEquals(0, assertNotNull(bonesFirst.influenceOf(LIMB_SECOND)).memberCount, "a group the bone had already is emptied, not taken away")
		assertTrue(bonesFirst.weight(LIMB_WARP, limbVertex(6)) > 0.9f)
	}

	@Test
	fun aWarpThatIsNotChosenGivesWayToTheBoneItIsUnder() {
		val withWarp = bound(limbPuppet(), bind(setOf(LIMB_FIRST, LIMB_WARP, LIMB_THIRD))).skin
		val bones = bound(limbPuppet(), bind(chain)).skin
		val skin = bound(limbPuppet(withWarp), bind(chain)).skin

		LIMB_VERTICES.forEach { vertexIndex ->
			assertEquals(0f, skin.weight(LIMB_WARP, vertexIndex), "vertex $vertexIndex")
			assertEquals(bones.weight(LIMB_SECOND, vertexIndex), skin.weight(LIMB_SECOND, vertexIndex), 1e-6f, "vertex $vertexIndex")
		}
	}

	@Test
	fun aWarpWithNoBoneToFollowGetsAnEmptyGroupAndIsNamed() {
		val result = bound(limbPuppet(), bind(setOf(LIMB_FIRST, LIMB_WARP, LIMB_LATER_WARP, LIMB_LOOSE_WARP)))

		assertEquals(listOf(LIMB_LATER_WARP, LIMB_LOOSE_WARP), result.findings.warpsWithNoBone, "the first warp under a bone takes its weights")
		assertEquals(0, assertNotNull(result.skin.influenceOf(LIMB_LATER_WARP)).memberCount)
		assertEquals(0, assertNotNull(result.skin.influenceOf(LIMB_LOOSE_WARP)).memberCount)
		assertTrue(assertNotNull(result.skin.influenceOf(LIMB_WARP)).memberCount > 0)

		val alone = bound(limbPuppet(), bind(setOf(LIMB_LOOSE_WARP)))

		assertEquals(listOf(LIMB_LOOSE_WARP), alone.skin.influences.map { influence -> influence.deformerId }, "with nothing to work out it is the one thing added")
	}

	@Test
	fun aBoneThatCannotBeUsedKeepsItsGroupAsItWas() {
		val held = group(LIMB_SECOND, mapOf(limbVertex(6) to 0.75f, limbVertex(7) to 1f))
		val puppet = limbPuppet(SkinBinding(listOf(held)))
		val undrawn = BoneBind(chain, BindMethod.Automatic, 2, { boneId -> limbEnvelope(boneId).takeIf { boneId != LIMB_SECOND } })
		val notDrawn = bound(puppet, undrawn)

		assertEquals(listOf(LIMB_SECOND), notDrawn.findings.leftOut)
		assertSame(held, notDrawn.skin.influenceOf(LIMB_SECOND))
		assertEquals(1f, notDrawn.skin.weight(LIMB_FIRST, limbVertex(4)) + notDrawn.skin.weight(LIMB_THIRD, limbVertex(4)), 1e-6f, "the others carry on without it")

		// The second bone's segment starts at 4; it has no solution wherever it stands among the bones.
		val unsolved =
			bound(
				puppet,
				bind(chain),
				heatOf = { segments ->
					val missing = segments.indexOfFirst { segment -> segment.startX == 4.0 }
					evenHeat(*FloatArray(segments.size) { segmentIndex -> if (segmentIndex == missing) 0f else 1f / (segments.size - if (missing < 0) 0 else 1) }, unsolved = listOf(missing).filter { index -> index >= 0 })
				},
			)

		assertEquals(listOf(LIMB_SECOND), unsolved.findings.leftOut)
		assertSame(held, unsolved.skin.influenceOf(LIMB_SECOND))
		assertEquals(0.5f, unsolved.skin.weight(LIMB_FIRST, limbVertex(1)), 1e-6f)
	}

	@Test
	fun anotherGroupWhoseBoneCannotTakePartIsHeldToo() {
		val held = group(LIMB_LOOSE_WARP, mapOf(limbVertex(2) to 0.4f))
		val skin = bound(limbPuppet(SkinBinding(listOf(held))), bind(chain)).skin

		assertSame(held, skin.influenceOf(LIMB_LOOSE_WARP), "nothing says what it should give up")
		assertEquals(0.6f, skin.weight(LIMB_FIRST, limbVertex(2)), 1e-6f)
	}

	@Test
	fun aVertexADeformerCannotReachGoesToTheOthers() {
		val outOfReach = limbVertex(6)
		val art =
			limbToBind { deformerId ->
				limbPlaces(deformerId).also { places ->
					if (deformerId == LIMB_SECOND) {
						places.rests[outOfReach * 2] = Float.NaN
						places.rests[outOfReach * 2 + 1] = Float.NaN
					}
				}
			}
		val result = bound(limbPuppet(), bind(chain), art)

		assertEquals(0f, result.skin.weight(LIMB_SECOND, outOfReach))
		assertEquals(0f, result.skin.parentWeightAt(outOfReach), "what it would have had goes to the bones it can join")
		assertEquals(listOf(LIMB_SECOND), result.findings.outOfReach)

		val nowhere = bound(limbPuppet(), bind(chain), limbToBind { null })

		assertTrue(nowhere.skin.influences.isEmpty())
		assertEquals(listOf(LIMB_FIRST, LIMB_SECOND, LIMB_THIRD), nowhere.findings.outOfReach.sortedBy { deformerId -> middles[deformerId] })
	}

	@Test
	fun aGroupThatIsThereKeepsItsRestsAndOffsets() {
		val held = group(LIMB_FIRST, mapOf(limbVertex(0) to 0.5f, limbVertex(1) to 1f, limbVertex(12) to 1f), keyed = true)
		val skin = bound(limbPuppet(SkinBinding(listOf(held))), bind(chain), limbToBind(keyed = true)).skin
		val first = assertNotNull(skin.influenceOf(LIMB_FIRST))
		val keptMember = first.vertices.indexOf(limbVertex(1))
		val joinedMember = first.vertices.indexOf(limbVertex(2))

		assertEquals(-1, first.vertices.indexOf(limbVertex(12)), "a vertex the bone does not reach leaves")
		assertEquals(limbRest(LIMB_FIRST, limbVertex(1)).first() + 0.25f, first.restPositions[keptMember * 2], "a kept vertex rests where it did")
		assertEquals(limbRest(LIMB_FIRST, limbVertex(2)).first(), first.restPositions[joinedMember * 2])

		val lastKey = assertNotNull(first.offsetGrid).cells.last().form.positionDeltas

		assertEquals(7f + 100f + limbVertex(1), lastKey[keptMember * 2], "and has the offsets it had")
		assertEquals(limbDeformerNumber(LIMB_FIRST) + 100f + limbVertex(2), lastKey[joinedMember * 2], "while one that joined brings the drawable's, the keys being the same")
	}

	@Test
	fun aJoiningVertexBringsNoOffsetToOtherKeys() {
		val held = group(LIMB_FIRST, mapOf(limbVertex(1) to 1f), keyed = true)
		val otherKeys = limbToBind { deformerId -> BindPlaces(limbPlaces(deformerId).rests, limbOffsets(LIMB_VERTICES, 0f, floatArrayOf(-1f, 1f))) }
		val first = assertNotNull(bound(limbPuppet(SkinBinding(listOf(held))), bind(chain), otherKeys).skin.influenceOf(LIMB_FIRST))
		val offsets = assertNotNull(first.offsetGrid)

		assertContentEquals(floatArrayOf(0f, 1f), offsets.axes.single().keys)
		assertEquals(0f, offsets.cells.last().form.positionDeltas[first.vertices.indexOf(limbVertex(2)) * 2])

		val unkeyed = SkinBinding(listOf(group(LIMB_FIRST, mapOf(limbVertex(1) to 1f))))

		assertNull(assertNotNull(bound(limbPuppet(unkeyed), bind(chain), otherKeys).skin.influenceOf(LIMB_FIRST)).offsetGrid, "nor to a group with no keys and members of its own")

		val empty = SkinBinding(emptyList()).withGroup(LIMB_FIRST)

		assertContentEquals(floatArrayOf(-1f, 1f), assertNotNull(assertNotNull(bound(limbPuppet(empty), bind(chain), otherKeys).skin.influenceOf(LIMB_FIRST)).offsetGrid).axes.single().keys, "a group with no member takes the keys brought")
	}

	@Test
	fun smallWeightsAreTakenOffAndGoToTheOtherBones() {
		val puppet = limbPuppet()
		val pair = setOf(LIMB_FIRST, LIMB_SECOND)

		assertEquals(1f, bound(puppet, bind(pair), heatOf = { evenHeat(0.98f, 0.02f) }).skin.weight(LIMB_FIRST, 0), "under 0.025 a weight goes")
		assertNull(bound(puppet, bind(pair), heatOf = { evenHeat(0.98f, 0.02f) }).skin.influenceOf(LIMB_SECOND), "and a bone with none has no group")

		val eased = bound(puppet, bind(pair), heatOf = { evenHeat(0.96f, 0.04f) }).skin

		assertEquals(0.03f / 0.99f, eased.weight(LIMB_SECOND, 0), 1e-6f, "up to 0.05 it is less than it was")
		assertEquals(0f, eased.parentWeightAt(0))
		assertEquals(0.05f, bound(puppet, bind(pair), heatOf = { evenHeat(0.95f, 0.05f) }).skin.weight(LIMB_SECOND, 0), 1e-6f, "from there it stands")

		// The rest of the heat is a bone's the vertex cannot join.
		val faint = bound(puppet, bind(chain), limbToBind { deformerId -> limbPlaces(deformerId).takeIf { deformerId != LIMB_THIRD } }, heatOf = { evenHeat(0.012f, 0.008f, 0.98f) }).skin

		assertEquals(0.6f, faint.weight(LIMB_FIRST, 0), 1e-6f, "what is small is measured against what the vertex can take")
	}

	@Test
	fun aVertexNoBoneIsStrongOnGoesToTheStrongest() {
		val many = 41
		val bones = (0 until many).map { boneIndex -> DeformerId("bone$boneIndex") }
		val puppet = limbPuppet().let { model -> model.copy(deformers = model.deformers + bones.map { boneId -> (model.deformers.first() as Deformer.Rotation).copy(id = boneId) }) }
		val bind = BoneBind(bones.toSet(), BindMethod.Automatic, 2, { limbEnvelope(LIMB_FIRST) })
		val skin = bound(puppet, bind, heatOf = { evenHeat(*FloatArray(many) { boneIndex -> if (boneIndex == 7) 0.0249f else 0.0243f }) }).skin

		assertEquals(listOf(bones[7]), skin.influences.map { influence -> influence.deformerId })
		assertEquals(1f, skin.weight(bones[7], 0))
	}

	@Test
	fun aBoneThatGetsNoVertexGetsNoGroup() {
		val skin = bound(limbPuppet(), bind(chain + LIMB_FAR)).skin

		assertNull(skin.influenceOf(LIMB_FAR))

		val before = SkinBinding(listOf(group(LIMB_FAR, mapOf(0 to 1f))))
		val again = bound(limbPuppet(before), bind(chain + LIMB_FAR)).skin

		assertEquals(0, assertNotNull(again.influenceOf(LIMB_FAR)).memberCount, "a group it had already stays, empty")
	}

	@Test
	fun theLimitAndTheRuleComeLast() {
		val everyThird = floatArrayOf(0.5f, 0.3f, 0.2f)
		val limits = ArrayList<Int>()
		val rule =
			SkinShareRule { _, shareWeights, vertices, limit, _ ->
				limits.add(limit)
				assertEquals(LIMB_VERTEX_COUNT, vertices.size)
				// Moves vertex 0 to the third bone, to be seen in the result.
				shareWeights.shares.forEachIndexed { shareIndex, influence -> shareWeights.weights[shareIndex][0] = if (influence?.deformerId == LIMB_THIRD) 1f else Float.NaN }
			}
		val two = bound(limbPuppet(), bind(chain, rule = rule), limbToBind(keyed = true), heatOf = { evenHeat(*everyThird) }).skin

		assertEquals(0.625f, two.weight(LIMB_FIRST, 5), 1e-6f, "the two largest stay, scaled to the whole")
		assertEquals(0.375f, two.weight(LIMB_SECOND, 5), 1e-6f)
		assertEquals(1f, two.weight(LIMB_THIRD, 0), "and the rule has the last word")
		val third = assertNotNull(two.influenceOf(LIMB_THIRD))
		assertContentEquals(limbRest(LIMB_THIRD, 0).toFloatArray(), third.restPositions, "a vertex it has join rests where it is drawn")
		assertEquals(limbDeformerNumber(LIMB_THIRD) + 100f, assertNotNull(third.offsetGrid).cells.last().form.positionDeltas[0], "and brings the keyed shape")

		val three = bound(limbPuppet(), bind(chain, limit = 3, rule = rule), heatOf = { evenHeat(*everyThird) }).skin

		assertEquals(3, three.weightsAt(5).size)
		assertEquals(listOf(2, 3), limits)
	}

	@Test
	fun bindingAgainChangesNothing() {
		for (method in listOf(BindMethod.Automatic, BindMethod.Envelope, BindMethod.EmptyGroups)) {
			val once = bound(limbPuppet(), bind(chain, method)).skin

			assertSame(once, bound(limbPuppet(once), bind(chain, method)).skin, "$method")
		}
	}

	/** An envelope that holds no vertex gives its bone no group, and the skin is the one that was there. */
	@Test
	fun aBindThatReachesNoVertexLeavesTheSkinAsItWas() {
		val skin = bound(limbPuppet(), bind(chain)).skin

		assertSame(skin, bound(limbPuppet(skin), bind(setOf(LIMB_FAR), BindMethod.Envelope)).skin)
		assertSame(skin, bound(limbPuppet(skin), bind(chain + LIMB_FAR)).skin, "nor does a bone too far off beside those it is on")
	}

	@Test
	fun aDrawingOfAnotherMeshIsRefused() {
		assertNull(limbPuppet().boundSkinOf(bind(chain), BindDrawable(LIMB, FloatArray(8)) { null }, emptySet()))
	}

	/** Whatever a drawable's skin was, a bind leaves a sound one within the limit, with every locked group as it was. */
	@Test
	fun anySkinStaysSoundUnderAnyBind() {
		val everyDeformer = limbPuppet().deformers.map { deformer -> deformer.id }

		repeat(300) { round ->
			val random = Random(round)
			val parentId = listOf(LIMB_HEAD, LIMB_SECOND, LIMB_WARP, null).random(random)
			val grouped = everyDeformer.filter { deformerId -> deformerId != parentId && random.nextInt(3) == 0 }
			val weights = grouped.associateWith { HashMap<Int, Float>() }

			for (vertexIndex in LIMB_VERTICES) {
				val holders = grouped.filter { random.nextBoolean() }
				val given = holders.map { random.nextFloat() }
				val scale = if (random.nextBoolean()) given.sum() else given.sum() + 0.5f
				holders.forEachIndexed { holderIndex, deformerId -> weights.getValue(deformerId)[vertexIndex] = if (random.nextInt(6) == 0) 0f else given[holderIndex] / scale }
			}

			val before = SkinBinding(grouped.map { deformerId -> group(deformerId, weights.getValue(deformerId), keyed = random.nextBoolean()) })
			val locked = grouped.filter { random.nextInt(4) == 0 }.toSet()
			val limit = 1 + random.nextInt(3)
			val chosen = everyDeformer.filter { random.nextBoolean() }.toSet()
			val method = BindMethod.entries.random(random)
			val vertices = if (random.nextBoolean()) LIMB_VERTICES.filter { random.nextBoolean() }.toIntArray() else null
			val skin = bound(limbPuppet(before, parentId), bind(chosen, method, limit, parentTakesPart = random.nextBoolean()), limbToBind(keyed = random.nextBoolean(), vertices = vertices), locked).skin

			locked.forEach { deformerId -> assertSame(before.influenceOf(deformerId), skin.influenceOf(deformerId), "round $round, ${deformerId.raw}") }

			if (method != BindMethod.EmptyGroups && chosen.any { deformerId -> LIMB_BONES.containsKey(deformerId) && deformerId !in locked }) {
				val heldVertices = (locked + LIMB_LOOSE_WARP).flatMapTo(HashSet()) { deformerId -> skin.influenceOf(deformerId)?.vertices?.toList().orEmpty() }
				val over = skin.verticesOverInfluenceLimit(LIMB_VERTEX_COUNT, limit) - heldVertices

				assertEquals(emptyList(), over.filter { vertexIndex -> vertices == null || vertexIndex in vertices }, "round $round")
			}

			for (vertexIndex in LIMB_VERTICES.filter { vertexIndex -> vertices != null && vertexIndex !in vertices }) {
				assertEquals(before.weightsAt(vertexIndex), skin.weightsAt(vertexIndex), "round $round, vertex $vertexIndex is not one to weight")
			}
		}
	}
}