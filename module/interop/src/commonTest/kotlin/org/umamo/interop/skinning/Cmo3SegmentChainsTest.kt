package org.umamo.interop.skinning

import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A surveyed CMO3 chain handed to the lift ([segmentChainsOf]): it carries the puppet's own glue, what the checks
 * found against it, and its hidden original only when that one holds exactly its segments' vertices.
 */
class Cmo3SegmentChainsTest {
	/** A chain the checks pass carries the puppet's glue and its original's numbering, and lifts as that original. */
	@Test
	fun aCheckedChainCarriesItsGlueAndItsExactOriginal() {
		val puppet = stripPuppet()
		val chain = segmentChainsOf(stripSurvey(puppet), puppet).single()
		val original = assertNotNull(chain.original)

		assertEquals(emptyList(), chain.violations.map { violation -> violation.description })
		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), chain.segmentIds)
		assertSame(puppet.glues.single(), chain.glues.single(), "the glue is the puppet's own, its pairs already vertex indices")
		assertEquals(RIG_ORIGINAL, original.drawableId)
		assertContentEquals(originalVerticesOf(RIG_ROOT_VERTICES), original.vertexInOriginal[0], "matched by UID, not by position in the list")
		assertContentEquals(originalVerticesOf(RIG_TIP_VERTICES), original.vertexInOriginal[1])
		assertEquals(RIG_ORIGINAL, liftSkinningChains(puppet, listOf(chain)).lifted.single().originalId)
	}

	/** An original that lacks a vertex its segments hold is not handed to the lift, so the chain takes its root segment. */
	@Test
	fun anOriginalOutOfStepWithItsSegmentsIsNotHandedOver() {
		val shortVertices = intArrayOf(5, 4, 3, 2, 1)
		val puppet = stripPuppet().withDrawable(RIG_ORIGINAL) { rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, shortVertices, 300f, intArrayOf(1, 3, 2), null).copy(isVisible = false) }
		val chain = segmentChainsOf(stripSurvey(puppet, originalVertices = shortVertices), puppet).single()

		assertEquals(emptyList(), chain.violations.map { violation -> violation.description })
		assertNull(chain.original)
		assertEquals(RIG_SEGMENT_ROOT, liftSkinningChains(puppet, listOf(chain)).lifted.single().drawableId)
	}

	/** What the checks find against a chain rides with it, and the lift then leaves the chain as it is. */
	@Test
	fun whatTheChecksFindRefusesTheChain() {
		val puppet = stripPuppet()
		// 0.3 and its complement are not multiples of 1/24.
		val chain = segmentChainsOf(stripSurvey(puppet, weightsA = floatArrayOf(0.3f, 0.5f)), puppet).single()
		val lift = liftSkinningChains(puppet, listOf(chain))

		assertTrue(chain.violations.any { violation -> violation is ChainViolation.WeightOffGrid }, "the off-grid weight is found: ${chain.violations.map { violation -> violation.description }}")
		assertSame(puppet, lift.puppet)
		assertEquals(chain.violations, lift.refused.single().violations)
	}

	/** A chain whose glue the puppet does not hold exactly once between its two segments is refused by name. */
	@Test
	fun aGlueThePuppetDoesNotHoldOnceIsNamed() {
		val base = stripPuppet()
		val twin = Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(0, 2, 0.5f, 0.5f)))

		for (puppet in listOf(base.copy(glues = emptyList()), base.copy(glues = base.glues + twin))) {
			val chain = segmentChainsOf(stripSurvey(puppet), puppet).single()

			assertEquals(listOf<ChainViolation>(ChainViolation.GlueNotBetweenNeighbors(0)), chain.violations, "${puppet.glues.size} glues between the segments")
			assertSame(puppet, liftSkinningChains(puppet, listOf(chain)).puppet)
		}
	}

	/** Segments that sample different art are found: one drawable samples one piece of it. */
	@Test
	fun segmentsOnDifferentArtAreFound() {
		val base = stripPuppet()
		val cases =
			mapOf(
				"tile" to base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(atlasTileId = AtlasTileId("other-art")) },
				"page" to base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(texturePage = 2) },
				"shared binding" to base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(textureSourceId = RIG_OTHER) },
			)

		for ((label, puppet) in cases) {
			assertEquals(listOf<ChainViolation>(ChainViolation.SegmentsDisagree(RIG_SEGMENT_TIP, "art")), segmentChainsOf(stripSurvey(puppet), puppet).single().violations, "another $label")
		}
	}

	/** A part composite masked by one segment and not the other is found, as a drawable masked that way is. */
	@Test
	fun aCompositeMaskedByOnlySomeOfTheSegmentsIsFound() {
		val masked = stripPuppet().withPart(RIG_PART) { part -> part.copy(composite = part.composite.copy(maskedBy = listOf(RIG_SEGMENT_TIP))) }
		val byAll = stripPuppet().withPart(RIG_PART) { part -> part.copy(composite = part.composite.copy(maskedBy = listOf(RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT))) }

		assertEquals(listOf<ChainViolation>(ChainViolation.CompositeMaskedByPartOfChain(RIG_PART)), segmentChainsOf(stripSurvey(masked), masked).single().violations)
		assertEquals(emptyList(), segmentChainsOf(stripSurvey(byAll), byAll).single().violations)
	}
}