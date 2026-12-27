package org.umamo.interop.skinning

import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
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
		val chain = segmentChainsOf(stripSurvey(puppet, weightsA = floatArrayOf(0.3f, 0.5f), weightsB = floatArrayOf(0.6f, 0.5f)), puppet).single()
		val lift = liftSkinningChains(puppet, listOf(chain))

		assertEquals(listOf<ChainViolation>(ChainViolation.WeightsDoNotSumToOne(0, rigUid(2), 0.3f + 0.6f)), chain.violations, "the pair that welds its two copies to different places is found")
		assertSame(puppet, lift.puppet)
		assertEquals(chain.violations, lift.refused.single().violations)
	}

	/** A pair's weights need only sum to 1: an export writes whatever weights a skin holds, off the editor's 1/24 steps too. */
	@Test
	fun weightsOffTheEditorsGridAreTaken() {
		val base = stripPuppet()
		val puppet = base.copy(glues = listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 0.3f, 0.7f), GluePair(3, 0, 0.5f, 0.5f)))))
		val chain = segmentChainsOf(stripSurvey(puppet, weightsA = floatArrayOf(0.3f, 0.5f)), puppet).single()
		val skin = assertNotNull(liftSkinningChains(puppet, listOf(chain)).puppet.drawable(RIG_ORIGINAL).skin)

		assertEquals(emptyList(), chain.violations.map { violation -> violation.description })
		// The original numbers the strip in reverse: the root's members are v3, v2, v1, v0 and the tip's v5, v4, v3, v2.
		assertContentEquals(floatArrayOf(0.5f, 0.7f, 1f, 1f), skin.influences[0].weights)
		assertContentEquals(floatArrayOf(1f, 1f, 0.5f, 0.3f), skin.influences[1].weights)
	}

	/** A glue naming a vertex one of its segments does not hold refuses the chain, with segments keyed alike too. */
	@Test
	fun aGluedVertexASegmentLacksRefusesTheChain() {
		// Both segments are keyed on the same axis, so the checks set their keyed copies of each glued vertex side by side.
		val puppet = stripPuppet().withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(geometryGrid = rigGrid(4, 1f)) }
		val survey = stripSurvey(puppet)
		val surveyed = survey.chains.single()
		// The root segment holds v0, and the tip holds v4; neither holds the other's.
		val uids = intArrayOf(rigUid(2), rigUid(3), rigUid(0), rigUid(4))
		val glue = GraphGlue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, uids, uids, FloatArray(4) { 0.5f }, FloatArray(4) { 0.5f }, GlueIntensity.StaticOne)
		val chainWithGlue = SkinningChain(surveyed.segments, listOf(glue), surveyed.original, surveyed.originalNamedByPart, surveyed.originalMatchedByUid, surveyed.skinningPartIdStr)
		val chain = segmentChainsOf(SkinningSurvey(survey.meshes, listOf(glue), listOf(chainWithGlue), emptyList()), puppet).single()

		assertEquals(setOf<ChainViolation>(ChainViolation.GluedVertexNotShared(0, rigUid(0)), ChainViolation.GluedVertexNotShared(0, rigUid(4))), chain.violations.toSet())
		assertSame(puppet, liftSkinningChains(puppet, listOf(chain)).puppet)
		assertEquals(6, checkChain(chainWithGlue, survey, puppet).comparableDeltaSamples, "the two vertices both segments hold are still compared at each of the three keys")
	}

	/** A segment, or a hidden original, with fewer UIDs than its triangles have vertices is a finding, not a failed read. */
	@Test
	fun aMeshShortOfUidsRefusesTheChain() {
		val puppet = stripPuppet()
		val survey = stripSurvey(puppet)
		val surveyed = survey.chains.single()
		val shortTip = shortOfUids(surveyed.segments[1])
		val shortSegment = SkinningChain(listOf(surveyed.segments[0], shortTip), surveyed.glues, surveyed.original, surveyed.originalNamedByPart, surveyed.originalMatchedByUid, surveyed.skinningPartIdStr)
		val refused = segmentChainsOf(SkinningSurvey(survey.meshes, survey.glues, listOf(shortSegment), emptyList()), puppet).single()

		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentImportMismatch(RIG_SEGMENT_TIP, "imports 4 vertices against 3 UIDs")), refused.violations)
		assertSame(puppet, liftSkinningChains(puppet, listOf(refused)).puppet)

		val shortOriginal = SkinningChain(surveyed.segments, surveyed.glues, shortOfUids(assertNotNull(surveyed.original)), surveyed.originalNamedByPart, surveyed.originalMatchedByUid, surveyed.skinningPartIdStr)
		val taken = segmentChainsOf(SkinningSurvey(survey.meshes, survey.glues, listOf(shortOriginal), emptyList()), puppet).single()

		assertEquals(emptyList(), taken.violations.map { violation -> violation.description })
		assertNull(taken.original, "the segments merge without it")
	}

	/** Three segments, two of them welded to the first, are one chain: the glues need not run along one path. */
	@Test
	fun aSegmentWeldedToTwoOthersIsOneChain() {
		val base = stripPuppet()
		val branch = DrawableId("Strip2")
		val branchBone = DeformerId("Branch")
		// The branch holds v0 and v1, the root's first two vertices, under a bone beside the tip's.
		val branchSegment = rigMesh(branch, "Strip[2]", branchBone, intArrayOf(0, 1), 400f, IntArray(0), null)
		val toBranch = Glue(RIG_SEGMENT_ROOT, branch, listOf(GluePair(0, 0, 0.25f, 0.75f), GluePair(1, 1, 0.5f, 0.5f)))
		val puppet =
			base
				.copy(drawables = base.drawables + branchSegment, glues = base.glues + toBranch, deformers = base.deformers + rigBone(branchBone, RIG_BONE_ROOT))
				.withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(branch)) }
				.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = other.maskedBy + branch) }
		val survey = stripSurvey(puppet)
		val branchUids = intArrayOf(rigUid(0), rigUid(1))
		val graphBranch = rigGraphMesh(puppet, branch, intArrayOf(0, 1))
		val graphGlue = GraphGlue(RIG_SEGMENT_ROOT, branch, branchUids, branchUids, floatArrayOf(0.25f, 0.5f), floatArrayOf(0.75f, 0.5f), GlueIntensity.StaticOne)
		val surveyed = survey.chains.single()
		// The original holds v0 and v1 already, so it still holds exactly what the three segments do.
		val forked = SkinningChain(surveyed.segments + graphBranch, surveyed.glues + graphGlue, surveyed.original, surveyed.originalNamedByPart, surveyed.originalMatchedByUid, surveyed.skinningPartIdStr)
		val chain = segmentChainsOf(SkinningSurvey(survey.meshes + (branch to graphBranch), survey.glues + graphGlue, listOf(forked), emptyList()), puppet).single()
		val lift = liftSkinningChains(puppet, listOf(chain))

		assertEquals(emptyList(), chain.violations.map { violation -> violation.description })
		assertEquals(puppet.glues, chain.glues)
		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP, branchBone), assertNotNull(lift.puppet.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })

		// Without the glue, the branch and the root share two vertices nothing welds.
		val unglued = SkinningChain(forked.segments, surveyed.glues, forked.original, forked.originalNamedByPart, forked.originalMatchedByUid, forked.skinningPartIdStr)
		val found = checkChain(unglued, survey, puppet).violations

		assertEquals(setOf<ChainViolation>(ChainViolation.SharedByUngluedSegments(rigUid(0)), ChainViolation.SharedByUngluedSegments(rigUid(1))), found.toSet())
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

	/**
	 * A graph mesh with its last vertex's UID missing.
	 *
	 * @param GraphMesh mesh The whole mesh.
	 * @return GraphMesh The mesh, one UID short.
	 */
	private fun shortOfUids(mesh: GraphMesh): GraphMesh =
		GraphMesh(mesh.drawableId, mesh.uuid, mesh.uids.copyOf(mesh.uids.size - 1), mesh.nextPointUid, mesh.positions, mesh.uvs, mesh.indices, mesh.isVisible, mesh.partUuid, mesh.modelImageUuid)
}