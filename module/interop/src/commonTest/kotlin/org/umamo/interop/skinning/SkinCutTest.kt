package org.umamo.interop.skinning

import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.rootFirst
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The cut of a skinned drawable into one share per deformer, on the rig's six-vertex strip held as one mesh in strip
 * order under the head bone: which share holds each vertex, which draws each triangle, the copies a triangle with no
 * share is given, and what is given up where the weights have no form in a Cubism file.
 */
class SkinCutTest {
	/** The strip's four triangles, as strip vertices: two above the middle edge v2 - v3 and two below it. */
	private val triangles = intArrayOf(0, 1, 2, 1, 3, 2, 2, 3, 4, 3, 5, 4)

	/**
	 * The strip as one drawable under the head bone, its base 300 along x from its canvas positions, with a skin.
	 *
	 * @param SkinInfluence influences The skin's influences.
	 * @return Drawable The skinned drawable.
	 */
	private fun strip(vararg influences: SkinInfluence): Drawable =
		rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, intArrayOf(0, 1, 2, 3, 4, 5), 300f, triangles, rigGrid(6, 7f)).copy(skin = SkinBinding(influences.toList()))

	/**
	 * An influence over the listed strip vertices, each resting [shift] along x from its canvas position.
	 *
	 * @param DeformerId deformerId The deformer.
	 * @param IntArray   vertices   The strip vertices held, ascending.
	 * @param FloatArray weights    One weight per vertex.
	 * @param Float      shift      How far along x the rest positions sit from the canvas positions.
	 * @return SkinInfluence The influence.
	 */
	private fun influence(deformerId: DeformerId, vertices: IntArray, weights: FloatArray, shift: Float): SkinInfluence =
		SkinInfluence(deformerId, vertices, weights, rigValues(rigShifted(shift), vertices), rigGrid(vertices.size, shift))

	/**
	 * A drawable's cut among the rig's bones.
	 *
	 * @param Drawable drawable The skinned drawable.
	 * @return SkinCut? The cut.
	 */
	private fun cutOf(drawable: Drawable): SkinCut? = skinCutOf(stripPuppet(), drawable)

	/** The rig's own chain as weights, with v2 and v3 shared between the two bones. */
	private val chained =
		arrayOf(
			influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 0.75f, 0.5f), 100f),
			influence(RIG_BONE_TIP, intArrayOf(2, 3, 4, 5), floatArrayOf(0.25f, 0.5f, 1f, 1f), 200f),
		)

	@Test
	fun aVertexIsHeldByEachDeformerItIsWeightedTo() {
		val cut = assertNotNull(cutOf(strip(*chained)))

		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), cut.shares.map { share -> share.deformerId })
		assertContentEquals(intArrayOf(0, 1, 2, 3), cut.shares[0].vertices)
		assertContentEquals(floatArrayOf(1f, 1f, 0.75f, 0.5f), cut.shares[0].weights)
		assertContentEquals(rigValues(rigShifted(100f), intArrayOf(0, 1, 2, 3)), cut.shares[0].restPositions)
		assertContentEquals(intArrayOf(2, 3, 4, 5), cut.shares[1].vertices)
		assertFalse(cut.shares.any { share -> share.isParent }, "no vertex leaves the parent weight")
		assertFalse(cut.isLimited)
	}

	/** A skin that lists the tip bone first is still cut root first, so the root bone's share is the one a tie goes to. */
	@Test
	fun theSharesAreListedRootFirst() {
		val cut = assertNotNull(cutOf(strip(*chained.reversedArray())))

		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), cut.shares.map { share -> share.deformerId })
		assertContentEquals(intArrayOf(0, 0, 1, 1), cut.triangleOwner)
	}

	/** Bones side by side keep the order they are given in, one above another stands first, and a reason given beside the bones is kept too. */
	@Test
	fun rootFirstKeepsTheGivenOrderWhereNothingDecides() {
		val base = stripPuppet()
		val beside = DeformerId("Beside")
		val puppet = base.copy(deformers = base.deformers + rigBone(beside, RIG_BONE_ROOT))

		/**
		 * The deformers root first.
		 *
		 * @param List<DeformerId?> deformers The deformers, as given.
		 * @return List<DeformerId?> The deformers in order.
		 */
		fun ordered(deformers: List<DeformerId?>): List<DeformerId?> = rootFirst(puppet, deformers, { deformerId -> deformerId })

		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), ordered(listOf(RIG_BONE_TIP, RIG_BONE_ROOT)))
		assertEquals(listOf<DeformerId?>(beside, RIG_BONE_TIP), ordered(listOf(beside, RIG_BONE_TIP)), "neither bone is above the other")
		assertEquals(listOf<DeformerId?>(RIG_BONE_TIP, beside), ordered(listOf(RIG_BONE_TIP, beside)))
		assertEquals(listOf<DeformerId?>(null, RIG_BONE_ROOT, RIG_BONE_END), ordered(listOf(null, RIG_BONE_END, RIG_BONE_ROOT)), "no deformer is under no bone, and keeps its place")

		val tipBeforeBeside = rootFirst(puppet, listOf<DeformerId?>(beside, RIG_BONE_TIP), { deformerId -> deformerId }) { before, after -> before == RIG_BONE_TIP && after == beside }
		val againstTheBones = rootFirst(puppet, listOf<DeformerId?>(RIG_BONE_TIP, RIG_BONE_ROOT), { deformerId -> deformerId }) { before, after -> before == RIG_BONE_TIP && after == RIG_BONE_ROOT }

		assertEquals(listOf<DeformerId?>(RIG_BONE_TIP, beside), tipBeforeBeside, "a reason beside the bones decides where they do not")
		assertEquals(listOf<DeformerId?>(RIG_BONE_TIP, RIG_BONE_ROOT), againstTheBones, "one that runs against the bones leaves the given order")
	}

	@Test
	fun aTriangleGoesToTheShareThatHoldsItsThreeCorners() {
		val cut = assertNotNull(cutOf(strip(*chained)))

		// The upper two have v0 or v1, which the root alone holds; the lower two have v4 or v5, the tip's alone.
		assertContentEquals(intArrayOf(0, 0, 1, 1), cut.triangleOwner)
	}

	@Test
	fun whatTheInfluencesLeaveIsTheParentsShareAndComesFirst() {
		val cut = assertNotNull(cutOf(strip(chained[0])))

		assertEquals(listOf(true, false), cut.shares.map { share -> share.isParent })
		assertEquals(listOf<DeformerId?>(RIG_HEAD, RIG_BONE_ROOT), cut.shares.map { share -> share.deformerId })
		// The parent keeps what the root bone does not take: a quarter of v2, half of v3, and v4 and v5 whole.
		assertContentEquals(intArrayOf(2, 3, 4, 5), cut.shares[0].vertices)
		assertContentEquals(floatArrayOf(0.25f, 0.5f, 1f, 1f), cut.shares[0].weights)
		// It reads the drawable's own base and keyforms.
		assertContentEquals(rigValues(rigShifted(300f), intArrayOf(2, 3, 4, 5)), cut.shares[0].restPositions)
		assertContentEquals(rigValues(rigGrid(6, 7f).cells[2].form.positionDeltas, intArrayOf(2, 3, 4, 5)), assertNotNull(cut.shares[0].offsetGrid).cells[2].form.positionDeltas)
		assertContentEquals(intArrayOf(1, 1, 0, 0), cut.triangleOwner)
		assertFalse(cut.isLimited)
	}

	/** No vertex is shared, so the two triangles across the middle have no share until a corner takes a copy. */
	@Test
	fun aTriangleNoShareHoldsTakesACopyAtNoWeight() {
		val cut =
			assertNotNull(
				cutOf(
					strip(
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(4, 5), floatArrayOf(1f, 1f), 200f),
					),
				),
			)

		// (v2, v3, v4) weighs most in the root, so v4 takes a copy there; (v3, v5, v4) then weighs most in the tip.
		assertContentEquals(intArrayOf(0, 1, 2, 3, 4), cut.shares[0].vertices)
		assertContentEquals(floatArrayOf(1f, 1f, 1f, 1f, 0f), cut.shares[0].weights)
		assertContentEquals(intArrayOf(3, 4, 5), cut.shares[1].vertices)
		assertContentEquals(floatArrayOf(0f, 1f, 1f), cut.shares[1].weights)
		assertContentEquals(intArrayOf(0, 0, 0, 1), cut.triangleOwner)
		assertFalse(cut.isLimited, "a copy at no weight moves nothing")
	}

	/** The tip's rest positions are its canvas positions moved 200 along x, and v3's copy is placed by the same map. */
	@Test
	fun aCopyRestsWhereItsShareWouldPutIt() {
		val cut =
			assertNotNull(
				cutOf(
					strip(
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 1f, 1f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(4, 5), floatArrayOf(1f, 1f), 200f),
					),
				),
			)

		assertContentEquals(rigValues(rigShifted(200f), intArrayOf(3, 4, 5)), cut.shares[1].restPositions)
		// Its keyed offset is none because the influence never keyed the vertex.
		assertContentEquals(floatArrayOf(0f, 0f), assertNotNull(cut.shares[1].offsetGrid).cells[2].form.positionDeltas.copyOfRange(0, 2))
	}

	@Test
	fun aVertexUnderThreeDeformersKeepsItsTwoLargestWeights() {
		val cut =
			assertNotNull(
				cutOf(
					strip(
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 0.5f, 0.5f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(2, 3, 4, 5), floatArrayOf(0.25f, 0.5f, 1f, 1f), 200f),
						influence(RIG_BONE_END, intArrayOf(2), floatArrayOf(0.25f), 250f),
					),
				),
			)

		assertTrue(cut.isLimited)
		// v2's quarter under the last bone goes, the earlier share winning the tie, and the rest is scaled to 1.
		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), cut.shares.map { share -> share.deformerId })
		assertEquals(0.5f / 0.75f, cut.shares[0].weights[2])
		assertEquals(1f - 0.5f / 0.75f, cut.shares[1].weights[0])
	}

	/**
	 * A triangle whose corners are each full of other deformers: one corner has to give a weight up for the copy.
	 * v0 is under the root and tip bones, v1 under the end bone and the head's twin, and v2 under the root alone, so
	 * the root weighs most and v1 has no room for it.
	 */
	@Test
	fun aTriangleWithNoRoomGivesAWeightUp() {
		val twin = DeformerId("Twin")
		val drawable =
			rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, intArrayOf(0, 1, 2), 300f, intArrayOf(0, 1, 2), null).copy(
				skin =
					SkinBinding(
						listOf(
							influence(RIG_BONE_ROOT, intArrayOf(0, 2), floatArrayOf(0.5f, 1f), 100f),
							influence(RIG_BONE_TIP, intArrayOf(0), floatArrayOf(0.5f), 200f),
							influence(RIG_BONE_END, intArrayOf(1), floatArrayOf(0.75f), 250f),
							influence(twin, intArrayOf(1), floatArrayOf(0.25f), 260f),
						),
					),
			)
		val cut = assertNotNull(cutOf(drawable))

		assertTrue(cut.isLimited)
		assertContentEquals(intArrayOf(0), cut.triangleOwner)
		// v1 keeps the end bone whole and takes its copy under the root at no weight; its twin's quarter is gone.
		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP, RIG_BONE_END), cut.shares.map { share -> share.deformerId })
		assertContentEquals(intArrayOf(0, 1, 2), cut.shares[0].vertices)
		assertContentEquals(floatArrayOf(0.5f, 0f, 1f), cut.shares[0].weights)
		assertContentEquals(floatArrayOf(1f), cut.shares[2].weights)
	}

	/** A deformer that holds a vertex at weight 0 carries nothing of it, so over the two it lets go and nothing is given up. */
	@Test
	fun aThirdDeformerAtNoWeightIsLetGoWithNothingGivenUp() {
		val third = 1f / 3f
		val cut =
			assertNotNull(
				cutOf(
					strip(
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, third, 0.5f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(2, 3, 4, 5), floatArrayOf(1f - third, 0.5f, 1f, 1f), 200f),
						influence(RIG_BONE_END, intArrayOf(2), floatArrayOf(0f), 250f),
					),
				),
			)

		assertFalse(cut.isLimited, "a weight of 0 is no weight given up")
		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), cut.shares.map { share -> share.deformerId })
		assertEquals(third, cut.shares[0].weights[2], "what is kept is not scaled")
		assertEquals(1f - third, cut.shares[1].weights[0])
	}

	/**
	 * The triangle of [aTriangleWithNoRoomGivesAWeightUp] with v1's smaller hold at weight 0: v1 lets go of it for its
	 * copy under the root, and the end bone still carries v1 whole, so nothing is given up.
	 */
	@Test
	fun aCornerWithNoRoomLetsGoOfAHoldAtNoWeight() {
		val twin = DeformerId("Twin")
		val drawable =
			rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, intArrayOf(0, 1, 2), 300f, intArrayOf(0, 1, 2), null).copy(
				skin =
					SkinBinding(
						listOf(
							influence(RIG_BONE_ROOT, intArrayOf(0, 2), floatArrayOf(0.5f, 1f), 100f),
							influence(RIG_BONE_TIP, intArrayOf(0), floatArrayOf(0.5f), 200f),
							influence(RIG_BONE_END, intArrayOf(1), floatArrayOf(1f), 250f),
							influence(twin, intArrayOf(1), floatArrayOf(0f), 260f),
						),
					),
			)
		val cut = assertNotNull(cutOf(drawable))

		assertFalse(cut.isLimited, "a weight of 0 is no weight given up")
		assertContentEquals(intArrayOf(0), cut.triangleOwner)
		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP, RIG_BONE_END), cut.shares.map { share -> share.deformerId })
		assertContentEquals(floatArrayOf(0.5f, 0f, 1f), cut.shares[0].weights)
		assertContentEquals(floatArrayOf(1f), cut.shares[2].weights)
	}

	@Test
	fun aSkinThatHoldsNoVertexIsNoCut() {
		assertNull(cutOf(strip()))
		assertNull(cutOf(strip(SkinInfluence(RIG_BONE_ROOT, IntArray(0), FloatArray(0), FloatArray(0)))))
		assertNull(cutOf(strip(*chained).copy(skin = null)))
	}

	/** A vertex an influence holds at no weight is still held: the deformer places a copy of it. */
	@Test
	fun aMemberAtNoWeightIsStillHeld() {
		val cut =
			assertNotNull(
				cutOf(
					strip(
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3, 4), floatArrayOf(1f, 1f, 0.75f, 0.5f, 0f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(2, 3, 4, 5), floatArrayOf(0.25f, 0.5f, 1f, 1f), 200f),
					),
				),
			)

		assertContentEquals(intArrayOf(0, 1, 2, 3, 4), cut.shares[0].vertices)
		assertFalse(cut.shares.any { share -> share.isParent }, "v4 leaves the parent nothing")
	}

	/**
	 * A share every corner has room for takes the triangle though another weighs more: v0 is full of the root and
	 * tip bones, so the end bone, which holds v1 and v2 whole, has no room at v0, and the root has room at both.
	 */
	@Test
	fun aShareWithRoomIsTakenBeforeAHeavierOneWithNone() {
		val drawable =
			rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, intArrayOf(0, 1, 2), 300f, intArrayOf(0, 1, 2), null).copy(
				skin =
					SkinBinding(
						listOf(
							influence(RIG_BONE_ROOT, intArrayOf(0), floatArrayOf(0.5f), 100f),
							influence(RIG_BONE_TIP, intArrayOf(0), floatArrayOf(0.5f), 200f),
							influence(RIG_BONE_END, intArrayOf(1, 2), floatArrayOf(1f, 1f), 250f),
						),
					),
			)
		val cut = assertNotNull(cutOf(drawable))

		assertFalse(cut.isLimited, "nothing had to be given up")
		assertContentEquals(intArrayOf(0), cut.triangleOwner)
		assertContentEquals(floatArrayOf(0.5f, 0f, 0f), cut.shares[0].weights)
		assertContentEquals(floatArrayOf(1f, 1f), cut.shares[2].weights)
	}

	/**
	 * A copy's rest position follows the map its share's nearest members fix, turn and scale included: the root's
	 * members rest at twice their canvas position plus (5, 7), and so does the copy of v4 it is given.
	 */
	@Test
	fun aCopyIsPlacedByTheMapItsSharesNearestMembersFix() {
		val members = intArrayOf(0, 1, 2, 3)
		val scaled = FloatArray(8) { componentIndex -> 2f * RIG_CANVAS[members[componentIndex / 2] * 2 + componentIndex % 2] + if (componentIndex % 2 == 0) 5f else 7f }
		val cut =
			assertNotNull(
				cutOf(
					strip(
						SkinInfluence(RIG_BONE_ROOT, members, floatArrayOf(1f, 1f, 1f, 1f), scaled),
						influence(RIG_BONE_TIP, intArrayOf(4, 5), floatArrayOf(1f, 1f), 200f),
					),
				),
			)

		assertContentEquals(intArrayOf(0, 1, 2, 3, 4), cut.shares[0].vertices)
		assertContentEquals(floatArrayOf(2f * RIG_CANVAS[8] + 5f, 2f * RIG_CANVAS[9] + 7f), cut.shares[0].restPositions.copyOfRange(8, 10))
	}

	/** Two weights the model takes to sum to 1, since what they leave is too little for the parent to keep, are written to sum to 1. */
	@Test
	fun weightsTheModelTakesToSumToOneAreWrittenToSumToOne() {
		val cut =
			assertNotNull(
				cutOf(
					strip(
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3), floatArrayOf(1f, 1f, 0.3333334f, 0.5f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(2, 3, 4, 5), floatArrayOf(0.6666663f, 0.5f, 0.999995f, 1f), 200f),
					),
				),
			)
		val (root, tip) = cut.shares

		assertFalse(cut.shares.any { share -> share.isParent }, "the parent keeps none of any vertex")
		assertTrue(abs(0.3333334f + 0.6666663f - 1f) > WEIGHT_SUM_SLACK, "as given, the pair is further from 1 than a reader lets one be")
		assertTrue(abs(root.weights[2] + tip.weights[0] - 1f) <= WEIGHT_SUM_SLACK, "v2's two weights sum to 1: ${root.weights[2]} + ${tip.weights[0]}")
		assertEquals(1f / 3f, root.weights[2], 1e-6f)
		assertEquals(1f, tip.weights[2], "v4 is the tip's alone, and whole")
		assertContentEquals(floatArrayOf(0.5f, 0.5f), floatArrayOf(root.weights[3], tip.weights[1]), "a pair that sums to 1 is left as it is")
		assertFalse(cut.isLimited, "nothing is given up")
	}

	/** One bone carries the whole mesh, so its share has no other to be glued to: the parent takes the first triangle's corners at no weight. */
	@Test
	fun aShareThatStandsAloneIsJoinedToTheParent() {
		val cut = assertNotNull(cutOf(strip(influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2, 3, 4, 5), FloatArray(6) { 1f }, 100f))))

		assertEquals(listOf(true, false), cut.shares.map { share -> share.isParent })
		assertContentEquals(intArrayOf(0, 1, 2), cut.shares[0].vertices)
		assertContentEquals(floatArrayOf(0f, 0f, 0f), cut.shares[0].weights)
		assertContentEquals(rigValues(rigShifted(300f), intArrayOf(0, 1, 2)), cut.shares[0].restPositions, "on the drawable's own base")
		assertContentEquals(intArrayOf(1, 1, 1, 1), cut.triangleOwner, "the bone's share still draws every triangle")
		assertFalse(cut.isLimited)
	}

	/**
	 * The strip's vertices as two triangles that share no vertex.
	 *
	 * @param DeformerId    parent     The drawable's parent.
	 * @param SkinInfluence influences The skin's influences.
	 * @return Drawable The skinned drawable.
	 */
	private fun islands(parent: DeformerId, vararg influences: SkinInfluence): Drawable =
		rigMesh(RIG_ORIGINAL, "Strip", parent, intArrayOf(0, 1, 2, 3, 4, 5), 300f, intArrayOf(0, 1, 2, 3, 5, 4), rigGrid(6, 7f)).copy(skin = SkinBinding(influences.toList()))

	/** Two bones each carry an island whole, so their shares hold no vertex in common until the one further from the root takes a copy. */
	@Test
	fun sharesWithNoVertexInCommonAreJoinedByACopyAtNoWeight() {
		val cut =
			assertNotNull(
				cutOf(
					islands(
						RIG_HEAD,
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2), floatArrayOf(1f, 1f, 1f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(3, 4, 5), floatArrayOf(1f, 1f, 1f), 200f),
					),
				),
			)

		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), cut.shares.map { share -> share.deformerId })
		assertContentEquals(intArrayOf(0, 1, 2), cut.shares[0].vertices)
		assertContentEquals(intArrayOf(0, 3, 4, 5), cut.shares[1].vertices, "the tip takes a copy of the root's first vertex")
		assertContentEquals(floatArrayOf(0f, 1f, 1f, 1f), cut.shares[1].weights)
		assertContentEquals(intArrayOf(0, 1), cut.triangleOwner, "and draws no more than it did")
		assertFalse(cut.isLimited)
	}

	/** Where the parent is one of two shares with no vertex in common, it is the parent that takes the copy. */
	@Test
	fun theParentTakesTheCopyThatJoinsItToAShare() {
		val cut = assertNotNull(cutOf(islands(RIG_HEAD, influence(RIG_BONE_TIP, intArrayOf(3, 4, 5), floatArrayOf(1f, 1f, 1f), 200f))))

		assertEquals(listOf(true, false), cut.shares.map { share -> share.isParent })
		assertContentEquals(intArrayOf(0, 1, 2, 3), cut.shares[0].vertices)
		assertContentEquals(floatArrayOf(1f, 1f, 1f, 0f), cut.shares[0].weights)
		assertContentEquals(intArrayOf(3, 4, 5), cut.shares[1].vertices, "the bone's share is as its influence has it")

		// Under the tip bone, the parent's share stands after the root bone's, and it is still the parent that takes the copy.
		val below = assertNotNull(cutOf(islands(RIG_BONE_TIP, influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2), floatArrayOf(1f, 1f, 1f), 100f))))

		assertEquals(listOf(false, true), below.shares.map { share -> share.isParent })
		assertContentEquals(intArrayOf(0, 1, 2), below.shares[0].vertices)
		assertContentEquals(intArrayOf(0, 3, 4, 5), below.shares[1].vertices)
		assertContentEquals(floatArrayOf(0f, 1f, 1f, 1f), below.shares[1].weights)
	}

	/** The parent takes the copy even where another share of its group stands before it: the tip bone and the parent carry one island between them. */
	@Test
	fun theParentTakesTheCopyFromBehindAnotherShareOfItsGroup() {
		val cut =
			assertNotNull(
				cutOf(
					islands(
						RIG_BONE_END,
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2), floatArrayOf(1f, 1f, 1f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(3, 4, 5), floatArrayOf(0.5f, 0.5f, 0.5f), 200f),
					),
				),
			)

		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP, RIG_BONE_END), cut.shares.map { share -> share.deformerId })
		assertContentEquals(intArrayOf(3, 4, 5), cut.shares[1].vertices, "the tip's share is as its influence has it")
		assertContentEquals(intArrayOf(0, 3, 4, 5), cut.shares[2].vertices)
		assertContentEquals(floatArrayOf(0f, 0.5f, 0.5f, 0.5f), cut.shares[2].weights)
	}

	/** A copy is taken of a vertex one share holds, since a vertex two already hold has no room for a third. */
	@Test
	fun theCopyThatJoinsSharesIsOfAVertexWithRoom() {
		val cut =
			assertNotNull(
				cutOf(
					islands(
						RIG_HEAD,
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2), floatArrayOf(0.5f, 1f, 1f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(0), floatArrayOf(0.5f), 200f),
						influence(RIG_BONE_END, intArrayOf(3, 4, 5), floatArrayOf(1f, 1f, 1f), 400f),
					),
				),
			)

		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP, RIG_BONE_END), cut.shares.map { share -> share.deformerId })
		assertContentEquals(intArrayOf(1, 3, 4, 5), cut.shares[2].vertices, "v0 is the root's and the tip's already, so the copy is of v1")
		assertFalse(cut.isLimited)
	}

	/** Two bones blend one island throughout, so it has no vertex the parent could take a copy of, and a bone takes one of the parent's. */
	@Test
	fun aBoneTakesTheCopyWhereTheParentHasNoneToTake() {
		val cut =
			assertNotNull(
				cutOf(
					islands(
						RIG_HEAD,
						influence(RIG_BONE_ROOT, intArrayOf(3, 4, 5), floatArrayOf(0.5f, 0.5f, 0.5f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(3, 4, 5), floatArrayOf(0.5f, 0.5f, 0.5f), 200f),
					),
				),
			)

		assertEquals(listOf<DeformerId?>(RIG_HEAD, RIG_BONE_ROOT, RIG_BONE_TIP), cut.shares.map { share -> share.deformerId })
		assertContentEquals(intArrayOf(0, 1, 2), cut.shares[0].vertices, "the parent's share is what the bones leave it")
		assertContentEquals(intArrayOf(0, 3, 4, 5), cut.shares[1].vertices)
		assertContentEquals(floatArrayOf(0f, 0.5f, 0.5f, 0.5f), cut.shares[1].weights)
		assertContentEquals(intArrayOf(3, 4, 5), cut.shares[2].vertices, "one copy joins both bones")
		assertFalse(cut.isLimited)
	}

	/** Every vertex of both islands is in two shares, so a copy has no room and the islands' shares keep all their weight apart. */
	@Test
	fun sharesWithNoRoomForACopyStayApart() {
		val cut =
			assertNotNull(
				cutOf(
					islands(
						RIG_HEAD,
						influence(RIG_BONE_ROOT, intArrayOf(0, 1, 2), floatArrayOf(0.25f, 0.5f, 0.75f), 100f),
						influence(RIG_BONE_TIP, intArrayOf(0, 1, 2), floatArrayOf(0.75f, 0.5f, 0.25f), 200f),
						influence(RIG_BONE_END, intArrayOf(3, 4, 5), floatArrayOf(0.5f, 0.5f, 0.5f), 400f),
					),
				),
			)

		assertEquals(listOf<DeformerId?>(RIG_HEAD, RIG_BONE_ROOT, RIG_BONE_TIP, RIG_BONE_END), cut.shares.map { share -> share.deformerId })
		assertEquals(listOf(listOf(3, 4, 5), listOf(0, 1, 2), listOf(0, 1, 2), listOf(3, 4, 5)), cut.shares.map { share -> share.vertices.toList() })
		assertContentEquals(floatArrayOf(0.25f, 0.5f, 0.75f), cut.shares[1].weights)
		assertFalse(cut.isLimited)
	}

	/**
	 * A blend shape moves what the parent places, so the parent's share holds it whole.  One that also fades the
	 * drawable has to fade every piece of it, so a bone's share holds that one too, as what it shows, over the
	 * positions the bone's own keys rest its vertices at, where the shape moves nothing.  A shape that only moves is
	 * not a bone's to hold.
	 */
	@Test
	fun aBlendShapeThatChangesHowTheDrawableIsSeenGoesToEveryShare() {
		val moves = BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12) { 1f }, drawOrder = 420f, opacity = 0.5f)))
		val fades = BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12) { component -> component.toFloat() }, drawOrder = 420f, opacity = 0f)))
		val cut = assertNotNull(cutOf(strip(chained[0]).copy(blendShapes = listOf(moves, fades))))
		val (parent, root) = cut.shares

		assertEquals(listOf(true, false), cut.shares.map { share -> share.isParent })
		assertEquals(2, parent.blendShapes.size, "the parent's share holds both")
		assertContentEquals(rigValues(FloatArray(12) { component -> component.toFloat() }, intArrayOf(2, 3, 4, 5)), assertNotNull(parent.blendShapes[1].forms[1]).positionDeltas, "over its own vertices")

		val seen = assertNotNull(root.blendShapes.single().forms[1])

		assertEquals(0f, seen.opacity, "the bone's share holds the one that fades")
		assertEquals(420f, seen.drawOrder)
		assertNull(root.blendShapes.single().forms[0], "keyed as the drawable's is")
		// The root bone's keys rest its four vertices at their middle key, where the rig's parameter is by default.
		assertContentEquals(assertNotNull(root.offsetGrid).cells[1].form.positionDeltas, seen.positionDeltas, "over the positions its keys rest its vertices at")
		assertTrue(seen.positionDeltas.any { delta -> delta != 0f }, "which are not its base")
	}

	/** A drawable shown at rest as a key of its own shows it, not as its statics say, measures a shape from that key. */
	@Test
	fun aShapeIsSeenAgainstWhatTheDrawableShowsAtTheDefaultPose() {
		val keyed = ChannelGrids(mapOf(FormChannel.OPACITY to KeyformGrid(listOf(KeyformAxis(RIG_PARAMETER, floatArrayOf(-1f, 0f, 1f))), listOf(1f, 0.25f, 1f).mapIndexed { keyIndex, opacity -> KeyformCell(intArrayOf(keyIndex), ChannelValue.Scalar(opacity)) })))
		val atRest = BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12), drawOrder = 420f, opacity = 0.25f)))
		val asStatic = BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12), drawOrder = 420f, opacity = 0.5f)))
		val cut = assertNotNull(cutOf(strip(*chained).copy(channelGrids = keyed, blendShapes = listOf(atRest, asStatic))))

		// The key at the default pose shows the strip at a quarter, so the shape at a quarter changes nothing and the one at its static half does.
		assertEquals(listOf(listOf(0.5f), listOf(0.5f)), cut.shares.map { share -> share.blendShapes.map { binding -> assertNotNull(binding.forms[1]).opacity } })
	}
}