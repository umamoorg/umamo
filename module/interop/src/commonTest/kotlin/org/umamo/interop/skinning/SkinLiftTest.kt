package org.umamo.interop.skinning

import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartForm
import org.umamo.runtime.model.PartGroupMode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.RenderNode
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.SkinProblem
import org.umamo.runtime.model.skinProblems
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The lift over a chain built by hand ([stripPuppet]): what the merged drawable is with and without a matching
 * original, where it stands, what leaves the puppet, and every reason a chain is left as it is.
 */
class SkinLiftTest {
	/** With a matching original the lifted drawable is that original, placed by its own data and seen as its segments were. */
	@Test
	fun aChainWithAMatchingOriginalBecomesTheOriginal() {
		val puppet = stripPuppet()
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))
		val lifted = lift.puppet.drawable(RIG_ORIGINAL)
		val original = puppet.drawable(RIG_ORIGINAL)
		val mesh = assertNotNull(lifted.mesh)

		assertEquals(emptyList(), lift.refused)
		assertEquals("Strip", lifted.name)
		assertEquals(RIG_HEAD, lifted.parentDeformerId, "the original's parent stays the drawable's")
		assertSame(original.geometryGrid, lifted.geometryGrid, "the original's own keyforms stay")
		assertSame(assertNotNull(original.mesh).localPositions, mesh.localPositions, "the original's base stays")
		assertContentEquals(rigValues(RIG_CANVAS, RIG_ORIGINAL_VERTICES), mesh.positions, "the canvas mesh is numbered as the original is")
		assertContentEquals(rigValues(rigUvs(), RIG_ORIGINAL_VERTICES), mesh.uvs)
		// What is seen comes from the segments, not from the original's look before the cut.
		assertTrue(lifted.isVisible)
		assertEquals(420f, lifted.drawOrder)
		assertEquals(0.5f, lifted.opacity)
		assertEquals(RIG_TILE, lifted.atlasTileId)
		assertEquals(emptyList(), lifted.skinProblems())
	}

	/** An original that kept another look from before the cut does not bring it back: everything seen is the segments'. */
	@Test
	fun whatIsSeenComesFromTheSegments() {
		val staleLook = ChannelGrids(mapOf(FormChannel.OPACITY to KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), ChannelValue.Scalar(0.25f))))))
		val puppet =
			stripPuppet().withDrawable(RIG_ORIGINAL) { original ->
				original.copy(
					blendMode = BlendMode.Additive,
					alphaBlendMode = AlphaBlendMode.Atop,
					channelGrids = staleLook,
					multiplyColor = ColorRgb(0.5f, 0.5f, 0.5f),
					screenColor = ColorRgb(0.25f, 0.25f, 0.25f),
					culling = true,
					isSelectable = false,
				)
			}
		val root = puppet.drawable(RIG_SEGMENT_ROOT)
		val lifted = liftSkinningChains(puppet, listOf(stripChain(puppet))).puppet.drawable(RIG_ORIGINAL)

		assertEquals(root.blendMode, lifted.blendMode)
		assertEquals(root.alphaBlendMode, lifted.alphaBlendMode)
		assertSame(root.channelGrids, lifted.channelGrids)
		assertEquals(root.multiplyColor, lifted.multiplyColor)
		assertEquals(root.screenColor, lifted.screenColor)
		assertEquals(root.culling, lifted.culling)
		assertEquals(root.isSelectable, lifted.isSelectable)
	}

	/** Each segment's deformer takes its vertices as members in the lifted mesh's order, with the weld's weights, the segment's base, and its keyforms. */
	@Test
	fun eachSegmentBecomesAnInfluenceOfItsDeformer() {
		val puppet = stripPuppet()
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))
		val skin = assertNotNull(lift.puppet.drawable(RIG_ORIGINAL).skin)
		val root = skin.influences[0]
		val tip = skin.influences[1]

		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), skin.influences.map { influence -> influence.deformerId })
		// The original numbers the strip in reverse, so its vertices 2 to 5 are v3, v2, v1, v0.
		assertContentEquals(intArrayOf(2, 3, 4, 5), root.vertices)
		assertContentEquals(floatArrayOf(0.5f, 0.75f, 1f, 1f), root.weights, "the root segment takes each pair's B weight")
		assertContentEquals(rigValues(rigShifted(100f), intArrayOf(3, 2, 1, 0)), root.restPositions)
		// Its vertices 0 to 3 are v5, v4, v3, v2.
		assertContentEquals(intArrayOf(0, 1, 2, 3), tip.vertices)
		assertContentEquals(floatArrayOf(1f, 1f, 0.5f, 0.25f), tip.weights, "the tip segment takes each pair's A weight")
		assertContentEquals(rigValues(rigShifted(200f), intArrayOf(5, 4, 3, 2)), tip.restPositions)
		assertNull(tip.offsetGrid, "an unkeyed segment gives no offsets")
		assertOffsetsFollowTheSegment(root, rootVertexOfMember = intArrayOf(3, 2, 1, 0))
		assertEquals(false, skin.parentKeepsWeight(6), "every vertex is carried whole by the two bones")
	}

	/** The triangles keep the segments' draw order, so the tip segment, listed first among the drawables, draws first. */
	@Test
	fun theTrianglesDrawInTheOrderTheSegmentsDid() {
		val puppet = stripPuppet()
		val withOriginal = liftSkinningChains(puppet, listOf(stripChain(puppet)))
		val withoutOriginal = liftSkinningChains(puppet, listOf(stripChain(puppet, withOriginal = false)))

		// As strip vertices: the tip's (v2, v3, v4) and (v3, v5, v4), then the root's (v0, v1, v2) and (v1, v3, v2).
		assertContentEquals(intArrayOf(2, 3, 4, 3, 5, 4, 0, 1, 2, 1, 3, 2), assertNotNull(withoutOriginal.puppet.drawable(RIG_SEGMENT_ROOT).mesh).indices)
		assertContentEquals(intArrayOf(3, 2, 1, 2, 0, 1, 5, 4, 3, 4, 2, 3), assertNotNull(withOriginal.puppet.drawable(RIG_ORIGINAL).mesh).indices, "the same triangles in the original's numbering")
	}

	/** The segments, their glue, the original's own slot, and the emptied part leave, and the mask that named the segments names the drawable. */
	@Test
	fun theLiftedDrawableStandsWhereItsSegmentsDid() {
		val puppet = stripPuppet()
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))
		val record = lift.lifted.single()

		assertEquals(listOf(RIG_OTHER, RIG_ORIGINAL), lift.puppet.drawables.map { drawable -> drawable.id }, "the drawable takes the backmost segment's place")
		assertEquals(emptyList(), lift.puppet.glues)
		assertEquals(listOf(RIG_PART), lift.puppet.parts.map { part -> part.id }, "the part that held only the segments is taken out")
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER)), lift.puppet.part(RIG_PART).children, "the drawable takes the part's slot")
		assertEquals(listOf(RIG_ORIGINAL), lift.puppet.drawable(RIG_OTHER).maskedBy)
		assertEquals(listOf(RIG_OTHER, RIG_ORIGINAL), lift.puppet.renderOrder(), "the render order is derived again")
		assertEquals(RIG_ORIGINAL, record.drawableId)
		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), record.segmentIds)
		assertContentEquals(originalVerticesOf(RIG_ROOT_VERTICES), record.segmentVertices[0])
		assertContentEquals(originalVerticesOf(RIG_TIP_VERTICES), record.segmentVertices[1])
		assertEquals(RIG_ORIGINAL, record.originalId)
		assertEquals(RIG_SKINNING_PART, record.removedPartId)
		assertEquals(emptyList(), record.refiledDeformerIds, "no deformer was filed under the part")
		assertEquals(setOf<PartId?>(RIG_SKINNING_PART, RIG_PART), record.childLists, "the lists the segments, the original, and the part stood in")
	}

	/** Deformers filed under the part do not keep it: the part goes, and they are filed under the part that held it. */
	@Test
	fun deformersFiledUnderThePartMoveToThePartThatHeldIt() {
		val base = stripPuppet()
		val filedBones = setOf(RIG_BONE_TIP, RIG_BONE_END)
		val warp = Deformer.Warp(id = DeformerId("Sway"), name = "Sway", parent = null, partId = RIG_SKINNING_PART, rows = 2, columns = 2, isQuadTransform = false, geometryGrid = null)
		val puppet = base.copy(deformers = base.deformers.map { deformer -> if (deformer.id in filedBones) rigBone(deformer.id, deformer.parent, RIG_SKINNING_PART) else deformer } + warp)
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))
		val record = lift.lifted.single()

		assertEquals(emptyList(), lift.refused)
		assertEquals(RIG_SKINNING_PART, record.removedPartId)
		assertEquals(listOf(RIG_BONE_TIP, RIG_BONE_END, warp.id), record.refiledDeformerIds, "the record names the deformers the file keeps under the part")
		assertEquals(listOf(RIG_PART), lift.puppet.parts.map { part -> part.id })
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER)), lift.puppet.part(RIG_PART).children, "the drawable takes the part's slot")
		assertEquals(puppet.deformers.map { deformer -> deformer.id to RIG_PART }, lift.puppet.deformers.map { deformer -> deformer.id to deformer.partId }, "every deformer is filed under the part that held the part")
		assertEquals(puppet.deformers.map { deformer -> deformer.parent }, lift.puppet.deformers.map { deformer -> deformer.parent }, "and hangs from the deformer it hung from")

		// A part standing at the root: its deformers are filed under no part.
		val atRoot =
			puppet
				.withPart(RIG_PART) { part -> part.copy(children = part.children.filterNot { child -> child == OrgChild.Part(RIG_SKINNING_PART) }) }
				.copy(rootChildren = puppet.rootChildren + OrgChild.Part(RIG_SKINNING_PART))
		val rootLift = liftSkinningChains(atRoot, listOf(stripChain(atRoot)))

		assertEquals(RIG_SKINNING_PART, rootLift.lifted.single().removedPartId)
		assertEquals(listOf(OrgChild.Part(RIG_PART), OrgChild.Drawable(RIG_ORIGINAL)), rootLift.puppet.rootChildren)
		assertEquals(puppet.deformers.map { deformer -> if (deformer.partId == RIG_SKINNING_PART) null else RIG_PART }, rootLift.puppet.deformers.map { deformer -> deformer.partId })
	}

	/** Without an original the drawable is the root segment, under no deformer, resting on its canvas positions. */
	@Test
	fun aChainWithoutAnOriginalTakesItsRootSegment() {
		val puppet = stripPuppet()
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet, withOriginal = false)))
		val lifted = lift.puppet.drawable(RIG_SEGMENT_ROOT)
		val mesh = assertNotNull(lifted.mesh)
		val skin = assertNotNull(lifted.skin)

		assertEquals("Strip[0]", lifted.name)
		assertNull(lifted.parentDeformerId)
		assertNull(lifted.geometryGrid, "the segment's keyforms are its influence's offsets now")
		assertContentEquals(RIG_CANVAS, mesh.positions, "numbered root first: the root segment's vertices, then the tip's own")
		assertContentEquals(RIG_CANVAS, mesh.localPositions, "under no deformer it rests on the canvas")
		assertContentEquals(intArrayOf(0, 1, 2, 3), skin.influences[0].vertices)
		assertContentEquals(floatArrayOf(1f, 1f, 0.75f, 0.5f), skin.influences[0].weights)
		assertContentEquals(intArrayOf(2, 3, 4, 5), skin.influences[1].vertices)
		assertContentEquals(floatArrayOf(0.25f, 0.5f, 1f, 1f), skin.influences[1].weights)
		assertContentEquals(rigValues(rigShifted(200f), intArrayOf(2, 3, 4, 5)), skin.influences[1].restPositions)
		assertOffsetsFollowTheSegment(skin.influences[0], rootVertexOfMember = intArrayOf(0, 1, 2, 3))
		assertEquals(emptyList(), lifted.skinProblems())
		// The hidden original is not the chain's, so it stays where and as it was.
		assertSame(puppet.drawable(RIG_ORIGINAL), lift.puppet.drawable(RIG_ORIGINAL))
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_SEGMENT_ROOT), OrgChild.Drawable(RIG_OTHER)), lift.puppet.part(RIG_PART).children)
		assertEquals(listOf(RIG_SEGMENT_ROOT), lift.puppet.drawable(RIG_OTHER).maskedBy)
		assertNull(lift.lifted.single().originalId)
		assertEquals(setOf<PartId?>(RIG_SKINNING_PART, RIG_PART), lift.lifted.single().childLists)
	}

	/** An original that is not simply the hidden mesh behind its segments is left alone, and the chain takes its root segment. */
	@Test
	fun anOriginalThatDoesNotMatchIsLeftAsItIs() {
		val base = stripPuppet()
		val otherArt = AtlasTileId("other-art")
		val cases =
			mapOf(
				"shown" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(isVisible = true) },
				"on other art" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(atlasTileId = otherArt) },
				"masked differently" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(maskedBy = listOf(RIG_OTHER)) },
				"used as a mask" to base.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = listOf(RIG_ORIGINAL)) },
				"masking a part's composite" to base.withPart(RIG_PART) { part -> part.copy(composite = part.composite.copy(maskedBy = listOf(RIG_ORIGINAL))) },
				"welded by a glue" to base.copy(glues = base.glues + Glue(RIG_ORIGINAL, RIG_OTHER, listOf(GluePair(0, 0, 0.5f, 0.5f)))),
				"welded as a glue's second mesh" to base.copy(glues = base.glues + Glue(RIG_OTHER, RIG_ORIGINAL, listOf(GluePair(0, 0, 0.5f, 0.5f)))),
				"under one of the chain's bones" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(parentDeformerId = RIG_BONE_ROOT) },
				"on another page" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(texturePage = 3) },
				"sharing another drawable's art" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(textureSourceId = RIG_OTHER) },
				"with its mask inverted" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(invertMask = true) },
				"with bone weights of its own" to base.withDrawable(RIG_ORIGINAL) { original -> original.copy(skin = SkinBinding(emptyList())) },
				"with another UV at one vertex" to
					base.withDrawable(RIG_ORIGINAL) { original ->
						val mesh = assertNotNull(original.mesh)

						original.copy(mesh = mesh.withUvs(mesh.uvs.copyOf().also { uvs -> uvs[1] += 0.25f }))
					},
				"moved at one vertex" to
					base.withDrawable(RIG_ORIGINAL) { original ->
						val mesh = assertNotNull(original.mesh)

						original.copy(mesh = DrawableMesh(mesh.positions.copyOf().also { positions -> positions[0] += 1f }, mesh.localPositions, mesh.uvs, mesh.indices))
					},
			)

		for ((label, puppet) in cases) {
			val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))

			assertEquals(emptyList(), lift.refused, "an original $label does not refuse the chain")
			assertNull(lift.lifted.single().originalId, "an original $label is not the lifted drawable")
			assertEquals(RIG_SEGMENT_ROOT, lift.lifted.single().drawableId, "an original $label")
			assertNotNull(lift.puppet.drawables.firstOrNull { drawable -> drawable.id == RIG_ORIGINAL }, "an original $label stays in the puppet")
		}
	}

	/** An original the detector matched to the wrong vertices is not taken: a vertex count, a vertex taken twice, a vertex out of range. */
	@Test
	fun anOriginalWhoseVerticesDoNotLineUpIsNotTaken() {
		val puppet = stripPuppet()
		val chain = stripChain(puppet)
		val wrongMaps =
			mapOf(
				"a map short by a vertex" to listOf(intArrayOf(5, 4, 3), originalVerticesOf(RIG_TIP_VERTICES)),
				"two copies of one vertex on different vertices" to listOf(originalVerticesOf(RIG_ROOT_VERTICES), intArrayOf(3, 2, 1, 0)),
				"a vertex outside the original" to listOf(intArrayOf(5, 4, 3, 9), originalVerticesOf(RIG_TIP_VERTICES)),
				"two vertices on one of the original's" to listOf(intArrayOf(5, 4, 3, 3), originalVerticesOf(RIG_TIP_VERTICES)),
				"one map for two segments" to listOf(originalVerticesOf(RIG_ROOT_VERTICES)),
			)

		for ((label, vertexInOriginal) in wrongMaps) {
			val lift = liftSkinningChains(puppet, listOf(SegmentChain(chain.segmentIds, chain.glues, ChainOriginal(RIG_ORIGINAL, vertexInOriginal))))

			assertNull(lift.lifted.single().originalId, label)
		}

		val smaller = puppet.withDrawable(RIG_ORIGINAL) { rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, intArrayOf(5, 4, 3, 2, 1), 300f, intArrayOf(1, 3, 2), null).copy(isVisible = false) }
		// Its seventh vertex is one no segment holds.
		val larger = puppet.withDrawable(RIG_ORIGINAL) { rigMesh(RIG_ORIGINAL, "Strip", RIG_HEAD, intArrayOf(5, 4, 3, 2, 1, 0, 0), 300f, intArrayOf(1, 3, 2), null).copy(isVisible = false) }

		assertNull(liftSkinningChains(smaller, listOf(stripChain(smaller))).lifted.single().originalId, "an original short by a vertex")
		assertNull(liftSkinningChains(larger, listOf(stripChain(larger))).lifted.single().originalId, "an original with a vertex its segments lack")
	}

	/**
	 * Where two of the original's vertices sit on one point, their positions cannot tell a wrong match from a right
	 * one: every merged vertex must still be one original vertex of its own, and both copies of it the same one.
	 */
	@Test
	fun coincidentVerticesDoNotHideAWrongMatch() {
		val base = stripPuppet()
		// v1 on v0: the root segment's vertices 1 and 0, the original's 4 and 5.
		val topTogether = base.withVertexMovedOnto(RIG_SEGMENT_ROOT, 1, 0).withVertexMovedOnto(RIG_ORIGINAL, 4, 5)
		val twiceTaken = SegmentChain(stripChain(topTogether).segmentIds, topTogether.glues, ChainOriginal(RIG_ORIGINAL, listOf(intArrayOf(5, 5, 3, 2), originalVerticesOf(RIG_TIP_VERTICES))))
		// v3 on v2: the root segment's vertices 3 and 2, the tip's 0 and 1, the original's 2 and 3.
		val middleTogether = base.withVertexMovedOnto(RIG_SEGMENT_ROOT, 3, 2).withVertexMovedOnto(RIG_SEGMENT_TIP, 0, 1).withVertexMovedOnto(RIG_ORIGINAL, 2, 3)
		val copiesApart = SegmentChain(stripChain(middleTogether).segmentIds, middleTogether.glues, ChainOriginal(RIG_ORIGINAL, listOf(originalVerticesOf(RIG_ROOT_VERTICES), intArrayOf(3, 2, 1, 0))))

		assertEquals(RIG_ORIGINAL, liftSkinningChains(topTogether, listOf(stripChain(topTogether))).lifted.single().originalId, "the right match is still taken")
		assertNull(liftSkinningChains(topTogether, listOf(twiceTaken)).lifted.single().originalId, "two merged vertices on one original vertex")
		assertEquals(RIG_ORIGINAL, liftSkinningChains(middleTogether, listOf(stripChain(middleTogether))).lifted.single().originalId, "the right match is still taken")
		assertNull(liftSkinningChains(middleTogether, listOf(copiesApart)).lifted.single().originalId, "two copies of one vertex on two original vertices")
	}

	/** A part that does more than hold the lifted drawable stays, with the drawable in it. */
	@Test
	fun aPartThatHoldsOrDoesMoreStays() {
		val base = stripPuppet()
		val extra = DrawableId("Extra")
		val cases =
			mapOf(
				"groups its children" to base.withPart(RIG_SKINNING_PART) { part -> part.copy(groupMode = PartGroupMode.Grouped) },
				"is hidden" to base.withPart(RIG_SKINNING_PART) { part -> part.copy(isVisible = false) },
				"is locked" to base.withPart(RIG_SKINNING_PART) { part -> part.copy(isSelectable = false) },
				"is a guide" to base.withPart(RIG_SKINNING_PART) { part -> part.copy(isSketch = true) },
				"keys a channel" to
					base.withPart(RIG_SKINNING_PART) { part ->
						part.copy(channelGrids = ChannelGrids(mapOf(FormChannel.DRAW_ORDER to KeyformGrid(emptyList(), listOf(KeyformCell(IntArray(0), ChannelValue.Scalar(500f)))))))
					},
				"has a blend shape" to
					base.withPart(RIG_SKINNING_PART) { part -> part.copy(blendShapes = listOf(BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, PartForm(600f))))) },
				"is the root part" to base.copy(rootPartId = RIG_SKINNING_PART),
				"masks another part's composite" to base.withPart(RIG_PART) { part -> part.copy(composite = part.composite.copy(maskedByParts = listOf(RIG_SKINNING_PART))) },
				"holds another drawable" to
					base
						.copy(drawables = base.drawables + rigMesh(extra, "Extra", RIG_HEAD, intArrayOf(0, 1, 2), 0f, intArrayOf(0, 1, 2), null))
						.withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(extra)) },
			)

		for ((label, puppet) in cases) {
			val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))
			val part = lift.puppet.part(RIG_SKINNING_PART)

			assertEquals(OrgChild.Drawable(RIG_ORIGINAL), part.children.first(), "a part that $label keeps the drawable where its segments stood")
			assertNull(lift.lifted.single().removedPartId, "a part that $label")
			assertEquals(listOf(OrgChild.Part(RIG_SKINNING_PART), OrgChild.Drawable(RIG_OTHER)), lift.puppet.part(RIG_PART).children, "the original's own slot still goes")
			assertEquals(setOf<PartId?>(RIG_SKINNING_PART, RIG_PART), lift.lifted.single().childLists)
		}
	}

	/** A part composite masked by every segment is masked by the lifted drawable. */
	@Test
	fun aCompositeMaskedByTheSegmentsIsMaskedByTheDrawable() {
		val puppet = stripPuppet().withPart(RIG_PART) { part -> part.copy(composite = part.composite.copy(maskedBy = listOf(RIG_SEGMENT_TIP, RIG_OTHER, RIG_SEGMENT_ROOT))) }
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))

		assertEquals(listOf(RIG_ORIGINAL, RIG_OTHER), lift.puppet.part(RIG_PART).composite.maskedBy)
	}

	/** Segments in the root's own list lift there, and the record names that list. */
	@Test
	fun segmentsAtTheRootLiftAtTheRoot() {
		val base = stripPuppet()
		val puppet =
			base.copy(
				parts = base.parts.filterNot { part -> part.id == RIG_SKINNING_PART }.map { part -> part.copy(children = part.children.filterNot { child -> child == OrgChild.Part(RIG_SKINNING_PART) }) },
				rootChildren = listOf(OrgChild.Drawable(RIG_SEGMENT_ROOT), OrgChild.Drawable(RIG_SEGMENT_TIP), OrgChild.Part(RIG_PART)),
			)
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))

		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(RIG_PART)), lift.puppet.rootChildren)
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(RIG_OTHER)), lift.puppet.part(RIG_PART).children)
		assertEquals(setOf<PartId?>(null, RIG_PART), lift.lifted.single().childLists)
	}

	/** A chain of three, its last segment drawing nothing and its middle one carrying a vertex it does not draw, merges with every weight in place. */
	@Test
	fun threeSegmentsMergeWithACarrierAndASegmentThatDrawsNothing() {
		val base = stripPuppet()
		val end = DrawableId("Strip2")
		// The tip also carries v1 (its vertex 4), which only the root draws; the end segment holds v4 and v5 and no triangle.
		val tip = rigMesh(RIG_SEGMENT_TIP, "Strip[1]", RIG_BONE_TIP, intArrayOf(3, 2, 4, 5, 1), 200f, intArrayOf(2, 3, 4, 3, 5, 4), null)
		val endSegment = rigMesh(end, "Strip[2]", RIG_BONE_END, intArrayOf(4, 5), 400f, IntArray(0), null)
		val rootToTip = Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 0.25f, 0.75f), GluePair(3, 0, 0.5f, 0.5f), GluePair(1, 4, 0.125f, 0.875f)))
		val tipToEnd = Glue(RIG_SEGMENT_TIP, end, listOf(GluePair(2, 0, 0.375f, 0.625f), GluePair(3, 1, 0.5f, 0.5f)))
		val puppet =
			base
				.copy(drawables = listOf(base.drawable(RIG_OTHER), endSegment, tip, base.drawable(RIG_SEGMENT_ROOT), base.drawable(RIG_ORIGINAL)), glues = listOf(rootToTip, tipToEnd))
				.withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(end)) }
				.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = emptyList()) }
		val lift = liftSkinningChains(puppet, listOf(SegmentChain(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, end), listOf(rootToTip, tipToEnd))))
		val lifted = lift.puppet.drawable(RIG_SEGMENT_ROOT)
		val skin = assertNotNull(lifted.skin)

		assertEquals(emptyList(), lift.refused.flatMap { refused -> refused.violations })
		assertEquals(6, assertNotNull(lifted.mesh).vertexCount, "a carrier adds no vertex")
		assertContentEquals(floatArrayOf(1f, 0.875f, 0.75f, 0.5f), skin.influences[0].weights)
		assertContentEquals(intArrayOf(1, 2, 3, 4, 5), skin.influences[1].vertices, "the tip's members, the carried v1 among them")
		assertContentEquals(floatArrayOf(0.125f, 0.25f, 0.5f, 0.625f, 0.5f), skin.influences[1].weights)
		assertContentEquals(intArrayOf(4, 5), skin.influences[2].vertices, "a segment that draws nothing is still an influence")
		assertContentEquals(floatArrayOf(0.375f, 0.5f), skin.influences[2].weights)
		assertContentEquals(intArrayOf(2, 3, 4, 3, 5, 4, 0, 1, 2, 1, 3, 2), assertNotNull(lifted.mesh).indices)
		assertEquals(emptyList(), lifted.skinProblems())
	}

	/** Two chains lift in one pass, and a mask on one that named the other's segments names its drawable. */
	@Test
	fun twoChainsLiftInOnePass() {
		val base = stripPuppet()
		val rootTwin = DrawableId("Twin0")
		val tipTwin = DrawableId("Twin1")
		val twinGlue = Glue(rootTwin, tipTwin, listOf(GluePair(2, 1, 0.25f, 0.75f), GluePair(3, 0, 0.5f, 0.5f)))
		val twinPart = PartId("Twin_Skinning")
		val puppet =
			base
				.copy(
					drawables =
						base.drawables +
							base.drawable(RIG_SEGMENT_TIP).copy(id = tipTwin, name = "Twin[1]", maskedBy = listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP)) +
							base.drawable(RIG_SEGMENT_ROOT).copy(id = rootTwin, name = "Twin[0]", maskedBy = listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP)),
					parts = base.parts + base.part(RIG_SKINNING_PART).copy(id = twinPart, children = listOf(OrgChild.Drawable(rootTwin), OrgChild.Drawable(tipTwin))),
					glues = base.glues + twinGlue,
				).withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Part(twinPart)) }
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet), SegmentChain(listOf(rootTwin, tipTwin), listOf(twinGlue))))
		// The second chain has no original, and nothing holds the id its part names.
		val twin = DrawableId("Twin")

		assertEquals(listOf(RIG_ORIGINAL, twin), lift.lifted.map { record -> record.drawableId })
		assertEquals(listOf(RIG_ORIGINAL), lift.puppet.drawable(twin).maskedBy)
		assertEquals(emptyList(), lift.puppet.glues)
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER), OrgChild.Drawable(twin)), lift.puppet.part(RIG_PART).children)
	}

	/** A chain with no original takes the id its segments' part names, where no drawable holds it, and otherwise its first segment's. */
	@Test
	fun aChainWithNoOriginalTakesTheIdItsPartNames() {
		val base = stripPuppet()
		val alone =
			base
				.copy(drawables = base.drawables.filterNot { drawable -> drawable.id == RIG_ORIGINAL })
				.withPart(RIG_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(RIG_ORIGINAL)) }
		val named = liftSkinningChains(alone, listOf(stripChain(alone, withOriginal = false)))
		val record = named.lifted.single()

		assertEquals(RIG_ORIGINAL, record.drawableId, "Strip_Skinning names Strip")
		assertNull(record.originalId)
		assertEquals("Strip", named.puppet.drawable(RIG_ORIGINAL).name, "the first segment's name, without the mark the command gave it")
		assertEquals(RIG_SEGMENT_ROOT, named.puppet.drawable(RIG_ORIGINAL).textureSourceId, "the file binds its art to the segment's id")
		assertEquals(listOf(RIG_ORIGINAL), named.puppet.drawable(RIG_OTHER).maskedBy)
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER)), named.puppet.part(RIG_PART).children)
		assertEquals(RIG_SKINNING_PART, record.removedPartId)

		// A segment a bake never named is shown by its id, and so is the drawable under its new one.
		val unnamed = alone.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(name = RIG_SEGMENT_ROOT.raw) }
		val renamed = alone.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(name = "Tail base") }

		assertEquals("Strip", liftSkinningChains(unnamed, listOf(stripChain(unnamed, withOriginal = false))).puppet.drawable(RIG_ORIGINAL).name)
		assertEquals("Tail base", liftSkinningChains(renamed, listOf(stripChain(renamed, withOriginal = false))).puppet.drawable(RIG_ORIGINAL).name, "a name a rigger gave the segment stays")

		val held = liftSkinningChains(base, listOf(stripChain(base, withOriginal = false)))

		assertEquals(RIG_SEGMENT_ROOT, held.lifted.single().drawableId, "another drawable holds Strip")
		assertNull(held.puppet.drawable(RIG_SEGMENT_ROOT).textureSourceId)

		val otherPart = PartId("Tail")
		val inOtherPart =
			alone
				.withPart(RIG_SKINNING_PART) { part -> part.copy(id = otherPart) }
				.withPart(RIG_PART) { part -> part.copy(children = part.children.map { child -> if (child == OrgChild.Part(RIG_SKINNING_PART)) OrgChild.Part(otherPart) else child }) }
		val unmarked = liftSkinningChains(inOtherPart, listOf(stripChain(inOtherPart, withOriginal = false)))

		assertEquals(RIG_SEGMENT_ROOT, unmarked.lifted.single().drawableId, "a part that names no mesh")
		assertEquals("Strip[0]", unmarked.puppet.drawable(RIG_SEGMENT_ROOT).name, "and the segment's name stays whole with its id")
	}

	/** A glue outside the chain that welds a segment welds the lifted drawable instead, each pair on the vertex its copy became. */
	@Test
	fun aGlueOutsideTheChainWeldsTheLiftedDrawable() {
		val base = stripPuppet()
		// The tip's vertex 2 is v4, and the root's vertex 3 is v3, which the tip holds too.
		val fromTip = Glue(RIG_SEGMENT_TIP, RIG_OTHER, listOf(GluePair(2, 0, 0.5f, 0.5f)), intensity = 0.5f, id = "Seam")
		val ontoRoot = Glue(RIG_OTHER, RIG_SEGMENT_ROOT, listOf(GluePair(1, 3, 0.25f, 0.75f)))
		val puppet = base.copy(glues = listOf(fromTip) + base.glues + ontoRoot)
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))
		val glues = lift.puppet.glues

		assertEquals(emptyList(), lift.refused)
		assertEquals(listOf(RIG_ORIGINAL to RIG_OTHER, RIG_OTHER to RIG_ORIGINAL), glues.map { glue -> glue.meshA to glue.meshB }, "the chain's own glue is gone and the others stay in order")
		// The lifted mesh is numbered as the original is, in reverse: v4 is its vertex 1 and v3 its vertex 2.
		assertEquals(listOf(1 to 0), glues[0].pairs.map { pair -> pair.indexA to pair.indexB })
		assertEquals(listOf(1 to 2), glues[1].pairs.map { pair -> pair.indexA to pair.indexB })
		assertEquals(listOf(0.25f to 0.75f), glues[1].pairs.map { pair -> pair.weightA to pair.weightB })
		assertEquals("Seam", glues[0].id)
		assertEquals(0.5f, glues[0].intensity)
	}

	/** A segment under the original's own parent, holding the original's base and keyforms, is the weight that parent keeps. */
	@Test
	fun aSegmentUnderTheOriginalsParentIsTheParentsShare() {
		val base = stripPuppet()
		val original = base.drawable(RIG_ORIGINAL)
		val inOriginal = originalVerticesOf(RIG_ROOT_VERTICES)
		val puppet =
			base.withDrawable(RIG_SEGMENT_ROOT) { root ->
				val mesh = assertNotNull(root.mesh)

				root.copy(
					parentDeformerId = RIG_HEAD,
					mesh = DrawableMesh(mesh.positions, rigValues(rigShifted(300f), RIG_ROOT_VERTICES), mesh.uvs, mesh.indices),
					geometryGrid = assertNotNull(original.geometryGrid).pickedAt(inOriginal),
				)
			}
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))
		val lifted = lift.puppet.drawable(RIG_ORIGINAL)
		val skin = assertNotNull(lifted.skin)

		assertEquals(emptyList(), lift.refused)
		assertEquals(listOf(RIG_BONE_TIP), skin.influences.map { influence -> influence.deformerId }, "the parent is no influence")
		assertEquals(RIG_HEAD, lifted.parentDeformerId)
		// The original numbers the strip in reverse: v5, v4, v3, v2, v1, v0.
		assertContentEquals(floatArrayOf(0f, 0f, 0.5f, 0.75f, 1f, 1f), assertNotNull(skin.parentWeights(6)), "what the tip's bone leaves of each vertex")
		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), lift.lifted.single().segmentIds)
		assertEquals(emptyList(), lifted.skinProblems())

		// The same segment with another base, or other keyforms, is its deformer's hold on the mesh, and the original is not the drawable.
		val otherwise =
			mapOf(
				"its own base and keyforms" to base.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(parentDeformerId = RIG_HEAD) },
				"its own base" to puppet.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(mesh = base.drawable(RIG_SEGMENT_ROOT).mesh) },
				"its own keyforms" to puppet.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(geometryGrid = rigGrid(4, 1f)) },
				"no keyforms" to puppet.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(geometryGrid = null) },
			)

		for ((label, changed) in otherwise) {
			val asSegment = liftSkinningChains(changed, listOf(stripChain(changed)))

			assertNull(asSegment.lifted.single().originalId, label)
			assertEquals(listOf(RIG_HEAD, RIG_BONE_TIP), assertNotNull(asSegment.puppet.drawable(RIG_SEGMENT_ROOT).skin).influences.map { influence -> influence.deformerId }, label)
		}

		// Blend shapes move what the parent places, so the parent's segment holds the original's, and no other can hold one
		// that moves it.  This shape shows the strip as it is at rest, at the rig's draw order and opacity, and only moves it.
		val shapes = listOf(BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12) { component -> component.toFloat() }, drawOrder = 420f, opacity = 0.5f))))
		val shaped = puppet.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(blendShapes = shapes) }.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(blendShapes = shapes.pickedAt(inOriginal)) }
		val unlike = puppet.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(blendShapes = shapes.pickedAt(inOriginal)) }

		assertSame(shapes, liftSkinningChains(shaped, listOf(stripChain(shaped))).puppet.drawable(RIG_ORIGINAL).blendShapes)
		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentBlendShapes(RIG_SEGMENT_ROOT)), liftSkinningChains(unlike, listOf(stripChain(unlike))).refused.single().violations, "blend shapes the original does not have")
	}

	/** Two segments that no bone and no glue orders are listed as they stand in their part, whatever order the chain was handed over in. */
	@Test
	fun segmentsNothingElseOrdersAreListedAsTheyStandInTheirPart() {
		val base = stripPuppet()
		val branch = DrawableId("Strip2")
		val branchBone = DeformerId("Branch")
		// The branch holds v0 and v1 under a bone beside the tip's, welded to the root alone.
		val withBranch =
			base
				.copy(
					drawables = base.drawables + rigMesh(branch, "Strip[2]", branchBone, intArrayOf(0, 1), 400f, IntArray(0), null),
					glues = base.glues + Glue(RIG_SEGMENT_ROOT, branch, listOf(GluePair(0, 0, 0.25f, 0.75f), GluePair(1, 1, 0.5f, 0.5f))),
					deformers = base.deformers + rigBone(branchBone, RIG_BONE_ROOT),
				).withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = other.maskedBy + branch) }
		val tipFirst = withBranch.withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(branch)) }
		val branchFirst = withBranch.withPart(RIG_SKINNING_PART) { part -> part.copy(children = listOf(OrgChild.Drawable(branch)) + part.children) }

		for (handedOver in listOf(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, branch), listOf(branch, RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT))) {
			assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, branch), liftSkinningChains(tipFirst, listOf(SegmentChain(handedOver, tipFirst.glues))).lifted.single().segmentIds)
			assertEquals(listOf(RIG_SEGMENT_ROOT, branch, RIG_SEGMENT_TIP), liftSkinningChains(branchFirst, listOf(SegmentChain(handedOver, branchFirst.glues))).lifted.single().segmentIds, "the root still comes first: its bone is above both")
		}
	}

	/** Under no deformer the parent's segment is under no bone, and it is still listed first, so a glue that runs into it is the wrong way round. */
	@Test
	fun theParentsSegmentIsListedFirstWhereNoBoneDecides() {
		val base = stripPuppet()
		val inOriginal = originalVerticesOf(RIG_ROOT_VERTICES)
		val unparented =
			base
				.withDrawable(RIG_ORIGINAL) { original -> original.copy(parentDeformerId = null) }
				.withDrawable(RIG_SEGMENT_ROOT) { root ->
					val mesh = assertNotNull(root.mesh)

					root.copy(
						parentDeformerId = null,
						mesh = DrawableMesh(mesh.positions, rigValues(rigShifted(300f), RIG_ROOT_VERTICES), mesh.uvs, mesh.indices),
						geometryGrid = assertNotNull(base.drawable(RIG_ORIGINAL).geometryGrid).pickedAt(inOriginal),
					)
				}
		val lift = liftSkinningChains(unparented, listOf(stripChain(unparented)))

		assertEquals(listOf(RIG_BONE_TIP), assertNotNull(lift.puppet.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
		assertNull(lift.puppet.drawable(RIG_ORIGINAL).parentDeformerId)

		val own = unparented.glues.single()
		val turned = unparented.copy(glues = listOf(Glue(RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT, own.pairs.map { pair -> GluePair(pair.indexB, pair.indexA, pair.weightB, pair.weightA) })))
		val turnedChain = stripChain(turned).let { chain -> SegmentChain(chain.segmentIds, turned.glues, chain.original) }

		assertEquals(listOf<ChainViolation>(ChainViolation.GlueWrongWayRound(0)), liftSkinningChains(turned, listOf(turnedChain)).refused.single().violations, "an export writes this glue from the parent's segment")
	}

	/** With no original the drawable hangs from no deformer, and a segment under none that nothing but its base places is what no deformer takes. */
	@Test
	fun aChainWithNoOriginalKeepsWeightOnNoParent() {
		val base = stripPuppet()
		val puppet =
			base.withDrawable(RIG_SEGMENT_ROOT) { root ->
				val mesh = assertNotNull(root.mesh)

				root.copy(parentDeformerId = null, mesh = DrawableMesh(mesh.positions, mesh.positions.copyOf(), mesh.uvs, mesh.indices), geometryGrid = null)
			}
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet, withOriginal = false)))
		val lifted = lift.puppet.drawable(RIG_SEGMENT_TIP)
		val skin = assertNotNull(lifted.skin)

		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertEquals(RIG_SEGMENT_TIP, lift.lifted.single().drawableId, "the drawable is the first segment a deformer holds")
		assertEquals(listOf(RIG_BONE_TIP), skin.influences.map { influence -> influence.deformerId })
		assertNull(lifted.parentDeformerId)
		// The bone's segment numbers the mesh first, v3, v2, v4, v5 as it holds them, and what no deformer takes follows: v0, v1.
		assertContentEquals(floatArrayOf(0.5f, 0.75f, 0f, 0f, 1f, 1f), assertNotNull(skin.parentWeights(6)))
		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), lift.lifted.single().segmentIds)

		// Under a deformer it is that deformer's hold on the mesh, wherever it rests.
		val held = puppet.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(parentDeformerId = RIG_BONE_ROOT) }

		assertEquals(listOf(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(liftSkinningChains(held, listOf(stripChain(held, withOriginal = false))).puppet.drawable(RIG_SEGMENT_ROOT).skin).influences.map { influence -> influence.deformerId })

		// Keyed, it would need a deformer to say where.
		val keyed = puppet.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(geometryGrid = rigGrid(4, 1f)) }

		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentWithoutDeformer(RIG_SEGMENT_ROOT)), liftSkinningChains(keyed, listOf(stripChain(keyed, withOriginal = false))).refused.single().violations)

		// Its base need not be its canvas mesh, which a project's default pose does not always draw a mesh on.  The
		// merged drawable rests where the segment does at the segment's vertices, and on its canvas mesh at the others.
		val apart =
			puppet.withDrawable(RIG_SEGMENT_ROOT) { root ->
				val mesh = assertNotNull(root.mesh)

				root.copy(mesh = DrawableMesh(mesh.positions, rigValues(rigShifted(0.5f), RIG_ROOT_VERTICES), mesh.uvs, mesh.indices))
			}
		val apartLift = liftSkinningChains(apart, listOf(stripChain(apart, withOriginal = false)))
		val apartMesh = assertNotNull(apartLift.puppet.drawable(RIG_SEGMENT_TIP).mesh)

		assertEquals(emptyList(), apartLift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertContentEquals(assertNotNull(skin.parentWeights(6)), assertNotNull(assertNotNull(apartLift.puppet.drawable(RIG_SEGMENT_TIP).skin).parentWeights(6)), "the parent keeps what it kept")
		// v3 and v2 are the parent's in part, v4 and v5 the bone's alone, and v0 and v1 the parent's whole.
		assertContentEquals(floatArrayOf(0.5f, 0.5f, 0f, 0f, 0.5f, 0.5f), FloatArray(6) { vertexIndex -> apartMesh.localPositions[vertexIndex * 2] - apartMesh.positions[vertexIndex * 2] }, "how far along x each vertex rests from its canvas position")
		assertContentEquals(lifted.mesh?.positions, apartMesh.positions, "and the canvas mesh is the file's")
	}

	/** A segment that no glue of the chain joins to the others refuses it: its vertices would be weighted to nothing shared. */
	@Test
	fun aSegmentNoGlueReachesRefusesTheChain() {
		val base = stripPuppet()
		val end = DrawableId("Strip2")
		val puppet =
			base
				.copy(drawables = base.drawables + rigMesh(end, "Strip[2]", RIG_BONE_END, intArrayOf(4, 5), 400f, IntArray(0), null))
				.withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(end)) }
		val lift = liftSkinningChains(puppet, listOf(SegmentChain(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, end), puppet.glues)))

		assertSame(puppet, lift.puppet)
		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentNotGlued(end)), lift.refused.single().violations)
	}

	/** The segments are listed root first whatever order the chain was handed over in or stands in its part, and between two that neither is, the glue's mesh A first. */
	@Test
	fun theSegmentsAreListedRootFirst() {
		val puppet = stripPuppet()
		val chain = stripChain(puppet)
		val reversed = SegmentChain(chain.segmentIds.reversed(), chain.glues, assertNotNull(chain.original).let { original -> ChainOriginal(original.drawableId, original.vertexInOriginal.reversed()) })
		val record = liftSkinningChains(puppet, listOf(reversed)).lifted.single()

		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), record.segmentIds)
		assertContentEquals(originalVerticesOf(RIG_ROOT_VERTICES), record.segmentVertices[0])

		val restacked = puppet.withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children.reversed()) }

		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), liftSkinningChains(restacked, listOf(stripChain(restacked))).lifted.single().segmentIds, "the part's order is the order they draw in, and says nothing of the bones")

		// Side by side under one bone, neither is nearer the root, and the glue's mesh A is listed first.
		val siblings = restacked.copy(deformers = puppet.deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_HEAD) else deformer })
		val own = siblings.glues.single()
		val turned = siblings.copy(glues = listOf(Glue(RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT, own.pairs.map { pair -> GluePair(pair.indexB, pair.indexA, pair.weightB, pair.weightA) })))
		val turnedChain = stripChain(turned).let { chain -> SegmentChain(chain.segmentIds, turned.glues, chain.original) }

		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), liftSkinningChains(siblings, listOf(stripChain(siblings))).lifted.single().segmentIds)
		assertEquals(listOf(RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT), liftSkinningChains(turned, listOf(turnedChain)).lifted.single().segmentIds)
		assertEquals(listOf(RIG_BONE_TIP, RIG_BONE_ROOT), assertNotNull(liftSkinningChains(turned, listOf(turnedChain)).puppet.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
	}

	/** A chain its detector found something against is not lifted, and the puppet comes back as it was given. */
	@Test
	fun aChainItsDetectorRefusedIsLeftAsItIs() {
		val puppet = stripPuppet()
		val chain = stripChain(puppet)
		val found = ChainViolation.GlueWrongWayRound(0)
		val lift = liftSkinningChains(puppet, listOf(SegmentChain(chain.segmentIds, chain.glues, chain.original, listOf(found))))

		assertSame(puppet, lift.puppet)
		assertEquals(emptyList(), lift.lifted)
		assertEquals(listOf<ChainViolation>(found), lift.refused.single().violations)
		assertEquals(chain.segmentIds, lift.refused.single().segmentIds)
	}

	/** Each thing the merge cannot work with refuses the chain by name and changes nothing. */
	@Test
	fun eachReasonAChainCannotMergeIsNamed() {
		val base = stripPuppet()
		val strayGlue = Glue(RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT, listOf(GluePair(0, 3, 0.5f, 0.5f)))
		val cases: List<Triple<String, PuppetModel, ChainViolation>> =
			listOf(
				Triple("a segment with no mesh", base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(mesh = null) }, ChainViolation.SegmentWithoutMesh(RIG_SEGMENT_TIP)),
				Triple("a keyed segment with no deformer", base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(parentDeformerId = null, geometryGrid = rigGrid(4, 1f)) }, ChainViolation.SegmentWithoutDeformer(RIG_SEGMENT_TIP)),
				// With no keys it is what a parent under no deformer keeps, which an export writes as its glue's mesh A.
				Triple("an unkeyed segment with no deformer as its glue's mesh B", base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(parentDeformerId = null) }, ChainViolation.GlueWrongWayRound(0)),
				Triple(
					"two segments under one deformer",
					base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(parentDeformerId = RIG_BONE_ROOT) },
					ChainViolation.SegmentsShareDeformer(RIG_SEGMENT_TIP, RIG_BONE_ROOT),
				),
				Triple(
					"a drawable between the segments",
					base
						.withPart(RIG_SKINNING_PART) { part -> part.copy(children = listOf(OrgChild.Drawable(RIG_SEGMENT_ROOT), OrgChild.Drawable(RIG_OTHER), OrgChild.Drawable(RIG_SEGMENT_TIP))) }
						.withPart(RIG_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(RIG_OTHER)) },
					ChainViolation.SegmentsApart(RIG_SEGMENT_TIP),
				),
				Triple(
					"a segment in another part",
					base
						.withPart(RIG_SKINNING_PART) { part -> part.copy(children = listOf(OrgChild.Drawable(RIG_SEGMENT_ROOT))) }
						.withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(RIG_SEGMENT_TIP)) },
					ChainViolation.SegmentsApart(RIG_SEGMENT_TIP),
				),
				Triple("a second glue between the segments, the other way round", base.copy(glues = base.glues + strayGlue), ChainViolation.OtherGlueOnSegment(RIG_SEGMENT_TIP)),
				Triple(
					"a glue outside the chain on a vertex its segment lacks",
					base.copy(glues = base.glues + Glue(RIG_OTHER, RIG_SEGMENT_ROOT, listOf(GluePair(0, 9, 0.5f, 0.5f)))),
					ChainViolation.OtherGlueOnSegment(RIG_SEGMENT_ROOT),
				),
				Triple(
					"a glue outside the chain from a vertex its segment lacks",
					base.copy(glues = base.glues + Glue(RIG_SEGMENT_TIP, RIG_OTHER, listOf(GluePair(9, 0, 0.5f, 0.5f)))),
					ChainViolation.OtherGlueOnSegment(RIG_SEGMENT_TIP),
				),
				Triple(
					"a segment with blend shapes",
					base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(blendShapes = listOf(BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(8)))))) },
					ChainViolation.SegmentBlendShapes(RIG_SEGMENT_TIP),
				),
				Triple(
					"UVs for another mesh",
					base.withDrawable(RIG_SEGMENT_TIP) { tip -> assertNotNull(tip.mesh).let { mesh -> tip.copy(mesh = mesh.withUvs(mesh.uvs.copyOf(6))) } },
					ChainViolation.SegmentImportMismatch(RIG_SEGMENT_TIP, "its UVs are sized for another mesh"),
				),
				Triple(
					"a triangle over a vertex the mesh lacks",
					base.withDrawable(RIG_SEGMENT_TIP) { tip -> assertNotNull(tip.mesh).let { mesh -> tip.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, intArrayOf(0, 1, 4))) } },
					ChainViolation.SegmentImportMismatch(RIG_SEGMENT_TIP, "a triangle names a vertex outside its mesh"),
				),
				Triple(
					"a segment that already has bone weights",
					base.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(skin = SkinBinding(emptyList())) },
					ChainViolation.SegmentImportMismatch(RIG_SEGMENT_TIP, "it already has bone weights"),
				),
				Triple(
					"a keyform sized for another mesh",
					base.withDrawable(RIG_SEGMENT_ROOT) { root -> root.copy(geometryGrid = rigGrid(3, 1f)) },
					ChainViolation.SegmentImportMismatch(RIG_SEGMENT_ROOT, "a keyform is sized for another mesh"),
				),
				Triple(
					"weights that leave the parent less than nothing",
					base.copy(glues = listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 0.9f, 0.9f), GluePair(3, 0, 0.5f, 0.5f))))),
					ChainViolation.SkinNotSound(SkinProblem.WeightsExceedOne(2)),
				),
			)

		for ((label, puppet, expected) in cases) {
			val lift = liftSkinningChains(puppet, listOf(stripChain(puppet, withOriginal = false)))

			assertSame(puppet, lift.puppet, "$label changes nothing")
			assertEquals(listOf(expected), lift.refused.single().violations, label)
			assertTrue(expected.description.isNotBlank())
		}
	}

	/** A glue that is not the puppet's one glue between two neighbors, or pairs that cannot join them, refuse the chain. */
	@Test
	fun aGlueThatCannotJoinItsSegmentsRefusesTheChain() {
		val puppet = stripPuppet()
		val chain = stripChain(puppet, withOriginal = false)
		val own = chain.glues.single()
		val segments = chain.segmentIds

		/**
		 * The one violation lifting the rig with [glues] as the chain's glue gives.
		 *
		 * @param List<Glue> glues The chain's glues.
		 * @param List<Glue> held  The glues the puppet holds.
		 * @return ChainViolation The violation.
		 */
		fun violationWith(glues: List<Glue>, held: List<Glue> = glues): ChainViolation {
			val changed = puppet.copy(glues = held)
			val lift = liftSkinningChains(changed, listOf(SegmentChain(segments, glues)))

			assertSame(changed, lift.puppet)

			return lift.refused.single().violations.single()
		}

		assertEquals(ChainViolation.GlueWrongWayRound(0), violationWith(listOf(Glue(RIG_SEGMENT_TIP, RIG_SEGMENT_ROOT, own.pairs))), "a glue running tip to root")
		assertEquals(ChainViolation.GlueNotBetweenNeighbors(0), violationWith(listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, own.pairs)), held = emptyList()), "a glue the puppet does not hold")
		assertEquals(ChainViolation.GlueNotBetweenNeighbors(0), violationWith(emptyList()), "no glue for two segments")
		assertEquals(ChainViolation.GlueNotBetweenNeighbors(1), violationWith(listOf(own, own)), "two glues for two segments")
		assertEquals(
			ChainViolation.PairsDoNotMerge(0, "the two copies of a vertex have different UVs"),
			violationWith(listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 0, 0.5f, 0.5f))))),
			"the root's v2 welded to the tip's v3",
		)
		assertEquals(
			ChainViolation.PairsDoNotMerge(0, "a pair names a vertex outside its mesh"),
			violationWith(listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 9, 0.5f, 0.5f))))),
		)
		assertEquals(
			ChainViolation.PairsDoNotMerge(0, "a vertex is in two pairs"),
			violationWith(listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 0.5f, 0.5f), GluePair(2, 0, 0.5f, 0.5f))))),
		)
		assertEquals(
			ChainViolation.PairsDoNotMerge(0, "a vertex is in two pairs"),
			violationWith(listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 0.5f, 0.5f), GluePair(3, 1, 0.5f, 0.5f))))),
		)
	}

	/** A vertex welded to two other segments would sit in three, which refuses the chain. */
	@Test
	fun aVertexWeldedToTwoOtherSegmentsRefusesTheChain() {
		val base = stripPuppet()
		val end = DrawableId("Strip2")
		val endSegment = rigMesh(end, "Strip[2]", RIG_BONE_END, intArrayOf(2, 4, 5), 400f, IntArray(0), null)
		// v2 is the tip's vertex 1, which the first glue already welds to the root.
		val tipToEnd = Glue(RIG_SEGMENT_TIP, end, listOf(GluePair(1, 0, 0.5f, 0.5f)))
		val puppet =
			base
				.copy(drawables = base.drawables + endSegment, glues = base.glues + tipToEnd)
				.withPart(RIG_SKINNING_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(end)) }
		val lift = liftSkinningChains(puppet, listOf(SegmentChain(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, end), puppet.glues)))

		assertSame(puppet, lift.puppet)
		assertEquals(listOf<ChainViolation>(ChainViolation.PairsDoNotMerge(1, "a vertex is welded to two other segments")), lift.refused.single().violations)
	}

	/** A segment that draws a triangle the weights give to its neighbor refuses the chain, since the split could not be written back from the weights. */
	@Test
	fun aTriangleTheWeightsGiveElsewhereRefusesTheChain() {
		val base = stripPuppet()
		// The tip carries v1 at 1/24 and draws (v1, v3, v2), which the root holds at far more weight.
		val tip = rigMesh(RIG_SEGMENT_TIP, "Strip[1]", RIG_BONE_TIP, intArrayOf(3, 2, 4, 5, 1), 200f, intArrayOf(2, 3, 4, 3, 5, 4, 1, 3, 2), null)
		val root = rigMesh(RIG_SEGMENT_ROOT, "Strip[0]", RIG_BONE_ROOT, RIG_ROOT_VERTICES, 100f, intArrayOf(0, 1, 2), rigGrid(4, 1f))
		val glue = Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 0.25f, 0.75f), GluePair(3, 0, 0.5f, 0.5f), GluePair(1, 4, 1f / 24f, 23f / 24f)))
		val puppet = base.withDrawable(RIG_SEGMENT_TIP) { tip }.withDrawable(RIG_SEGMENT_ROOT) { root }.copy(glues = listOf(glue))
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet, withOriginal = false)))

		assertSame(puppet, lift.puppet)
		assertEquals(listOf<ChainViolation>(ChainViolation.TriangleSplitNotByWeight(RIG_SEGMENT_TIP, 1)), lift.refused.single().violations)
	}

	/** Where two copies of a vertex rest a little apart, as a MOC3's can, the copy nearer the root gives the merged vertex its place. */
	@Test
	fun theRootMostCopyPlacesASharedVertex() {
		val puppet =
			stripPuppet().withDrawable(RIG_SEGMENT_TIP) { tip ->
				val mesh = assertNotNull(tip.mesh)
				// The tip's vertex 1 is its copy of v2.
				val positions = mesh.positions.copyOf().also { values -> values[2] += 0.05f }

				tip.copy(mesh = DrawableMesh(positions, mesh.localPositions, mesh.uvs, mesh.indices))
			}
		val mesh = assertNotNull(liftSkinningChains(puppet, listOf(stripChain(puppet, withOriginal = false))).puppet.drawable(RIG_SEGMENT_ROOT).mesh)

		assertContentEquals(RIG_CANVAS, mesh.positions)
		assertContentEquals(rigUvs(), mesh.uvs)
	}

	/** The record names the list a part that was taken out stood in, when that is not the original's or the segments'. */
	@Test
	fun theRecordNamesEveryListTheChainStoodIn() {
		val base = stripPuppet()
		val puppet = base.copy(rootChildren = listOf(OrgChild.Drawable(RIG_ORIGINAL)) + base.rootChildren).withPart(RIG_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(RIG_ORIGINAL)) }
		val lift = liftSkinningChains(puppet, listOf(stripChain(puppet)))

		assertEquals(setOf<PartId?>(RIG_SKINNING_PART, null, RIG_PART), lift.lifted.single().childLists, "the segments' part, the root's list for the original, and the list the part stood in")
		assertEquals(listOf<OrgChild>(OrgChild.Part(RIG_PART)), lift.puppet.rootChildren, "the original's slot at the root goes")
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER)), lift.puppet.part(RIG_PART).children)
	}

	/** A refused chain's log account names its meshes as the rigger sees them, by id where the puppet has none, and every reason. */
	@Test
	fun aRefusedChainIsDescribedByItsMeshesAndItsReasons() {
		val gone = DrawableId("Gone")
		val refused = RefusedChain(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, gone), listOf(ChainViolation.SegmentBlendShapes(RIG_SEGMENT_ROOT), ChainViolation.GlueWrongWayRound(0)))

		assertEquals(
			"the glued meshes Strip[0], Strip[1], Gone were not merged into one mesh with bone weights: Strip0 has mesh blend shapes; glue 0 has its two meshes the wrong way round",
			describeRefusedChain(refused, stripPuppet()),
		)
	}

	/** A chain can break one rule per vertex, so its account spells out the first four reasons and counts the rest. */
	@Test
	fun aRefusedChainsAccountSpellsOutItsFirstFourReasons() {
		val reasons = (0 until 6).map { uid -> ChainViolation.CopyInTwoPairs(uid) }
		val spelledOut = "UID 0 is in more than one pair; UID 1 is in more than one pair; UID 2 is in more than one pair; UID 3 is in more than one pair"

		/**
		 * The account of a chain with the first reasons of [reasons], from its colon on.
		 *
		 * @param Int reasonCount How many reasons the chain has.
		 * @return String The reasons as the account lists them.
		 */
		fun reasonsOf(reasonCount: Int): String = describeRefusedChain(RefusedChain(listOf(RIG_SEGMENT_ROOT), reasons.take(reasonCount)), stripPuppet()).substringAfter("bone weights: ")

		assertEquals(spelledOut, reasonsOf(4), "four reasons are all spelled out")
		assertEquals("$spelledOut; and 1 more", reasonsOf(5))
		assertEquals("$spelledOut; and 2 more", reasonsOf(6))
	}

	/**
	 * Asserts that an influence's keyed offsets are the root segment's keyforms, member by member.
	 *
	 * @param SkinInfluence influence          The root segment's influence.
	 * @param IntArray      rootVertexOfMember The root segment's vertex each member is.
	 */
	private fun assertOffsetsFollowTheSegment(influence: SkinInfluence, rootVertexOfMember: IntArray) {
		val segmentGrid = rigGrid(4, 1f)
		val offsets = assertNotNull(influence.offsetGrid, "a keyed segment gives its keyforms as offsets")

		assertEquals(segmentGrid.axes.map { axis -> axis.parameterId }, offsets.axes.map { axis -> axis.parameterId })
		assertEquals(segmentGrid.cells.size, offsets.cells.size)

		for ((cellIndex, cell) in offsets.cells.withIndex()) {
			assertContentEquals(segmentGrid.cells[cellIndex].coordinate, cell.coordinate)
			assertContentEquals(rigValues(segmentGrid.cells[cellIndex].form.positionDeltas, rootVertexOfMember), cell.form.positionDeltas, "key $cellIndex")
		}
	}

	/**
	 * The puppet with one vertex of a drawable's mesh moved onto another's canvas position and UV.
	 *
	 * @param DrawableId id          The drawable.
	 * @param Int        vertexIndex The vertex to move.
	 * @param Int        ontoIndex   The vertex it lands on.
	 * @return PuppetModel The changed puppet.
	 */
	private fun PuppetModel.withVertexMovedOnto(id: DrawableId, vertexIndex: Int, ontoIndex: Int): PuppetModel =
		withDrawable(id) { drawable ->
			val mesh = assertNotNull(drawable.mesh)
			val positions = mesh.positions.copyOf()
			val uvs = mesh.uvs.copyOf()
			mesh.positions.copyInto(positions, vertexIndex * 2, ontoIndex * 2, ontoIndex * 2 + 2)
			mesh.uvs.copyInto(uvs, vertexIndex * 2, ontoIndex * 2, ontoIndex * 2 + 2)

			drawable.copy(mesh = DrawableMesh(positions, mesh.localPositions, uvs, mesh.indices))
		}

	/**
	 * The drawables a puppet's render root places, back to front.
	 *
	 * @return List<DrawableId> The drawables in render order.
	 */
	private fun PuppetModel.renderOrder(): List<DrawableId> {
		val placed = ArrayList<DrawableId>()

		/**
		 * Collects a render node's drawables in order.
		 *
		 * @param RenderNode node The node.
		 */
		fun collect(node: RenderNode) {
			when (node) {
				is RenderDrawable -> placed.add(node.id)
				is RenderGroup -> node.children.forEach(::collect)
			}
		}
		collect(renderRoot)

		return placed
	}

	/**
	 * A file's chain whose segments each carry what the hidden mesh's blend shape shows, as a lowering writes them.
	 *
	 * @param Float opacity The opacity the shape fades the strip to.
	 * @return PuppetModel The file's puppet, each segment bound to its own art as a file binds it.
	 */
	private fun fadingChain(opacity: Float = 0f): PuppetModel {
		val base = stripPuppet()
		val fades = listOf(BlendShapeBinding(RIG_PARAMETER, floatArrayOf(0f, 1f), 0, listOf(null, MeshForm(FloatArray(12), drawOrder = 420f, opacity = opacity))))
		val lift = liftSkinningChains(base, listOf(stripChain(base)))
		val session = lift.puppet.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(blendShapes = fades) }

		return asAFileHolds(lowerSkins(session, StoredChains(base, lift.puppet, lift.lifted)))
	}

	/**
	 * A segment's one blend shape with its keyed form's first coordinate moved.
	 *
	 * @param PuppetModel puppet    The file's puppet.
	 * @param DrawableId  segmentId The segment.
	 * @param Function    moved     The coordinate it becomes.
	 * @return PuppetModel The changed puppet.
	 */
	private fun withShapeMoved(puppet: PuppetModel, segmentId: DrawableId, moved: (Float) -> Float): PuppetModel =
		puppet.withDrawable(segmentId) { segment ->
			segment.copy(
				blendShapes =
					segment.blendShapes.map { binding ->
						binding.copy(forms = binding.forms.map { form -> form?.let { held -> MeshForm(held.positionDeltas.copyOf().also { deltas -> deltas[0] = moved(deltas[0]) }, held.drawOrder, held.opacity, held.multiplyColor, held.screenColor) } })
					},
			)
		}

	/** Segments that each show what the hidden mesh's blend shape shows, and move nothing, are that mesh cut by weight: the shape is the lifted drawable's. */
	@Test
	fun segmentsThatShowWhatTheOriginalsBlendShapeShowsLiftAsTheOriginal() {
		val file = fadingChain()
		val lift = liftSkinningChains(file, listOf(stripChain(file)))

		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertEquals(RIG_ORIGINAL, lift.lifted.single().originalId)
		assertEquals(listOf(0f), lift.puppet.drawable(RIG_ORIGINAL).blendShapes.map { binding -> assertNotNull(binding.forms[1]).opacity })
		// The root bone's segment is keyed, so its shape rests its vertices where its keys do, which is not its base.
		assertTrue(assertNotNull(file.drawable(RIG_SEGMENT_ROOT).blendShapes.single().forms[1]).positionDeltas.any { delta -> delta != 0f })

		// A file holds a form's positions whole, and a delta read back from one can be float steps off the one written.
		// The vertex rests at x = 200, and two steps of that from it is still the vertex at rest.
		val stepsOff = withShapeMoved(file, RIG_SEGMENT_ROOT) { delta -> delta + (Float.fromBits(200f.toRawBits() + 2) - 200f) }

		assertEquals(200f, assertNotNull(file.drawable(RIG_SEGMENT_ROOT).mesh).localPositions[0] + assertNotNull(file.drawable(RIG_SEGMENT_ROOT).blendShapes.single().forms[1]).positionDeltas[0])
		assertEquals(RIG_ORIGINAL, liftSkinningChains(stepsOff, listOf(stripChain(stepsOff))).lifted.single().originalId)
	}

	/** What the hidden mesh's blend shape shows and its segments do not is not what the file draws, so the hidden mesh is not the drawable. */
	@Test
	fun anOriginalWhoseBlendShapeItsSegmentsDoNotShowIsNotTheDrawable() {
		val file = fadingChain()
		val bare = listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).fold(file) { puppet, segmentId -> puppet.withDrawable(segmentId) { segment -> segment.copy(blendShapes = emptyList()) } }
		val lift = liftSkinningChains(bare, listOf(stripChain(bare)))

		assertEquals(emptyList(), lift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertNull(lift.lifted.single().originalId, "the chain is its segments, which do not fade")
		assertEquals(emptyList(), lift.puppet.drawable(RIG_SEGMENT_ROOT).blendShapes)

		// Shown otherwise by one segment than by the other, the chain is no one drawable.
		val unlike = file.withDrawable(RIG_SEGMENT_TIP) { tip -> tip.copy(blendShapes = fadingChain(opacity = 0.25f).drawable(RIG_SEGMENT_TIP).blendShapes) }

		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentBlendShapes(RIG_SEGMENT_TIP)), liftSkinningChains(unlike, listOf(stripChain(unlike))).refused.single().violations)
	}

	/** A blend shape that moves a bone's segment is a deformation no weight gives, whatever it shows. */
	@Test
	fun aSegmentsBlendShapeThatMovesItIsRefused() {
		val moved = withShapeMoved(fadingChain(), RIG_SEGMENT_ROOT) { delta -> delta + 2f }

		assertEquals(listOf<ChainViolation>(ChainViolation.SegmentBlendShapes(RIG_SEGMENT_ROOT)), liftSkinningChains(moved, listOf(stripChain(moved))).refused.single().violations)
	}
}