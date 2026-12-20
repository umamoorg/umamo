package org.umamo.interop.skinning

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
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

	/** The rig's own chain as weights: v2 and v3 shared between the two bones. */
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
		// Its keyed offset is none: the influence never keyed the vertex.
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
}