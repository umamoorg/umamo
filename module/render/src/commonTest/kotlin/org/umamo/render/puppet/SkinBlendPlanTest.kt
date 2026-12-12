package org.umamo.render.puppet

import org.umamo.runtime.model.DeformerId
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
 * Pins [planSkinBlend]: where a skinned mesh's positions under each deformer sit in its block of the influence
 * store, and what each vertex sums.  `SkinResidencyTest` pins the device calls made from a plan and
 * `GpuSkinValidationTest` the pixels; these enumerate the plan itself and run anywhere.
 */
class SkinBlendPlanTest {
	private val boneA = DeformerId("A")
	private val boneB = DeformerId("B")

	/** With no weight left to the parent, the block is the influences' members end to end, and each vertex sums its own. */
	@Test
	fun aMeshItsBonesCarryWholeHasNoParentRegion() {
		val binding =
			SkinBinding(
				listOf(
					SkinInfluence(boneA, intArrayOf(0, 1, 2), floatArrayOf(1f, 0.75f, 0.25f), FloatArray(6)),
					SkinInfluence(boneB, intArrayOf(1, 2, 3), floatArrayOf(0.25f, 0.75f, 1f), FloatArray(6)),
				),
			)

		val plan = assertNotNull(planSkinBlend(binding, 4))

		assertFalse(plan.hasParentRegion)
		assertContentEquals(intArrayOf(0, 3), plan.influenceOffsets)
		assertEquals(6, plan.blockSize)
		assertContentEquals(intArrayOf(0, 0, 0, 0, 1, 3, 0, 0, 2, 4, 0, 0, 5, 0, 0, 0), plan.attributes.sourceIndex, "influence A's members sit at 0..2 and B's at 3..5")
		assertContentEquals(floatArrayOf(1f, 0f, 0f, 0f, 0.75f, 0.25f, 0f, 0f, 0.25f, 0.75f, 0f, 0f, 1f, 0f, 0f, 0f), plan.attributes.sourceWeight, "an unused slot has weight 0")
	}

	/** Where the parent keeps weight, its region of every vertex comes first, and it is each such vertex's first slot. */
	@Test
	fun theParentsRegionComesFirstWhereItKeepsWeight() {
		val binding = SkinBinding(listOf(SkinInfluence(boneA, intArrayOf(1, 3), floatArrayOf(0.25f, 1f), FloatArray(4))))

		val plan = assertNotNull(planSkinBlend(binding, 4))

		assertTrue(plan.hasParentRegion)
		assertContentEquals(intArrayOf(4), plan.influenceOffsets, "the influence follows the parent's four vertices")
		assertEquals(6, plan.blockSize)
		assertContentEquals(intArrayOf(0, 0, 0, 0, 1, 4, 0, 0, 2, 0, 0, 0, 5, 0, 0, 0), plan.attributes.sourceIndex, "vertex 3 leaves the parent nothing, so its one slot is the influence")
		assertContentEquals(floatArrayOf(1f, 0f, 0f, 0f, 0.75f, 0.25f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f), plan.attributes.sourceWeight)
	}

	/** An influence with no members takes no region, and a member at weight 0 or outside the mesh takes no slot. */
	@Test
	fun whatWeighsNothingTakesNoRoom() {
		val binding =
			SkinBinding(
				listOf(
					SkinInfluence(boneA, IntArray(0), FloatArray(0), FloatArray(0)),
					SkinInfluence(boneB, intArrayOf(0, 1, 7), floatArrayOf(1f, 0f, 1f), FloatArray(6)),
				),
			)

		val plan = assertNotNull(planSkinBlend(binding, 2))

		assertContentEquals(intArrayOf(-1, 2), plan.influenceOffsets, "the memberless influence has no region, and B follows the parent's two vertices")
		assertEquals(5, plan.blockSize, "the parent's two vertices and B's three members, the stray one included")
		assertContentEquals(intArrayOf(2, 0, 0, 0, 1, 0, 0, 0), plan.attributes.sourceIndex, "vertex 1's member weighs 0, so the parent alone places it")
		assertContentEquals(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f), plan.attributes.sourceWeight)
	}

	/** Four deformers on a vertex fit, the parent counted as one; a fifth does not, and the mesh has no plan. */
	@Test
	fun aVertexSumsAtMostFourDeformers() {
		/**
		 * A one-vertex skin over [boneCount] bones, each taking [weight] of the vertex.
		 *
		 * @param Int boneCount The bones.
		 * @param Float weight Each bone's weight.
		 * @return SkinBinding The binding.
		 */
		fun crowded(boneCount: Int, weight: Float): SkinBinding = SkinBinding(List(boneCount) { boneIndex -> SkinInfluence(DeformerId("B$boneIndex"), intArrayOf(0), floatArrayOf(weight), FloatArray(2)) })

		assertNotNull(planSkinBlend(crowded(4, 0.25f), 1), "four bones and no parent weight")
		assertNull(planSkinBlend(crowded(5, 0.2f), 1), "five bones")
		assertNotNull(planSkinBlend(crowded(3, 0.25f), 1), "the parent and three bones")
		assertNull(planSkinBlend(crowded(4, 0.2f), 1), "the parent and four bones")
		assertContentEquals(floatArrayOf(0.25f, 0.25f, 0.25f, 0.25f), assertNotNull(planSkinBlend(crowded(3, 0.25f), 1)).attributes.sourceWeight, "the parent's quarter first")
	}
}