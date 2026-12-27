package org.umamo.interop.skinning

import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.skinProblems
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The lift over a MOC3 import ([liftMocSkinning]), on the hand-built chain ([stripPuppet]) shaped as a bake holds
 * one: glue pairs as vertex indices, canvas-space rest meshes, and a render tree that is stored, not derived.
 */
class MocSkinLiftTest {
	/** The render tree a bake of the rig would store: one flat root, back to front. */
	private val storedOrder = RenderGroup(null, 500, listOf(RenderDrawable(RIG_OTHER), RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_ORIGINAL)))

	/**
	 * The rig as a MOC3 imports it.
	 *
	 * @return PuppetModel The rig with a stored render tree.
	 */
	private fun bakedPuppet(): PuppetModel = stripPuppet().copy(renderRoot = storedOrder)

	/**
	 * The puppet with its one glue replaced.
	 *
	 * @param List<GluePair> pairs The new glue's pairs.
	 * @return PuppetModel The changed puppet.
	 */
	private fun PuppetModel.withPairs(pairs: List<GluePair>): PuppetModel = copy(glues = listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, pairs)))

	/**
	 * The rig as a bake that dropped the hidden original, which is what a bake usually holds.
	 *
	 * @return PuppetModel The rig with a stored render tree and no original.
	 */
	private fun bakedWithoutOriginal(): PuppetModel {
		val base = stripPuppet()

		return base
			.copy(
				drawables = base.drawables.filterNot { drawable -> drawable.id == RIG_ORIGINAL },
				renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_OTHER), RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_SEGMENT_ROOT))),
			).withPart(RIG_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(RIG_ORIGINAL)) }
	}

	/** A baked chain takes the id its part names and stands in the part's place, as it does lifted from its project. */
	@Test
	fun aBakedChainTakesItsPartsNameAndPlace() {
		val base = bakedWithoutOriginal()
		val puppet = base.copy(deformers = base.deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_BONE_ROOT, RIG_SKINNING_PART) else deformer })
		val lift = liftMocSkinning(puppet)
		val record = lift.lifted.single()
		val lifted = lift.puppet.drawable(RIG_ORIGINAL)

		assertEquals(emptyList(), lift.refused)
		assertEquals(RIG_ORIGINAL, record.drawableId, "Strip_Skinning names Strip")
		assertNull(record.originalId)
		assertNull(lifted.parentDeformerId)
		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(lifted.skin).influences.map { influence -> influence.deformerId })
		assertEquals(RIG_SKINNING_PART, record.removedPartId)
		assertEquals(listOf(RIG_PART), lift.puppet.parts.map { part -> part.id })
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER)), lift.puppet.part(RIG_PART).children, "the drawable stands where its part stood")
		assertEquals(listOf(RIG_BONE_TIP), record.refiledDeformerIds)
		assertEquals(RIG_PART, lift.puppet.deformers.first { deformer -> deformer.id == RIG_BONE_TIP }.partId, "a deformer filed under the part goes to the part that held it")
		assertEquals(listOf(RenderDrawable(RIG_OTHER), RenderDrawable(RIG_ORIGINAL)), lift.puppet.renderRoot.children, "the stored order keeps the drawable where its segments drew")
		assertEquals(listOf(RIG_ORIGINAL), lift.puppet.drawable(RIG_OTHER).maskedBy)
	}

	/** A part that does more than hold the segments stays, and the drawable still takes the id it names. */
	@Test
	fun aPartThatDoesMoreThanHoldTheSegmentsStays() {
		val puppet = bakedWithoutOriginal().withPart(RIG_SKINNING_PART) { part -> part.copy(isVisible = false) }
		val lift = liftMocSkinning(puppet)

		assertEquals(RIG_ORIGINAL, lift.lifted.single().drawableId)
		assertNull(lift.lifted.single().removedPartId)
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL)), lift.puppet.part(RIG_SKINNING_PART).children)
	}

	/** A bake that still holds the hidden original lifts as its root segment, under no deformer, with the file's part left in place. */
	@Test
	fun aBakedChainBesideItsOriginalLiftsAsItsRootSegmentAndKeepsItsPart() {
		val puppet = bakedPuppet()
		val lift = liftMocSkinning(puppet)
		val lifted = lift.puppet.drawable(RIG_SEGMENT_ROOT)
		val record = lift.lifted.single()

		assertEquals(emptyList(), lift.refused)
		assertNull(lifted.parentDeformerId)
		assertContentEquals(RIG_CANVAS, assertNotNull(lifted.mesh).positions)
		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(lifted.skin).influences.map { influence -> influence.deformerId })
		assertEquals(emptyList(), lifted.skinProblems())
		assertEquals(emptyList(), lift.puppet.glues)
		assertEquals(listOf(OrgChild.Drawable(RIG_SEGMENT_ROOT)), lift.puppet.part(RIG_SKINNING_PART).children, "the part a bake stores stays, holding the drawable")
		assertNull(record.removedPartId)
		assertNull(record.originalId, "a bake's chain never takes an original")
		assertSame(puppet.drawable(RIG_ORIGINAL), lift.puppet.drawable(RIG_ORIGINAL), "a mesh the bake carried beside the chain stays as it imported")
	}

	/** The stored render tree loses the nodes of the segments that left and keeps every other node where it was. */
	@Test
	fun theStoredRenderTreeLosesOnlyTheSegmentsNodes() {
		val inner = RenderGroup(RIG_PART, 400, listOf(RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_SEGMENT_ROOT)), composite = PartComposite(maskedBy = listOf(RIG_SEGMENT_ROOT, RIG_OTHER, RIG_SEGMENT_TIP)))
		val untouched = RenderGroup(RIG_SKINNING_PART, 300, listOf(RenderDrawable(RIG_ORIGINAL)))
		val puppet = stripPuppet().copy(renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_OTHER), inner, untouched)))
		val root = liftMocSkinning(puppet).puppet.renderRoot
		val replaced = root.children[1] as RenderGroup

		assertEquals(listOf(RenderDrawable(RIG_OTHER), RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_ORIGINAL)), liftMocSkinning(bakedPuppet()).puppet.renderRoot.children, "the drawable's node stands where the segments' run began")
		assertEquals(listOf(RenderDrawable(RIG_SEGMENT_ROOT)), replaced.children)
		assertEquals(400, replaced.drawOrder, "the group keeps what it stored")
		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_OTHER), replaced.composite?.maskedBy, "a composite mask that named the segments names the drawable")
		assertSame(untouched, root.children[2], "a group that holds no segment is the same group")
	}

	/** Two copies of a vertex that rest within the tolerance of each other are one vertex, placed by the copy nearer the root. */
	@Test
	fun copiesThatRestWithinTheToleranceAreOneVertex() {
		val near = bakedPuppet().withVertexShifted(RIG_SEGMENT_TIP, 1, 0.05f)
		val far = bakedPuppet().withVertexShifted(RIG_SEGMENT_TIP, 1, 0.5f)

		assertContentEquals(RIG_CANVAS, assertNotNull(liftMocSkinning(near).puppet.drawable(RIG_SEGMENT_ROOT).mesh).positions)
		assertEquals(emptyList(), liftMocSkinning(far).lifted, "copies half a pixel apart are not one vertex")
		assertEquals(1, liftMocSkinning(far, restTolerance = 1f).lifted.size, "the tolerance is the caller's to widen")
	}

	/** A glue that misses any line of the signature is a hand-placed glue: nothing lifts, and nothing is reported. */
	@Test
	fun aGlueThatMissesTheSignatureIsLeftAsGlue() {
		val base = bakedPuppet()
		val cases =
			mapOf(
				"weights that do not sum to 1" to base.withPairs(listOf(GluePair(2, 1, 0.25f, 0.5f), GluePair(3, 0, 0.5f, 0.5f))),
				"copies with different UVs" to
					base.withDrawable(RIG_SEGMENT_TIP) { tip ->
						val mesh = assertNotNull(tip.mesh)

						tip.copy(mesh = mesh.withUvs(mesh.uvs.copyOf().also { uvs -> uvs[2] += 0.25f }))
					},
				"a copy in two pairs" to base.withPairs(listOf(GluePair(2, 1, 0.25f, 0.75f), GluePair(2, 1, 0.5f, 0.5f))),
				"segments on different pages" to base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(texturePage = 1) },
				"a glue running tip to root" to base.copy(glues = listOf(Glue(RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT, listOf(GluePair(1, 2, 0.75f, 0.25f), GluePair(0, 3, 0.5f, 0.5f))))),
				"a mesh under no bone, outside a part named for a cut mesh" to base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(parentDeformerId = null) }.withSegmentsOutsideTheirPart(),
				"bones side by side, outside a part named for a cut mesh" to base.withBonesSideBySide().withSegmentsOutsideTheirPart(),
				"bones side by side, one mesh outside the part named for the cut mesh" to
					base.withBonesSideBySide().withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(RIG_SEGMENT_TIP)) }.withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(RIG_SEGMENT_TIP)) },
				"no pairs" to base.withPairs(emptyList()),
			)

		for ((label, puppet) in cases) {
			val lift = liftMocSkinning(puppet)

			assertSame(puppet, lift.puppet, label)
			assertEquals(emptyList(), lift.lifted, label)
			assertEquals(emptyList(), lift.refused, "$label is not reported: the glue is no skinning chain")
		}
	}

	/**
	 * The puppet with the chain's two segments standing in the part that holds their own, which is then empty: the
	 * same meshes and glue, in no part named for a cut mesh.
	 *
	 * @return PuppetModel The changed puppet.
	 */
	private fun PuppetModel.withSegmentsOutsideTheirPart(): PuppetModel =
		withPart(RIG_SKINNING_PART) { part -> part.copy(children = emptyList()) }
			.withPart(RIG_PART) { part -> part.copy(children = part.children + listOf(OrgChild.Drawable(RIG_SEGMENT_ROOT), OrgChild.Drawable(RIG_SEGMENT_TIP))) }

	/**
	 * The puppet with the tip's bone hung from the head beside the root's, so neither is above the other.
	 *
	 * @return PuppetModel The changed puppet.
	 */
	private fun PuppetModel.withBonesSideBySide(): PuppetModel = copy(deformers = deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_HEAD) else deformer })

	/**
	 * An export writes what a skin leaves its drawable's parent as a segment under that parent, which may hang from no
	 * bone at all.  In the part named for the cut mesh, the glue from it is a skinning glue.
	 */
	@Test
	fun aSegmentUnderNoBoneInTheCutMeshsPartIsWhatTheParentKeeps() {
		val puppet =
			bakedWithoutOriginal().withDrawable(RIG_SEGMENT_ROOT) { root ->
				val mesh = assertNotNull(root.mesh)

				root.copy(parentDeformerId = null, geometryGrid = null, mesh = DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, mesh.indices))
			}
		val lift = liftMocSkinning(puppet)

		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })

		val skin = assertNotNull(lift.puppet.drawable(RIG_ORIGINAL).skin)

		assertEquals(listOf(RIG_BONE_TIP), skin.influences.map { influence -> influence.deformerId })
		assertTrue(skin.parentKeepsWeight(6), "what the segment under no bone carried is the parent's")
		assertEquals(emptyList(), lift.puppet.glues)
	}

	/** Bones that stand side by side run neither way, and in the part named for the cut mesh their segments are one chain. */
	@Test
	fun bonesSideBySideInTheCutMeshsPartAreOneChain() {
		val lift = liftMocSkinning(bakedWithoutOriginal().withBonesSideBySide())

		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(lift.puppet.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
	}

	/** In the part named for a cut mesh, a mesh under no bone that moves by keys of its own is no parent's share: the chain is read, and refused with its reason. */
	@Test
	fun aSegmentUnderNoBoneThatIsNotAParentsShareIsRefused() {
		val puppet = bakedPuppet().withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(parentDeformerId = null, geometryGrid = rigGrid(4, 1f)) }
		val lift = liftMocSkinning(puppet)

		assertSame(puppet, lift.puppet)
		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentWithoutDeformer(RIG_SEGMENT_TIP)), lift.refused.single().violations)
	}

	/** A pair's weights need only sum to 1: a bake of a skin an export wrote holds whatever weights the skin did. */
	@Test
	fun weightsOffTheEditorsGridAreTaken() {
		val puppet = bakedPuppet().withPairs(listOf(GluePair(2, 1, 0.3f, 0.7f), GluePair(3, 0, 0.5f, 0.5f)))
		val skin = assertNotNull(liftMocSkinning(puppet).puppet.drawable(RIG_SEGMENT_ROOT).skin)

		assertContentEquals(floatArrayOf(1f, 1f, 0.7f, 0.5f), skin.influences[0].weights)
		assertContentEquals(floatArrayOf(0.3f, 0.5f, 1f, 1f), skin.influences[1].weights)
	}

	/** A segment welded to two others is one chain with them: the bones need not run in one line. */
	@Test
	fun aSegmentWeldedToTwoOthersIsOneChain() {
		val base = bakedPuppet()
		val branch = DrawableId("Strip2")
		// The branch holds v0 and v1, the root's first two vertices, under the bone below the tip's.
		val branchSegment = rigMesh(branch, "Strip[2]", RIG_BONE_END, intArrayOf(0, 1), 400f, IntArray(0), null)
		val toBranch = Glue(RIG_SEGMENT_ROOT, branch, listOf(GluePair(0, 0, 0.25f, 0.75f), GluePair(1, 1, 0.5f, 0.5f)))
		val puppet =
			base
				.copy(
					drawables = base.drawables + branchSegment,
					glues = base.glues + toBranch,
					renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_OTHER), RenderDrawable(branch), RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_ORIGINAL))),
				).withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(branch)) }
				.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = other.maskedBy + branch) }
		val lift = liftMocSkinning(puppet)

		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })

		val skin = assertNotNull(lift.puppet.drawable(RIG_SEGMENT_ROOT).skin)

		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, branch), lift.lifted.single().segmentIds)
		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP, RIG_BONE_END), skin.influences.map { influence -> influence.deformerId })
		assertContentEquals(floatArrayOf(0.75f, 0.5f, 0.75f, 0.5f), skin.influences[0].weights, "the root gives part of every vertex to one branch or the other")
		assertContentEquals(intArrayOf(0, 1), skin.influences[2].vertices)
		assertContentEquals(floatArrayOf(0.25f, 0.5f), skin.influences[2].weights)
		assertEquals(emptyList(), lift.puppet.glues)
	}

	/** Signature glue that joins meshes one drawable cannot be made of is reported with its reason, and left alone. */
	@Test
	fun gluedMeshesThatCannotMergeAreRefused() {
		val base = bakedPuppet()
		val twin = DrawableId("Strip1b")
		val puppet =
			base
				.copy(
					drawables = base.drawables + base.drawable(RIG_SEGMENT_TIP).copy(id = twin),
					glues = base.glues + Glue(RIG_SEGMENT_ROOT, twin, base.glues.single().pairs),
					renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_OTHER), RenderDrawable(twin), RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_ORIGINAL))),
				).withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(twin)) }
				.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = other.maskedBy + twin) }
		val lift = liftMocSkinning(puppet)

		assertSame(puppet, lift.puppet)
		assertEquals(emptyList(), lift.lifted)
		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentsShareDeformer(twin, RIG_BONE_TIP)), lift.refused.single().violations)
	}

	/** A chain the signature finds and the other checks fault is reported and left alone. */
	@Test
	fun aChainTheOtherChecksFaultIsRefused() {
		val base = bakedPuppet()
		val halfWeld = ChannelGrids(mapOf(FormChannel.GLUE_INTENSITY to KeyformGrid(listOf(KeyformAxis(RIG_PARAMETER, floatArrayOf(0f, 1f))), listOf(0.5f, 1f).mapIndexed { keyIndex, intensity -> KeyformCell(intArrayOf(keyIndex), ChannelValue.Scalar(intensity)) })))
		val own = base.glues.single()
		val cases: List<Triple<String, PuppetModel, ChainViolation>> =
			listOf(
				Triple("segments at different opacities", base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(opacity = 1f) }, ChainViolation.SegmentsDisagree(RIG_SEGMENT_TIP, "opacity")),
				Triple("a glue that welds by half", base.copy(glues = listOf(own.copy(intensity = 0.5f))), ChainViolation.GlueIntensityNotOne(0, GlueIntensity.StaticOther(0.5f))),
				Triple("a glue whose weld is keyed", base.copy(glues = listOf(own.copy(channelGrids = halfWeld))), ChainViolation.GlueIntensityNotOne(0, GlueIntensity.Keyed(listOf(0.5f, 1f)))),
				Triple(
					"segments apart in the stored order",
					base.copy(renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_OTHER), RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_ORIGINAL)))),
					ChainViolation.SegmentsApart(RIG_SEGMENT_ROOT),
				),
				Triple(
					"a segment in another render group",
					base.copy(renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_SEGMENT_TIP), RenderGroup(RIG_PART, 500, listOf(RenderDrawable(RIG_SEGMENT_ROOT)))))),
					ChainViolation.SegmentsApart(RIG_SEGMENT_TIP),
				),
				Triple("a segment the stored order does not place", base.copy(renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_SEGMENT_TIP)))), ChainViolation.SegmentsApart(RIG_SEGMENT_ROOT)),
			)

		for ((label, puppet, expected) in cases) {
			val lift = liftMocSkinning(puppet)

			assertSame(puppet, lift.puppet, "$label changes nothing")
			assertEquals(listOf(expected), lift.refused.single().violations, label)
			assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), lift.refused.single().segmentIds)
		}
	}

	/** A glue keyed to weld fully at every key is a full weld, and its chain lifts. */
	@Test
	fun aGlueKeyedToWeldFullyStillLifts() {
		val base = bakedPuppet()
		val fullWeld = ChannelGrids(mapOf(FormChannel.GLUE_INTENSITY to KeyformGrid(listOf(KeyformAxis(RIG_PARAMETER, floatArrayOf(0f, 1f))), List(2) { keyIndex -> KeyformCell(intArrayOf(keyIndex), ChannelValue.Scalar(1f)) })))
		val puppet = base.copy(glues = listOf(base.glues.single().copy(channelGrids = fullWeld)))

		assertEquals(1, liftMocSkinning(puppet).lifted.size)
	}

	/** A derived tree is derived again and may lose an emptied part; a stored one is asked to keep both. */
	@Test
	fun onlyAStoredStructureIsKept() {
		val puppet = bakedPuppet()
		val chain = mocSegmentChains(puppet).single()
		val derived = liftSkinningChains(puppet, listOf(chain))
		val stored = liftSkinningChains(puppet, listOf(chain), keepsStoredStructure = true)

		assertEquals(RIG_SKINNING_PART, derived.lifted.single().removedPartId)
		assertTrue(derived.puppet.parts.none { part -> part.id == RIG_SKINNING_PART })
		assertNull(stored.lifted.single().removedPartId, "a stored part stays while the drawable is not named after it")
		assertTrue(stored.puppet.parts.any { part -> part.id == RIG_SKINNING_PART })
		assertEquals(listOf(RenderDrawable(RIG_OTHER), RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_ORIGINAL)), stored.puppet.renderRoot.children)

		// A chain that is its original leaves the stored order no node for the original's old place.
		val asOriginal = liftSkinningChains(puppet, listOf(stripChain(puppet)), keepsStoredStructure = true)

		assertEquals(RIG_ORIGINAL, asOriginal.lifted.single().originalId)
		assertEquals(listOf(RenderDrawable(RIG_OTHER), RenderDrawable(RIG_ORIGINAL)), asOriginal.puppet.renderRoot.children)
	}

	/**
	 * The puppet with one vertex of a drawable's canvas mesh moved along x.
	 *
	 * @param DrawableId id          The drawable.
	 * @param Int        vertexIndex The vertex.
	 * @param Float      shift       How far along x.
	 * @return PuppetModel The changed puppet.
	 */
	private fun PuppetModel.withVertexShifted(id: DrawableId, vertexIndex: Int, shift: Float): PuppetModel =
		withDrawable(id) { drawable ->
			val mesh = assertNotNull(drawable.mesh)

			drawable.copy(mesh = DrawableMesh(mesh.positions.copyOf().also { positions -> positions[vertexIndex * 2] += shift }, mesh.localPositions, mesh.uvs, mesh.indices))
		}
}