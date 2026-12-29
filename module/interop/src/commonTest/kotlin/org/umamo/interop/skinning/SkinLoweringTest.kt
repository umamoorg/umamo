package org.umamo.interop.skinning

import org.umamo.interop.DeformerField
import org.umamo.interop.DrawableField
import org.umamo.interop.EntityDiff
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.GlueDiff
import org.umamo.interop.GlueField
import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.ColorRgb
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RenderDrawable
import org.umamo.runtime.model.RenderGroup
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence
import org.umamo.runtime.model.withDerivedRenderRoot
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The lowering on the rig's strip, from both ends.  With the file at hand, a lifted chain goes back onto the file's
 * own objects, changed only where the session changed the skinned drawable.  With none, a skin is written as the
 * Skinning command writes one: the drawable hidden, a part named after it directly behind, and in the part one
 * segment per deformer, glued where they share vertices.
 */
class SkinLoweringTest {
	private val stored = stripPuppet().withDerivedRenderRoot()
	private val lift = liftSkinningChains(stored, listOf(stripChain(stored)))
	private val lifted = lift.puppet
	private val storedChains = StoredChains(stored, lifted, lift.lifted)

	/**
	 * The rig's lifted puppet with its skinned drawable changed, lowered back onto the rig.
	 *
	 * @param Function change What the skinned drawable becomes in the session.
	 * @return PuppetModel The lowered puppet.
	 */
	private fun loweredAfter(change: (Drawable) -> Drawable): PuppetModel = lowerSkins(lifted.withDrawable(RIG_ORIGINAL, change), storedChains).puppet

	/**
	 * What a model diff reports for the drawables of a lowered puppet against the rig.
	 *
	 * @param PuppetModel lowered The lowered puppet.
	 * @return Map<DrawableId, Set<DrawableField>> Each changed drawable's fields.
	 */
	private fun changedDrawables(lowered: PuppetModel): Map<DrawableId, Set<DrawableField>> =
		diffPuppetModels(stored, lowered).drawables.associate { entry -> entry.id to (entry as EntityDiff.Changed).fields }

	/**
	 * A skin with one influence's weight on one of the skinned mesh's vertices replaced.
	 *
	 * @param SkinBinding skin        The skin.
	 * @param DeformerId  deformerId  The influence's deformer.
	 * @param Int         vertexIndex The vertex.
	 * @param Float       weight      Its new weight.
	 * @return SkinBinding The changed skin.
	 */
	private fun withWeight(skin: SkinBinding, deformerId: DeformerId, vertexIndex: Int, weight: Float): SkinBinding =
		SkinBinding(
			skin.influences.map { influence ->
				if (influence.deformerId != deformerId) influence else influence.copy(weights = influence.weights.copyOf().also { weights -> weights[influence.vertices.indexOf(vertexIndex)] = weight })
			},
		)

	/** The skinned mesh's vertex that strip vertex v2 is: the lifted drawable holds the original's order. */
	private val sharedVertex = RIG_ORIGINAL_VERTICES.indexOf(2)

	@Test
	fun theLiftGivesTheRigOneSkinnedDrawable() {
		assertEquals(listOf(RIG_OTHER, RIG_ORIGINAL), lifted.drawables.map { drawable -> drawable.id })
		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), assertNotNull(lifted.drawable(RIG_ORIGINAL).skin).influences.map { influence -> influence.deformerId })
		assertEquals(listOf(RIG_PART), lifted.parts.map { part -> part.id })
	}

	@Test
	fun anUntouchedChainLowersToTheFilesOwnObjects() {
		val lowered = lowerSkins(lifted, storedChains)

		assertTrue(diffPuppetModels(stored, lowered.puppet).isEmpty, "the lowered puppet is the file's: ${diffPuppetModels(stored, lowered.puppet)}")
		assertEquals(stored.drawables.map { drawable -> drawable.id }, lowered.puppet.drawables.map { drawable -> drawable.id })
		assertEquals(stored.parts, lowered.puppet.parts)
		assertEquals(stored.rootChildren, lowered.puppet.rootChildren)
		assertEquals(stored.renderRoot, lowered.puppet.renderRoot)

		for (id in listOf(RIG_ORIGINAL, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP)) {
			assertSame(stored.drawable(id), lowered.puppet.drawable(id), "${id.raw} is the file's own object")
		}

		assertSame(stored.glues.single(), lowered.puppet.glues.single())
		assertTrue(lowered.limitedDrawableIds.isEmpty())
	}

	@Test
	fun theRecordSaysWhatTheDrawableWasWrittenAs() {
		val chain = lowerSkins(lifted, storedChains).chains.single()

		assertEquals(RIG_ORIGINAL, chain.drawableId)
		assertEquals(RIG_ORIGINAL, chain.originalId)
		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), chain.segmentIds)
		assertEquals(RIG_SKINNING_PART, chain.partId)
		assertEquals(6, chain.vertexCount)
		// Each segment's vertices in the skinned mesh's numbering, which is the original's.
		assertContentEquals(originalVerticesOf(RIG_ROOT_VERTICES), chain.segmentVertices[0])
		assertContentEquals(originalVerticesOf(RIG_TIP_VERTICES), chain.segmentVertices[1])
	}

	@Test
	fun aRenameRenamesTheHiddenMeshAlone() {
		val lowered = loweredAfter { drawable -> drawable.copy(name = "Ribbon") }

		assertEquals(mapOf(RIG_ORIGINAL to setOf(DrawableField.NAME)), changedDrawables(lowered))
		assertEquals("Ribbon", lowered.drawable(RIG_ORIGINAL).name)
		assertEquals(listOf("Strip[0]", "Strip[1]"), listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).map { id -> lowered.drawable(id).name })
		assertEquals("Strip(Skinning)", lowered.part(RIG_SKINNING_PART).name)
	}

	@Test
	fun whatIsSeenGoesToEverySegmentAndToTheHiddenMesh() {
		val lowered = loweredAfter { drawable -> drawable.copy(opacity = 0.25f, culling = true) }
		val seen = setOf(DrawableField.STATICS, DrawableField.CULLING)

		assertEquals(mapOf(RIG_ORIGINAL to seen, RIG_SEGMENT_ROOT to seen, RIG_SEGMENT_TIP to seen), changedDrawables(lowered))
		assertEquals(listOf(0.25f, 0.25f, 0.25f), listOf(RIG_ORIGINAL, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).map { id -> lowered.drawable(id).opacity })
		// The hidden mesh keeps the draw order it had before the cut, which the session never changed.
		assertEquals(500f, lowered.drawable(RIG_ORIGINAL).drawOrder)
		assertFalse(lowered.drawable(RIG_ORIGINAL).isVisible)
	}

	/** Each of the values a diff calls a drawable's statics goes where it changed, and brings none of the others. */
	@Test
	fun eachChangedStaticGoesToEveryChainObjectOnItsOwn() {
		val tint = ColorRgb(0.5f, 0.25f, 1f)
		val glow = ColorRgb(0.25f, 0f, 0f)
		val chainObjects = listOf(RIG_ORIGINAL, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP)
		val ordered = loweredAfter { drawable -> drawable.copy(drawOrder = 300f) }
		val tinted = loweredAfter { drawable -> drawable.copy(multiplyColor = tint) }
		val lit = loweredAfter { drawable -> drawable.copy(screenColor = glow) }

		assertEquals(listOf(300f, 300f, 300f), chainObjects.map { id -> ordered.drawable(id).drawOrder })
		assertEquals(listOf(tint, tint, tint), chainObjects.map { id -> tinted.drawable(id).multiplyColor })
		assertEquals(listOf(glow, glow, glow), chainObjects.map { id -> lit.drawable(id).screenColor })
		// The hidden mesh keeps the opacity and draw order it had before the cut wherever the session left them.
		assertEquals(listOf(1f, 1f), listOf(ordered, tinted).map { lowered -> lowered.drawable(RIG_ORIGINAL).opacity })
		assertEquals(listOf(500f, 500f), listOf(tinted, lit).map { lowered -> lowered.drawable(RIG_ORIGINAL).drawOrder })
		assertEquals(ColorRgb.MultiplyIdentity, ordered.drawable(RIG_SEGMENT_ROOT).multiplyColor)
	}

	@Test
	fun aHiddenDrawableHidesItsSegments() {
		val lowered = loweredAfter { drawable -> drawable.copy(isVisible = false) }

		assertEquals(mapOf(RIG_SEGMENT_ROOT to setOf(DrawableField.VISIBLE), RIG_SEGMENT_TIP to setOf(DrawableField.VISIBLE)), changedDrawables(lowered))
	}

	@Test
	fun aMovedVertexMovesEachOfItsCopies() {
		val lowered =
			loweredAfter { drawable ->
				val mesh = checkNotNull(drawable.mesh)

				drawable.copy(mesh = DrawableMesh(mesh.positions.copyOf().also { positions -> positions[sharedVertex * 2] = 3f }, mesh.localPositions, mesh.uvs, mesh.indices))
			}
		val moved = setOf(DrawableField.MESH_POSITIONS)

		assertEquals(mapOf(RIG_ORIGINAL to moved, RIG_SEGMENT_ROOT to moved, RIG_SEGMENT_TIP to moved), changedDrawables(lowered))
		// v2 is the root segment's vertex 2 and the tip's vertex 1.
		assertEquals(3f, checkNotNull(lowered.drawable(RIG_SEGMENT_ROOT).mesh).positions[2 * 2])
		assertEquals(3f, checkNotNull(lowered.drawable(RIG_SEGMENT_TIP).mesh).positions[1 * 2])
		assertSame(checkNotNull(stored.drawable(RIG_SEGMENT_ROOT).mesh).localPositions, checkNotNull(lowered.drawable(RIG_SEGMENT_ROOT).mesh).localPositions, "the base is the file's own array")
	}

	@Test
	fun aChangedWeightChangesTheGluesPairAndNothingElse() {
		val lowered =
			loweredAfter { drawable ->
				val evenly = withWeight(withWeight(checkNotNull(drawable.skin), RIG_BONE_ROOT, sharedVertex, 0.5f), RIG_BONE_TIP, sharedVertex, 0.5f)

				drawable.copy(skin = evenly)
			}
		val diff = diffPuppetModels(stored, lowered)

		assertEquals(listOf<GlueDiff>(GlueDiff.Changed(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, 0, setOf(GlueField.PAIRS))), diff.glues)
		assertTrue(diff.drawables.isEmpty() && diff.parts.isEmpty(), "only the glue: $diff")
		// The file's pair order is kept: v2 first, as the root's vertex 2 and the tip's vertex 1.
		assertEquals(listOf(listOf(2f, 1f, 0.5f, 0.5f), listOf(3f, 0f, 0.5f, 0.5f)), lowered.glues.single().pairs.map { pair -> listOf(pair.indexA.toFloat(), pair.indexB.toFloat(), pair.weightA, pair.weightB) })
		assertEquals(stored.glues.single().id, lowered.glues.single().id)
	}

	/** With the tip bone gone from the skin, what it carried is the parent's, and the parent gets a segment. */
	@Test
	fun weightLeftToTheParentIsASegmentUnderTheParent() {
		val lowered = lowerSkins(lifted.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.filter { influence -> influence.deformerId == RIG_BONE_ROOT })) }, storedChains)
		val chain = lowered.chains.single()
		val parentSegment = lowered.puppet.drawable(chain.segmentIds[0])

		assertEquals(listOf(DrawableId("Strip2"), RIG_SEGMENT_ROOT), chain.segmentIds)
		assertEquals(RIG_HEAD, parentSegment.parentDeformerId)
		assertEquals("Strip[0]", parentSegment.name)
		assertEquals(RIG_ORIGINAL, parentSegment.textureSourceId, "a segment the file does not hold samples the art through the drawable")
		assertNull(lowered.puppet.drawable(RIG_SEGMENT_ROOT).textureSourceId, "and one it holds is bound as the file binds it")
		assertNull(lowered.puppet.drawables.firstOrNull { drawable -> drawable.id == RIG_SEGMENT_TIP }, "the tip bone's segment is gone")
		// It holds what the tip held, v2 to v5 in the skinned mesh's order, on the drawable's own base and keyforms.
		assertContentEquals(intArrayOf(0, 1, 2, 3), chain.segmentVertices[0])
		assertContentEquals(pairsAt(checkNotNull(stored.drawable(RIG_ORIGINAL).mesh).localPositions, intArrayOf(0, 1, 2, 3)), checkNotNull(parentSegment.mesh).localPositions)
		assertEquals(3, assertNotNull(parentSegment.geometryGrid).cells.size)
		// The glue runs from the parent's segment to the bone's: a pair's A weight is the bone's share, its B weight the parent's.
		val glue = lowered.puppet.glues.single()
		assertEquals(chain.segmentIds, listOf(glue.meshA, glue.meshB))
		assertEquals(mapOf(2 to (0.5f to 0.5f), 3 to (0.75f to 0.25f)), glue.pairs.associate { pair -> chain.segmentVertices[0][pair.indexA] to (pair.weightA to pair.weightB) })
		// Its triangles are the ones the mesh draws first, so it stands behind the root bone's segment, where the tip's stood.
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(RIG_SEGMENT_ROOT), OrgChild.Drawable(chain.segmentIds[0])), lowered.puppet.part(RIG_SKINNING_PART).children)
		assertTrue(lowered.limitedDrawableIds.isEmpty())
	}

	@Test
	fun aDrawableWhoseSkinHoldsNothingIsAPlainMeshAgain() {
		val lowered = lowerSkins(lifted.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(emptyList())) }, storedChains)

		assertTrue(lowered.chains.isEmpty())
		assertEquals(listOf(RIG_OTHER, RIG_ORIGINAL), lowered.puppet.drawables.map { drawable -> drawable.id })
		assertNull(lowered.puppet.drawable(RIG_ORIGINAL).skin)
		assertTrue(lowered.puppet.drawable(RIG_ORIGINAL).isVisible, "it is the shown drawable the session has")
	}

	@Test
	fun aPuppetWithNoSkinIsHandedBackAsItIs() {
		assertSame(stored, lowerSkins(stored, storedChains).puppet)
	}

	@Test
	fun aDrawableMovedToAnotherListTakesItsChainAlong() {
		val moved =
			lifted
				.withPart(RIG_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(RIG_ORIGINAL)) }
				.copy(rootChildren = lifted.rootChildren + OrgChild.Drawable(RIG_ORIGINAL))
		val lowered = lowerSkins(moved, storedChains).puppet

		assertEquals(listOf(OrgChild.Part(RIG_PART), OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(RIG_SKINNING_PART)), lowered.rootChildren)
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(RIG_OTHER)), lowered.part(RIG_PART).children)
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(RIG_SEGMENT_ROOT), OrgChild.Drawable(RIG_SEGMENT_TIP)), lowered.part(RIG_SKINNING_PART).children)
	}

	@Test
	fun aSegmentWhoseIdTheSessionGaveAwayIsRenamed() {
		val taker = lifted.drawable(RIG_OTHER).copy(id = RIG_SEGMENT_ROOT, maskedBy = emptyList())
		val session = lifted.copy(drawables = lifted.drawables + taker).withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(RIG_SEGMENT_ROOT)) }
		val lowered = lowerSkins(session, storedChains)

		assertEquals(listOf(DrawableId("Strip2"), RIG_SEGMENT_TIP), lowered.chains.single().segmentIds)
		assertEquals(RIG_HEAD, lowered.puppet.drawable(RIG_SEGMENT_ROOT).parentDeformerId, "the id is the session's drawable's")
		assertEquals(RIG_BONE_ROOT, lowered.puppet.drawable(DrawableId("Strip2")).parentDeformerId)
		assertEquals(1, lowered.puppet.drawables.count { drawable -> drawable.id == RIG_SEGMENT_ROOT })
		// It is the file's own segment that goes on under the new id, so an export renames it and writes nothing else of it.
		assertEquals(mapOf(RIG_SEGMENT_ROOT to DrawableId("Strip2")), lowered.renamedDrawableIds)
		assertEquals("Strip[0]", lowered.puppet.drawable(DrawableId("Strip2")).name)
		assertSame(checkNotNull(stored.drawable(RIG_SEGMENT_ROOT).mesh), lowered.puppet.drawable(DrawableId("Strip2")).mesh)
		val renamedFile = assertNotNull(lowered.stored).stored
		assertEquals(listOf(DrawableId("Strip2"), RIG_SEGMENT_TIP), renamedFile.glues.single().let { glue -> listOf(glue.meshA, glue.meshB) }, "the file's glue follows its segment")
		assertEquals(listOf(DrawableId("Strip2"), RIG_SEGMENT_TIP), renamedFile.drawable(RIG_OTHER).maskedBy, "and so does a mask that named it")
		assertTrue(diffPuppetModels(renamedFile, lowered.puppet).drawables.all { entry -> entry.id == RIG_SEGMENT_ROOT }, "set against the renamed file, only the session's new drawable differs")
		assertEquals(listOf(RIG_PART), diffPuppetModels(renamedFile, lowered.puppet).parts.map { entry -> entry.id }, "and the one list the session put it in")
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(DrawableId("Strip2")), OrgChild.Drawable(RIG_SEGMENT_TIP)), renamedFile.part(RIG_SKINNING_PART).children)
	}

	/** A part the lift took out, whose id the session gave to a part of its own, goes back under another id. */
	@Test
	fun aPartWhoseIdTheSessionGaveAwayIsRenamed() {
		val taker = Part(id = RIG_SKINNING_PART, name = "Mine", children = emptyList())
		val session = lifted.copy(parts = lifted.parts + taker).withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Part(RIG_SKINNING_PART)) }
		val lowered = lowerSkins(session, storedChains)
		val renamed = PartId("Strip_Skinning2")

		assertEquals(mapOf(RIG_SKINNING_PART to renamed), lowered.renamedPartIds)
		assertEquals(renamed, lowered.chains.single().partId)
		assertEquals("Strip(Skinning)", lowered.puppet.part(renamed).name, "the file's part, under its new id")
		assertEquals("Mine", lowered.puppet.part(RIG_SKINNING_PART).name)
		assertEquals(emptyList(), lowered.puppet.part(RIG_SKINNING_PART).children)
	}

	/** A skinned drawable moved past its neighbor in its own list takes its chain there: the file's order no longer says where it stands. */
	@Test
	fun aChainMovedWithinItsListStandsWhereTheSessionPutIt() {
		val moved = lifted.withPart(RIG_PART) { part -> part.copy(children = part.children.reversed()) }.withDerivedRenderRoot()

		assertEquals(listOf<OrgChild>(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER)), lifted.part(RIG_PART).children)
		assertEquals(
			listOf(OrgChild.Drawable(RIG_OTHER), OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(RIG_SKINNING_PART)),
			lowerSkins(moved, storedChains).puppet.part(RIG_PART).children,
			"the hidden mesh and the part of segments stand where the drawable does",
		)
	}

	/** Two chains in one list, swapped by the session: each chain's objects stand as the file has them, and the chains as the session has them. */
	@Test
	fun twoChainsSwappedInTheirListStandAsTheSessionHasThem() {
		val rootTwin = DrawableId("Twin0")
		val tipTwin = DrawableId("Twin1")
		val twinOriginal = DrawableId("Twin")
		val twinPart = PartId("Twin_Skinning")
		val twinGlue = Glue(rootTwin, tipTwin, stored.glues.single().pairs)
		val both =
			stored
				.copy(
					drawables =
						stored.drawables +
							stored.drawable(RIG_SEGMENT_TIP).copy(id = tipTwin, name = "Twin[1]") +
							stored.drawable(RIG_SEGMENT_ROOT).copy(id = rootTwin, name = "Twin[0]") +
							stored.drawable(RIG_ORIGINAL).copy(id = twinOriginal, name = "Twin"),
					parts = stored.parts + stored.part(RIG_SKINNING_PART).copy(id = twinPart, children = listOf(OrgChild.Drawable(rootTwin), OrgChild.Drawable(tipTwin))),
					glues = stored.glues + twinGlue,
				).withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(twinOriginal) + OrgChild.Part(twinPart)) }
				.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = emptyList()) }
				.withDerivedRenderRoot()
		val twinChain = SegmentChain(listOf(rootTwin, tipTwin), listOf(twinGlue), ChainOriginal(twinOriginal, listOf(originalVerticesOf(RIG_ROOT_VERTICES), originalVerticesOf(RIG_TIP_VERTICES))))
		val bothLift = liftSkinningChains(both, listOf(stripChain(both), twinChain))
		val bothChains = StoredChains(both, bothLift.puppet, bothLift.lifted)
		val entries = listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(RIG_OTHER), OrgChild.Drawable(twinOriginal))
		val swapped = bothLift.puppet.withPart(RIG_PART) { part -> part.copy(children = entries.reversed()) }.withDerivedRenderRoot()

		assertEquals(emptyList(), bothLift.refused)
		assertEquals(entries, bothLift.puppet.part(RIG_PART).children)
		assertEquals(both.part(RIG_PART).children, lowerSkins(bothLift.puppet, bothChains).puppet.part(RIG_PART).children, "untouched, the list is the file's")
		assertEquals(
			listOf(OrgChild.Drawable(twinOriginal), OrgChild.Part(twinPart), OrgChild.Drawable(RIG_OTHER), OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(RIG_SKINNING_PART)),
			lowerSkins(swapped, bothChains).puppet.part(RIG_PART).children,
		)
	}

	/** Segments stand in their part in the order the mesh draws their triangles: redrawn the other way round, the tip's stands in front. */
	@Test
	fun segmentsRedrawnInAnotherOrderStandAsTheMeshDrawsThem() {
		val redrawn =
			lowerSkins(
				lifted.withDrawable(RIG_ORIGINAL) { drawable ->
					val mesh = checkNotNull(drawable.mesh)

					drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices.copyOfRange(6, 12) + mesh.indices.copyOfRange(0, 6)))
				},
				storedChains,
			).puppet

		// The lifted mesh draws the tip's two triangles and then the root's; here the root's come first.
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(RIG_SEGMENT_TIP), OrgChild.Drawable(RIG_SEGMENT_ROOT)), redrawn.part(RIG_SKINNING_PART).children)
		assertEquals(listOf(RIG_OTHER, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, RIG_ORIGINAL), redrawn.drawables.map { drawable -> drawable.id }, "back to front among the drawables")
		assertEquals(stored.part(RIG_SKINNING_PART).children, lowerSkins(lifted, storedChains).puppet.part(RIG_SKINNING_PART).children, "drawn as lifted, the file's order stands")
	}

	@Test
	fun aMaskThatNamedTheDrawableNamesItsSegments() {
		val lowered = lowerSkins(lifted, storedChains).puppet

		assertEquals(listOf(RIG_ORIGINAL), lifted.drawable(RIG_OTHER).maskedBy)
		assertSame(stored.drawable(RIG_OTHER).maskedBy, lowered.drawable(RIG_OTHER).maskedBy, "the file's own list")

		val third = DrawableId("Third")
		val session = lifted.withDrawable(RIG_OTHER) { drawable -> drawable.copy(maskedBy = listOf(third, RIG_ORIGINAL)) }
		assertEquals(listOf(third, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), lowerSkins(session, storedChains).puppet.drawable(RIG_OTHER).maskedBy)
	}

	@Test
	fun aMaskOnTheDrawableGoesToEverySegmentAndTheHiddenMesh() {
		val lowered = loweredAfter { drawable -> drawable.copy(maskedBy = listOf(RIG_OTHER)) }
		val masked = setOf(DrawableField.MASKED_BY)

		assertEquals(mapOf(RIG_ORIGINAL to masked, RIG_SEGMENT_ROOT to masked, RIG_SEGMENT_TIP to masked), changedDrawables(lowered))
	}

	/** A chain whose hidden mesh is out of step lifts as its root segment, and lowers with no hidden mesh made. */
	@Test
	fun aChainWithNoOriginalIsWrittenWithNone() {
		val rootLift = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false)))
		val record = rootLift.lifted.single()
		val lowered = lowerSkins(rootLift.puppet, StoredChains(stored, rootLift.puppet, rootLift.lifted))

		assertEquals(RIG_SEGMENT_ROOT, record.drawableId)
		assertNull(lowered.chains.single().originalId)
		assertTrue(diffPuppetModels(stored, lowered.puppet).isEmpty, "the lowered puppet is the file's: ${diffPuppetModels(stored, lowered.puppet)}")
		assertEquals(stored.parts, lowered.puppet.parts)
		assertSame(stored.drawable(RIG_ORIGINAL), lowered.puppet.drawable(RIG_ORIGINAL), "the stale hidden mesh is left as it is")
	}

	/** A chain with no hidden mesh is shown under its first segment's name, so that segment takes a rename. */
	@Test
	fun aRenameOfAChainWithNoHiddenMeshGoesToItsFirstSegment() {
		val rootLift = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false)))
		val renamed = rootLift.puppet.withDrawable(RIG_SEGMENT_ROOT) { drawable -> drawable.copy(name = "Ribbon") }
		val lowered = lowerSkins(renamed, StoredChains(stored, rootLift.puppet, rootLift.lifted)).puppet
		val again = liftSkinningChains(lowered, listOf(stripChain(lowered, withOriginal = false)))

		assertEquals(emptyList(), again.refused)
		assertEquals("Ribbon", again.puppet.drawable(RIG_SEGMENT_ROOT).name, "read again, the drawable has the name the session gave it")
		assertEquals(mapOf(RIG_SEGMENT_ROOT to setOf(DrawableField.NAME)), changedDrawables(lowered), "and nothing else of the file changed")
		assertEquals("Ribbon", lowered.drawable(RIG_SEGMENT_ROOT).name, "the drawable kept the segment's id, so the name is written as it is")
	}

	/** A chain that took its part's id reads its name from its first segment's without the mark, so a rename is written with it. */
	@Test
	fun aRenameOfAChainNamedByItsPartIsWrittenWithTheFirstSegmentsMark() {
		val baked = stored.copy(drawables = stored.drawables.filterNot { drawable -> drawable.id == RIG_ORIGINAL }).withPart(RIG_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(RIG_ORIGINAL)) }
		val bakedLift = liftSkinningChains(baked, listOf(stripChain(baked, withOriginal = false)))
		val untouched = lowerSkins(bakedLift.puppet, StoredChains(baked, bakedLift.puppet, bakedLift.lifted)).puppet
		val renamed = bakedLift.puppet.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(name = "Ribbon") }
		val lowered = lowerSkins(renamed, StoredChains(baked, bakedLift.puppet, bakedLift.lifted)).puppet
		val again = liftSkinningChains(lowered, listOf(stripChain(lowered, withOriginal = false)))

		assertEquals(RIG_ORIGINAL, bakedLift.lifted.single().drawableId, "the merged drawable took the id its part names")
		assertEquals("Strip", bakedLift.puppet.drawable(RIG_ORIGINAL).name)
		assertTrue(diffPuppetModels(baked, untouched).isEmpty, "a drawable the session did not rename lowers to the file")
		assertEquals(listOf("Ribbon[0]", "Strip[1]"), listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).map { id -> lowered.drawable(id).name })
		assertEquals("Ribbon", again.puppet.drawable(RIG_ORIGINAL).name, "read again, the drawable has the name the session gave it")

		// A first segment named as its own id is read as a bake's, which has no names, so the mark is what tells a
		// drawable the session named that way apart.
		val namedAsTheSegment = bakedLift.puppet.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(name = RIG_SEGMENT_ROOT.raw) }
		val loweredAsTheSegment = lowerSkins(namedAsTheSegment, StoredChains(baked, bakedLift.puppet, bakedLift.lifted)).puppet
		val againAsTheSegment = liftSkinningChains(loweredAsTheSegment, listOf(stripChain(loweredAsTheSegment, withOriginal = false)))

		assertEquals(RIG_SEGMENT_ROOT.raw, againAsTheSegment.puppet.drawable(RIG_ORIGINAL).name)
	}

	/** With a segment under no deformer listed first, the drawable is the first segment a deformer holds, and that one takes a rename. */
	@Test
	fun aRenameGoesToTheFirstSegmentADeformerHolds() {
		val resting =
			stored.withDrawable(RIG_SEGMENT_ROOT) { drawable ->
				val mesh = assertNotNull(drawable.mesh)

				drawable.copy(parentDeformerId = null, geometryGrid = null, mesh = DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, mesh.indices))
			}
		val restingLift = liftSkinningChains(resting, listOf(stripChain(resting, withOriginal = false)))
		val renamed = restingLift.puppet.withDrawable(RIG_SEGMENT_TIP) { drawable -> drawable.copy(name = "Ribbon") }
		val lowered = lowerSkins(renamed, StoredChains(resting, restingLift.puppet, restingLift.lifted)).puppet
		val again = liftSkinningChains(lowered, listOf(stripChain(lowered, withOriginal = false)))

		assertEquals(RIG_SEGMENT_TIP, restingLift.lifted.single().drawableId, "the drawable is the segment its one bone holds")
		assertEquals(listOf("Strip[0]", "Ribbon"), listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).map { id -> lowered.drawable(id).name })
		assertEquals("Ribbon", again.puppet.drawable(RIG_SEGMENT_TIP).name)
	}

	/** A part the lift could not take out keeps its segments' drawable in it, and takes the segments back. */
	@Test
	fun aChainWhosePartStayedGoesBackIntoIt() {
		val keyed = stored.withPart(RIG_SKINNING_PART) { part -> part.copy(isVisible = false) }.withDerivedRenderRoot()
		val keptLift = liftSkinningChains(keyed, listOf(stripChain(keyed)))
		val lowered = lowerSkins(keptLift.puppet, StoredChains(keyed, keptLift.puppet, keptLift.lifted))

		assertNull(keptLift.lifted.single().removedPartId)
		assertTrue(diffPuppetModels(keyed, lowered.puppet).isEmpty, "the lowered puppet is the file's: ${diffPuppetModels(keyed, lowered.puppet)}")
		assertEquals(keyed.parts, lowered.puppet.parts)
		assertEquals(RIG_SKINNING_PART, lowered.chains.single().partId)
	}

	/** A deformer the file keeps under the part the lift took out goes back under it, unless the session moved it. */
	@Test
	fun aDeformerTheLiftMovedGoesBackUnderItsPart() {
		val filed = stored.copy(deformers = stored.deformers.map { deformer -> if (deformer.id == RIG_BONE_END) rigBone(RIG_BONE_END, RIG_BONE_TIP, RIG_SKINNING_PART) else deformer })
		val filedLift = liftSkinningChains(filed, listOf(stripChain(filed)))
		val filedChains = StoredChains(filed, filedLift.puppet, filedLift.lifted)
		val elsewhere = PartId("Elsewhere")

		assertEquals(RIG_PART, filedLift.puppet.deformerById.getValue(RIG_BONE_END).partId)
		assertTrue(diffPuppetModels(filed, lowerSkins(filedLift.puppet, filedChains).puppet).isEmpty)

		val session = filedLift.puppet.copy(deformers = filedLift.puppet.deformers.map { deformer -> if (deformer.id == RIG_BONE_END) rigBone(RIG_BONE_END, RIG_BONE_TIP, elsewhere) else deformer })
		val diff = diffPuppetModels(filed, lowerSkins(session, filedChains).puppet)
		assertEquals(listOf<EntityDiff<DeformerId, DeformerField>>(EntityDiff.Changed(RIG_BONE_END, setOf(DeformerField.PART))), diff.deformers)
	}

	@Test
	fun aSkinNoFileHoldsIsWrittenAsTheEditorWritesOne() {
		val lowered = lowerSkins(lifted)
		val chain = lowered.chains.single()
		val part = PartId("Strip_Skinning")

		// The drawable itself is the hidden mesh, and its segments are numbered up from its id.
		assertEquals(RIG_ORIGINAL, chain.originalId)
		assertEquals(listOf(DrawableId("Strip2"), DrawableId("Strip3")), chain.segmentIds)
		assertEquals(part, chain.partId)
		assertFalse(lowered.puppet.drawable(RIG_ORIGINAL).isVisible)
		assertNull(lowered.puppet.drawable(RIG_ORIGINAL).skin)
		assertEquals(listOf("Strip[0]", "Strip[1]"), chain.segmentIds.map { id -> lowered.puppet.drawable(id).name })
		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), chain.segmentIds.map { id -> lowered.puppet.drawable(id).parentDeformerId })
		assertTrue(chain.segmentIds.all { id -> lowered.puppet.drawable(id).isVisible && lowered.puppet.drawable(id).opacity == 0.5f })
		// The part stands directly after the hidden mesh, named after it, and holds the segments.
		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(part), OrgChild.Drawable(RIG_OTHER)), lowered.puppet.part(RIG_PART).children)
		assertEquals("Strip(Skinning)", lowered.puppet.part(part).name)
		assertEquals(chain.segmentIds.map { id -> OrgChild.Drawable(id) }, lowered.puppet.part(part).children)
		// One glue, root to tip, under the command's id, with the file's weights on each shared vertex.
		val glue = lowered.puppet.glues.single()
		assertEquals("Glue_0_1_", glue.id)
		assertEquals(chain.segmentIds, listOf(glue.meshA, glue.meshB))
		assertEquals(1f, glue.intensity)
		assertEquals(
			mapOf(RIG_ORIGINAL_VERTICES.indexOf(2) to (0.25f to 0.75f), RIG_ORIGINAL_VERTICES.indexOf(3) to (0.5f to 0.5f)),
			glue.pairs.associate { pair -> chain.segmentVertices[0][pair.indexA] to (pair.weightA to pair.weightB) },
		)
		// Back to front, as an import lists what it reads: the last segment first and the hidden mesh last.
		assertEquals(listOf(RIG_OTHER, DrawableId("Strip3"), DrawableId("Strip2"), RIG_ORIGINAL), lowered.puppet.drawables.map { drawable -> drawable.id })
		assertEquals(listOf(DrawableId("Strip2"), DrawableId("Strip3")), lowered.puppet.drawable(RIG_OTHER).maskedBy)
		assertTrue(lowered.puppet.drawables.none { drawable -> drawable.skin != null })
	}

	/** Lowered with no file, the segments are the file's own meshes, each vertex found through the skinned mesh. */
	@Test
	fun aSkinNoFileHoldsLowersToTheSegmentsItWasLiftedFrom() {
		val lowered = lowerSkins(lifted)
		val chain = lowered.chains.single()

		for ((segmentIndex, storedId) in listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).withIndex()) {
			val storedMesh = checkNotNull(stored.drawable(storedId).mesh)
			val loweredSegment = lowered.puppet.drawable(chain.segmentIds[segmentIndex])
			val loweredMesh = checkNotNull(loweredSegment.mesh)
			val storedVertices = lift.lifted.single().segmentVertices[segmentIndex]
			val place = IntArray(storedVertices.size) { vertexIndex -> chain.segmentVertices[segmentIndex].indexOf(storedVertices[vertexIndex]) }

			assertContentEquals(storedMesh.positions, pairsAt(loweredMesh.positions, place), "${storedId.raw}: canvas positions")
			assertContentEquals(storedMesh.localPositions, pairsAt(loweredMesh.localPositions, place), "${storedId.raw}: base positions")
			assertContentEquals(storedMesh.uvs, pairsAt(loweredMesh.uvs, place), "${storedId.raw}: UVs")
			assertEquals(storedMesh.indices.size, loweredMesh.indices.size, "${storedId.raw}: triangles")
			assertEquals(stored.drawable(storedId).geometryGrid?.cells?.size, loweredSegment.geometryGrid?.cells?.size, "${storedId.raw}: keyform cells")
		}
	}

	@Test
	fun aSecondSkinsGlueTakesTheCounter() {
		val lowered = lowerSkins(withBand(lifted))

		assertEquals(listOf<String?>("Glue_0_1_", "Glue_0_1_2"), lowered.puppet.glues.map { glue -> glue.id })
		assertEquals(listOf(PartId("Strip_Skinning"), PartId("Band7_Skinning")), lowered.chains.map { chain -> chain.partId })
		// A segment's id is its drawable's with the number counted up.
		assertEquals(listOf(DrawableId("Band8"), DrawableId("Band9")), lowered.chains[1].segmentIds)
		assertEquals(listOf("Band[0]", "Band[1]"), lowered.chains[1].segmentIds.map { id -> lowered.puppet.drawable(id).name })
	}

	@Test
	fun anIdIsCountedUpFromItsNumberKeepingItsWidth() {
		val held = (112..136).mapTo(HashSet()) { number -> "ArtMesh$number" }
		assertEquals("ArtMesh137", nextNumberedId("ArtMesh111") { candidate -> candidate in held })

		val hair = hashSetOf("D_HAIR_BACK_01", "D_HAIR_BACK_02", "D_HAIR_BACK_03", "D_HAIR_BACK_04", "D_HAIR_BACK_05", "D_HAIR_BACK_06", "D_HAIR_BACK_10")
		val given = List(4) { nextNumberedId("D_HAIR_BACK_00") { candidate -> candidate in hair }.also(hair::add) }
		assertEquals(listOf("D_HAIR_BACK_07", "D_HAIR_BACK_08", "D_HAIR_BACK_09", "D_HAIR_BACK_11"), given)
		assertEquals("Hair2", nextNumberedId("Hair") { false })
		assertEquals("Mesh100", nextNumberedId("Mesh99") { false })
	}

	/** A merged chain named after its part samples through a segment only its file holds, and no new segment takes that id. */
	@Test
	fun aNewSegmentPassesOverAnIdArtIsKeyedBy() {
		val keyed = lifted.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(textureSourceId = DrawableId("Strip2")) }
		val lowered = lowerSkins(keyed)

		assertEquals(listOf(DrawableId("Strip3"), DrawableId("Strip4")), lowered.chains.single().segmentIds)
		assertEquals(listOf<DrawableId?>(DrawableId("Strip2"), DrawableId("Strip2")), lowered.chains.single().segmentIds.map { id -> lowered.puppet.drawable(id).textureSourceId }, "each still samples through it")
	}

	/** A bake rounds each copy of a shared vertex in its own bone's space, and its segments written to a CMO3 rest on the merged mesh. */
	@Test
	fun aBakesSegmentsRestWhereTheMergedMeshDoes() {
		val baked =
			stored.withDrawable(RIG_SEGMENT_TIP) { drawable ->
				val mesh = assertNotNull(drawable.mesh)

				drawable.copy(mesh = DrawableMesh(FloatArray(mesh.positions.size) { componentIndex -> mesh.positions[componentIndex] + 0.03f }, mesh.localPositions, mesh.uvs, mesh.indices))
			}
		val bakedLift = liftSkinningChains(baked, listOf(stripChain(baked, withOriginal = false)))
		val record = bakedLift.lifted.single()
		val merged = assertNotNull(bakedLift.puppet.drawable(record.drawableId).mesh).positions
		val resting = StoredChains(baked, bakedLift.puppet, bakedLift.lifted).withSegmentsOnTheMergedMesh()

		for ((segmentIndex, segmentId) in record.segmentIds.withIndex()) {
			val mesh = assertNotNull(resting.stored.drawable(segmentId).mesh)

			assertContentEquals(rigValues(merged, record.segmentVertices[segmentIndex]), mesh.positions, "${segmentId.raw} rests on the merged mesh")
			assertSame(assertNotNull(baked.drawable(segmentId).mesh).localPositions, mesh.localPositions, "and keeps its base in its bone's space")
		}

		assertFalse(assertNotNull(baked.drawable(RIG_SEGMENT_TIP).mesh).positions.contentEquals(assertNotNull(resting.stored.drawable(RIG_SEGMENT_TIP).mesh).positions), "the tip's copies moved")
		assertSame(baked.drawable(RIG_SEGMENT_ROOT), resting.stored.drawable(RIG_SEGMENT_ROOT), "a segment already there is left as it is")
		assertSame(baked.drawable(RIG_OTHER), resting.stored.drawable(RIG_OTHER))
		assertSame(bakedLift.puppet, resting.lifted)
	}

	/** A segment under no deformer is listed first, so the merge takes its vertices' places and it is the others that move. */
	@Test
	fun aSegmentUnderNoDeformerIsWhereTheOthersComeToRest() {
		val baked =
			stored.withDrawable(RIG_SEGMENT_ROOT) { drawable ->
				val mesh = assertNotNull(drawable.mesh)

				drawable.copy(parentDeformerId = null, geometryGrid = null, mesh = DrawableMesh.withLocalEqualToCanvas(FloatArray(mesh.positions.size) { componentIndex -> mesh.positions[componentIndex] + 0.03f }, mesh.uvs, mesh.indices))
			}
		val bakedLift = liftSkinningChains(baked, listOf(stripChain(baked, withOriginal = false)))
		assertEquals(emptyList(), bakedLift.refused.map { chain -> chain.violations.map { violation -> violation.description } })

		val resting = StoredChains(baked, bakedLift.puppet, bakedLift.lifted).withSegmentsOnTheMergedMesh()
		val root = assertNotNull(resting.stored.drawable(RIG_SEGMENT_ROOT).mesh)
		val tip = assertNotNull(resting.stored.drawable(RIG_SEGMENT_TIP).mesh)

		assertSame(baked.drawable(RIG_SEGMENT_ROOT), resting.stored.drawable(RIG_SEGMENT_ROOT), "the segment under no deformer stays")
		// v2 is the root segment's vertex 2 and the tip's vertex 1; v3 is the root's vertex 3 and the tip's vertex 0.
		assertContentEquals(rigValues(root.positions, intArrayOf(3, 2)), rigValues(tip.positions, intArrayOf(0, 1)), "and the tip's copies rest on its")
	}

	/**
	 * A chain with no hidden mesh is opened resting where its skin draws it: a loader moves the base of each vertex its
	 * parent, which is no deformer, holds no weight on.  A copy the parent's segment holds at no weight is one of
	 * those, and it is written at its canvas position, which that move leaves alone, so an untouched session still
	 * lowers to the file's own objects.
	 */
	@Test
	fun aBaseMovedWhereNoParentHoldsWeightIsNoChangeToAFilesChain() {
		val file = fileWithACopyNoParentHoldsWeightOn()
		val fileLift = liftSkinningChains(file, listOf(stripChain(file, withOriginal = false)))
		val record = fileLift.lifted.single()
		val merged = fileLift.puppet.drawable(record.drawableId)
		val skin = assertNotNull(merged.skin)
		val mesh = assertNotNull(merged.mesh)
		val unheld = (0 until mesh.vertexCount).filter { vertexIndex -> skin.parentWeightAt(vertexIndex) == 0f }
		val rested =
			fileLift.puppet.withDrawable(record.drawableId) { drawable ->
				drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions.copyOf().also { base -> unheld.forEach { vertexIndex -> base[vertexIndex * 2] += 0.25f } }, mesh.uvs, mesh.indices))
			}
		val lowered = lowerSkins(rested, StoredChains(file, fileLift.puppet, fileLift.lifted)).puppet

		assertEquals(emptyList(), fileLift.refused.map { refused -> refused.violations.map { violation -> violation.description } })
		assertEquals(3, unheld.size, "v2, which the parent's segment holds a copy of, and the tip's own v4 and v5")
		assertTrue(diffPuppetModels(file, lowered).isEmpty, "the lowered puppet is the file's: ${diffPuppetModels(file, lowered)}")
		assertSame(file.drawable(RIG_SEGMENT_ROOT), lowered.drawable(RIG_SEGMENT_ROOT), "the parent's segment is the file's own object")
	}

	/**
	 * The rig as a file that holds what no parent keeps of the strip: its root segment under no deformer, resting on
	 * its canvas mesh, with v2 welded at 1 and 0, so the tip bone carries v2 whole and the root segment holds a copy
	 * of it at no weight.
	 *
	 * @return PuppetModel The file's puppet.
	 */
	private fun fileWithACopyNoParentHoldsWeightOn(): PuppetModel =
		stored
			.withDrawable(RIG_SEGMENT_ROOT) { drawable ->
				val mesh = assertNotNull(drawable.mesh)

				drawable.copy(parentDeformerId = null, geometryGrid = null, mesh = DrawableMesh.withLocalEqualToCanvas(mesh.positions, mesh.uvs, mesh.indices))
			}.copy(glues = listOf(Glue(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, listOf(GluePair(2, 1, 1f, 0f), GluePair(3, 0, 0.5f, 0.5f)))))

	/**
	 * A parent's copy at no weight is written on the canvas only where nothing else says where it rests.  Beside a
	 * hidden mesh it keeps that mesh's base, which the merge holds the parent's segment to.  Under a deformer it keeps
	 * the drawable's own, which is in that deformer's space where a canvas position is not.
	 */
	@Test
	fun aParentsCopyAtNoWeightKeepsTheBaseAHiddenMeshOrADeformerGivesIt() {
		// A skin no file holds, on a drawable under no deformer whose base is 300 off its canvas mesh.  The root bone
		// carries v0 to v3 whole and the parent keeps v4 and v5, so each takes a copy at no weight to draw the middle.
		val bare =
			lifted.withDrawable(RIG_ORIGINAL) { drawable ->
				val root = checkNotNull(drawable.skin).influences[0]

				drawable.copy(parentDeformerId = null, skin = SkinBinding(listOf(root.copy(weights = FloatArray(root.memberCount) { 1f }))))
			}
		val besideAHiddenMesh = lowerSkins(bare)
		val chain = besideAHiddenMesh.chains.single()
		val parents = besideAHiddenMesh.puppet.drawable(chain.segmentIds[0])

		assertEquals(RIG_ORIGINAL, chain.originalId)
		assertNull(parents.parentDeformerId)
		assertTrue(besideAHiddenMesh.puppet.glues.single().pairs.any { pair -> pair.weightB == 0f }, "the parent's segment holds a copy at no weight")
		assertContentEquals(pairsAt(checkNotNull(bare.drawable(RIG_ORIGINAL).mesh).localPositions, chain.segmentVertices[0]), checkNotNull(parents.mesh).localPositions, "every vertex of it on the hidden mesh's base")

		// A chain with no hidden mesh, its merged drawable put under the head bone in the session, with its base in
		// that bone's space.
		val file = fileWithACopyNoParentHoldsWeightOn()
		val fileLift = liftSkinningChains(file, listOf(stripChain(file, withOriginal = false)))
		val mergedId = fileLift.lifted.single().drawableId
		val underTheHead =
			fileLift.puppet.withDrawable(mergedId) { drawable ->
				val mesh = checkNotNull(drawable.mesh)

				drawable.copy(parentDeformerId = RIG_HEAD, mesh = DrawableMesh(mesh.positions, FloatArray(mesh.positions.size) { componentIndex -> mesh.positions[componentIndex] + if (componentIndex % 2 == 0) 300f else 0f }, mesh.uvs, mesh.indices))
			}
		val underADeformer = lowerSkins(underTheHead, StoredChains(file, fileLift.puppet, fileLift.lifted))
		val headChain = underADeformer.chains.single()
		val headsPlace = headChain.segmentIds.indexOfFirst { segmentId -> underADeformer.puppet.drawable(segmentId).parentDeformerId == RIG_HEAD }
		val heads = underADeformer.puppet.drawable(headChain.segmentIds[headsPlace])

		assertNull(headChain.originalId, "the file's chain has no hidden mesh, and none is made")
		assertTrue(underADeformer.puppet.glues.any { glue -> glue.meshA == heads.id && glue.pairs.any { pair -> pair.weightB == 0f } }, "the head's segment holds a copy at no weight")
		assertContentEquals(pairsAt(checkNotNull(underTheHead.drawable(mergedId).mesh).localPositions, headChain.segmentVertices[headsPlace]), checkNotNull(heads.mesh).localPositions, "every vertex of it in the head bone's space")
	}

	/** The skin lists the tip bone first, and its segments are still listed root first, the glue running from the root bone's. */
	@Test
	fun theSegmentNearerTheRootIsListedFirstAndIsTheGluesMeshA() {
		val reversed = lifted.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.reversed())) }
		val lowered = lowerSkins(reversed)
		val glue = lowered.puppet.glues.single()

		assertEquals(listOf<DeformerId?>(RIG_BONE_ROOT, RIG_BONE_TIP), lowered.chains.single().segmentIds.map { id -> lowered.puppet.drawable(id).parentDeformerId })
		assertEquals(listOf("Strip[0]", "Strip[1]"), lowered.chains.single().segmentIds.map { id -> lowered.puppet.drawable(id).name })
		assertEquals(lowered.chains.single().segmentIds, listOf(glue.meshA, glue.meshB))
		assertEquals("Glue_0_1_", glue.id)
	}

	/** Two bones side by side under one parent: neither is nearer the root, so the one the skin lists first is mesh A. */
	@Test
	fun betweenSiblingBonesTheFirstListedIsMeshA() {
		val siblings =
			lifted
				.copy(deformers = lifted.deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_HEAD) else deformer })
				.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.reversed())) }
		val glue = lowerSkins(siblings).puppet.glues.single()
		val lowered = lowerSkins(siblings).puppet

		assertEquals(RIG_BONE_TIP, lowered.drawable(glue.meshA).parentDeformerId)
		assertEquals("Glue_0_1_", glue.id)
	}

	@Test
	fun aGlueOnTheSkinnedDrawableGoesToTheSegmentThatCarriesMostOfEachVertex() {
		// v2 is three quarters the root bone's and v4 the tip's alone.
		val hand = Glue(RIG_OTHER, RIG_ORIGINAL, listOf(GluePair(0, RIG_ORIGINAL_VERTICES.indexOf(2), 0.5f, 0.5f), GluePair(1, RIG_ORIGINAL_VERTICES.indexOf(4), 0.5f, 0.5f)), id = "Seam")
		val lowered = lowerSkins(lifted.copy(glues = listOf(hand)), storedChains).puppet
		val handGlues = lowered.glues.filter { glue -> glue.meshA == RIG_OTHER }

		assertEquals(listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP), handGlues.map { glue -> glue.meshB })
		assertEquals(listOf<String?>("Seam", null), handGlues.map { glue -> glue.id })
		assertEquals(listOf(2), handGlues[0].pairs.map { pair -> pair.indexB }, "v2 is the root segment's vertex 2")
		assertEquals(listOf(2), handGlues[1].pairs.map { pair -> pair.indexB }, "v4 is the tip segment's vertex 2")
	}

	/**
	 * A vertex two bones carry between them is in a file twice, and a glue on it is written onto one copy, where it
	 * pulls less than it does on the one vertex, so the lowering names the drawable.  A glue on a vertex one bone
	 * carries whole is exact, and so is one where the vertex's other copy is at no weight.
	 */
	@Test
	fun aGlueOnAVertexTwoBonesCarryIsSaidToPullLess() {
		// v2 is three quarters the root bone's and a quarter the tip's; v4 is the tip's alone.
		val onShared = Glue(RIG_OTHER, RIG_ORIGINAL, listOf(GluePair(0, sharedVertex, 0.5f, 0.5f)), id = "Seam")
		val onWhole = Glue(RIG_OTHER, RIG_ORIGINAL, listOf(GluePair(1, RIG_ORIGINAL_VERTICES.indexOf(4), 0.5f, 0.5f)), id = "Seam")
		val weakened = lowerSkins(lifted.copy(glues = listOf(onShared)), storedChains)

		assertEquals(listOf(RIG_ORIGINAL), weakened.weakenedGlueDrawableIds)
		assertEquals(listOf<ExportNotice>(ExportNotice.UnsupportedChange(ExportEntityCategory.Drawable, null, ExportNoticeReason.SkinGlueWeakened(listOf("Strip")))), weakened.notices(lifted, partJoinsPieces = false, holdsLooseEdges = false))
		assertEquals(emptyList(), lowerSkins(lifted.copy(glues = listOf(onWhole)), storedChains).weakenedGlueDrawableIds)
		assertEquals(emptyList(), lowerSkins(lifted.copy(glues = listOf(onWhole)), storedChains).notices(lifted, partJoinsPieces = false, holdsLooseEdges = false))
		assertEquals(emptyList(), lowerSkins(lifted, storedChains).weakenedGlueDrawableIds, "a glue on another drawable says nothing of a skin")

		val wholeAndNone =
			lifted.copy(glues = listOf(onShared)).withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = withWeight(withWeight(checkNotNull(drawable.skin), RIG_BONE_ROOT, sharedVertex, 1f), RIG_BONE_TIP, sharedVertex, 0f)) }

		assertEquals(emptyList(), lowerSkins(wholeAndNone, storedChains).weakenedGlueDrawableIds, "the copy at no weight is welded onto the other whole")
	}

	/** A glue the file holds on a segment and the session left alone is the file's own again; one the session changed is written by rule. */
	@Test
	fun aGlueTheFileHoldsOnASegmentIsTheFilesAgain() {
		// On v3, which both segments hold: the file welds the tip's copy, where the rule would pick the root's on the tie.
		val seam = Glue(RIG_OTHER, RIG_SEGMENT_TIP, listOf(GluePair(0, RIG_TIP_VERTICES.indexOf(3), 0.5f, 0.5f)), id = "Seam")
		val seamed = stored.copy(glues = stored.glues + seam)
		val seamedLift = liftSkinningChains(seamed, listOf(stripChain(seamed)))
		val seamedChains = StoredChains(seamed, seamedLift.puppet, seamedLift.lifted)
		val untouched = lowerSkins(seamedLift.puppet, seamedChains).puppet

		assertEquals(RIG_ORIGINAL, seamedLift.puppet.glues.single().meshB, "lifted, the glue welds the skinned drawable")
		assertSame(seam, untouched.glues.last())
		assertTrue(diffPuppetModels(seamed, untouched).isEmpty)
		assertEquals(emptyList(), lowerSkins(seamedLift.puppet, seamedChains).weakenedGlueDrawableIds, "a glue that is the file's own is as strong as the file has it")

		val weaker = seamedLift.puppet.copy(glues = seamedLift.puppet.glues.map { glue -> glue.copy(intensity = 0.5f) })
		val changed = lowerSkins(weaker, seamedChains).puppet.glues.single { glue -> glue.meshA == RIG_OTHER }

		assertEquals(RIG_SEGMENT_ROOT, changed.meshB, "by rule the pair goes to the first of the two segments that carry v3 by half")
		assertEquals(0.5f, changed.intensity)
		assertEquals(listOf(RIG_ORIGINAL), lowerSkins(weaker, seamedChains).weakenedGlueDrawableIds, "and written by rule, it is on one of v3's two copies")

		// With the tip bone gone from the skin, the file's glue names a segment that is no longer written.
		val rootOnly = seamedLift.puppet.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.filter { influence -> influence.deformerId == RIG_BONE_ROOT })) }
		val recut = lowerSkins(rootOnly, seamedChains)
		val moved = recut.puppet.glues.single { glue -> glue.meshA == RIG_OTHER }

		assertTrue(moved.meshB in recut.chains.single().segmentIds, "the glue welds a segment the chain still has")
	}

	/** A render tree a file stored, which is not what the part tree gives, has the drawable's node replaced where it stands. */
	@Test
	fun aStoredRenderTreeHasTheNodeReplacedWhereItStands() {
		val tree = RenderGroup(null, 500, listOf(RenderDrawable(RIG_ORIGINAL), RenderDrawable(RIG_OTHER)))
		val lowered = lowerSkins(lifted.copy(renderRoot = tree))

		// Back to front: the last segment, the first, and then the hidden mesh, which stands before their part.
		assertEquals(listOf(DrawableId("Strip3"), DrawableId("Strip2"), RIG_ORIGINAL, RIG_OTHER), lowered.puppet.renderRoot.children.map { node -> (node as RenderDrawable).id })
	}

	@Test
	fun aSkinThatCannotBeWrittenExactlyIsReported() {
		val third =
			lifted.withDrawable(RIG_ORIGINAL) { drawable ->
				val skin = checkNotNull(drawable.skin)
				val shared = withWeight(withWeight(skin, RIG_BONE_ROOT, sharedVertex, 0.5f), RIG_BONE_TIP, sharedVertex, 0.25f)

				drawable.copy(skin = SkinBinding(shared.influences + SkinInfluence(RIG_BONE_END, intArrayOf(sharedVertex), floatArrayOf(0.25f), floatArrayOf(0f, 0f))))
			}

		assertEquals(listOf(RIG_ORIGINAL), lowerSkins(third, storedChains).limitedDrawableIds)
		assertTrue(lowerSkins(lifted, storedChains).limitedDrawableIds.isEmpty())
	}

	/**
	 * The rig's lifted puppet with a second skinned drawable beside the first, one no file holds.
	 *
	 * @param PuppetModel session The lifted puppet.
	 * @return PuppetModel The puppet with a copy of the skinned drawable named Band, listed last in its part.
	 */
	private fun withBand(session: PuppetModel): PuppetModel =
		session.copy(drawables = session.drawables + session.drawable(RIG_ORIGINAL).copy(id = BAND, name = "Band")).withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(BAND)) }

	@Test
	fun aNewSkinBesideAFilesChainCountsOnFromItsGlue() {
		val named = stored.copy(glues = stored.glues.map { glue -> glue.copy(id = "Glue_0_1_") })
		val namedLift = liftSkinningChains(named, listOf(stripChain(named)))
		val lowered = lowerSkins(withBand(namedLift.puppet), StoredChains(named, namedLift.puppet, namedLift.lifted))

		assertEquals(listOf<String?>("Glue_0_1_", "Glue_0_1_2"), lowered.puppet.glues.map { glue -> glue.id })
		assertEquals(listOf(RIG_SKINNING_PART, PartId("Band7_Skinning")), lowered.chains.map { chain -> chain.partId })
	}

	/** Two warps under one bone: their bone is the same, so neither is nearer the root. */
	@Test
	fun betweenTwoWarpsUnderOneBoneTheFirstListedIsMeshA() {
		val near = DeformerId("WarpNear")
		val far = DeformerId("WarpFar")
		val warps = listOf(near, far).map { id -> Deformer.Warp(id = id, name = id.raw, parent = RIG_BONE_ROOT, partId = RIG_PART, rows = 2, columns = 2, isQuadTransform = false, geometryGrid = null) }
		val session =
			lifted.copy(deformers = lifted.deformers + warps).withDrawable(RIG_ORIGINAL) { drawable ->
				val influences = checkNotNull(drawable.skin).influences

				drawable.copy(skin = SkinBinding(listOf(influences[0].copy(deformerId = far), influences[1].copy(deformerId = near))))
			}
		val lowered = lowerSkins(session).puppet
		val glue = lowered.glues.single()

		assertEquals(far, lowered.drawable(glue.meshA).parentDeformerId)
		assertEquals(near, lowered.drawable(glue.meshB).parentDeformerId)
	}

	@Test
	fun aMaskOnTheDrawableThatNamesAnotherSkinNamesThatSkinsSegments() {
		val session = withBand(lifted).withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(maskedBy = listOf(BAND)) }
		val lowered = lowerSkins(session, storedChains).puppet
		val bandSegments = listOf(DrawableId("Band8"), DrawableId("Band9"))

		assertEquals(listOf(bandSegments, bandSegments, bandSegments), listOf(RIG_ORIGINAL, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).map { id -> lowered.drawable(id).maskedBy })
	}

	/** A reload names the same art by another tile, which a model diff does not report and every segment must follow. */
	@Test
	fun aReloadedTileAndItsPageAreEverySegments() {
		val reloaded = AtlasTileId("${RIG_TILE.raw}~1")
		val lowered = loweredAfter { drawable -> drawable.copy(atlasTileId = reloaded, texturePage = 3) }

		assertTrue(diffPuppetModels(stored, lowered).isEmpty, "the same art, to a diff")
		assertEquals(listOf(reloaded, reloaded, reloaded), listOf(RIG_ORIGINAL, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).map { id -> lowered.drawable(id).atlasTileId })
		assertEquals(listOf(3, 3, 3), listOf(RIG_ORIGINAL, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP).map { id -> lowered.drawable(id).texturePage })
	}

	@Test
	fun aMovedRestMovesItsSegmentsBaseAlone() {
		val lowered =
			loweredAfter { drawable ->
				val skin = checkNotNull(drawable.skin)

				drawable.copy(skin = SkinBinding(skin.influences.map { influence -> if (influence.deformerId == RIG_BONE_TIP) influence.copy(restPositions = influence.restPositions.copyOf().also { rest -> rest[0] += 1f }) else influence }))
			}

		assertEquals(mapOf(RIG_SEGMENT_TIP to setOf(DrawableField.GEOMETRY)), changedDrawables(lowered))
		// The tip influence's first member is the skinned mesh's vertex 0, strip vertex v5, the tip segment's vertex 3.
		assertEquals(checkNotNull(stored.drawable(RIG_SEGMENT_TIP).mesh).localPositions[3 * 2] + 1f, checkNotNull(lowered.drawable(RIG_SEGMENT_TIP).mesh).localPositions[3 * 2])
		assertSame(checkNotNull(stored.drawable(RIG_SEGMENT_TIP).mesh).positions, checkNotNull(lowered.drawable(RIG_SEGMENT_TIP).mesh).positions)
	}

	/** The skinned mesh lists the tip's two triangles and then the root's; the root's two are swapped. */
	@Test
	fun trianglesDrawnInAnotherOrderAreRedrawnInTheirSegment() {
		val lowered =
			loweredAfter { drawable ->
				val mesh = checkNotNull(drawable.mesh)
				val swapped = mesh.indices.copyOfRange(0, 6) + mesh.indices.copyOfRange(9, 12) + mesh.indices.copyOfRange(6, 9)

				drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, swapped))
			}
		val redrawn = setOf(DrawableField.MESH_TOPOLOGY)

		assertEquals(mapOf(RIG_ORIGINAL to redrawn, RIG_SEGMENT_ROOT to redrawn), changedDrawables(lowered))
		assertContentEquals(intArrayOf(1, 3, 2, 0, 1, 2), checkNotNull(lowered.drawable(RIG_SEGMENT_ROOT).mesh).indices)
		assertSame(stored.drawable(RIG_SEGMENT_TIP), lowered.drawable(RIG_SEGMENT_TIP))
	}

	/** A seventh vertex under the tip bone: the tip's segment and the hidden mesh are other meshes, the root's is not. */
	@Test
	fun aMeshWithAnotherVertexCountIsTakenWhole() {
		val lowered =
			loweredAfter { drawable ->
				val mesh = checkNotNull(drawable.mesh)
				val skin = checkNotNull(drawable.skin)
				val grown = DrawableMesh(mesh.positions + floatArrayOf(5f, 25f), mesh.localPositions + floatArrayOf(305f, 25f), mesh.uvs + floatArrayOf(0.25f, 1f), mesh.indices + intArrayOf(0, 1, 6))
				val tip = skin.influences[1]

				drawable.copy(
					mesh = grown,
					geometryGrid = drawable.geometryGrid?.let { grid -> KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(cell.form.positionDeltas + floatArrayOf(0f, 0f))) }) },
					skin = SkinBinding(listOf(skin.influences[0], tip.copy(vertices = tip.vertices + 6, weights = tip.weights + 1f, restPositions = tip.restPositions + floatArrayOf(205f, 25f)))),
				)
			}

		assertEquals(7, checkNotNull(lowered.drawable(RIG_ORIGINAL).mesh).vertexCount)
		assertEquals(5, checkNotNull(lowered.drawable(RIG_SEGMENT_TIP).mesh).vertexCount)
		assertEquals(9, checkNotNull(lowered.drawable(RIG_SEGMENT_TIP).mesh).indices.size)
		assertSame(stored.drawable(RIG_SEGMENT_ROOT), lowered.drawable(RIG_SEGMENT_ROOT))
		assertTrue(DrawableField.MESH_TOPOLOGY in changedDrawables(lowered).getValue(RIG_SEGMENT_TIP))
	}

	/** A tree a file stored, with the segments' part kept as a bake's is: untouched it is the file's again, and a changed chain's nodes are put where the drawable's stood. */
	@Test
	fun aStoredRenderTreeIsTheFilesAgainUntilItsChainChanges() {
		// Not the order the part tree gives, which draws the other drawable first.
		val treed = stripPuppet().copy(renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_ORIGINAL), RenderDrawable(RIG_OTHER))))
		val treedLift = liftSkinningChains(treed, listOf(stripChain(treed)), keepsStoredStructure = true)
		val treedChains = StoredChains(treed, treedLift.puppet, treedLift.lifted)
		val untouched = lowerSkins(treedLift.puppet, treedChains).puppet

		assertEquals(listOf(RIG_ORIGINAL, RIG_OTHER), treedLift.puppet.renderRoot.children.map { node -> (node as RenderDrawable).id })
		assertEquals(treed.renderRoot, untouched.renderRoot)
		assertTrue(diffPuppetModels(treed, untouched).isEmpty)
		assertEquals(treed.parts, untouched.parts)

		val rootOnly = treedLift.puppet.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.filter { influence -> influence.deformerId == RIG_BONE_ROOT })) }
		val changed = lowerSkins(rootOnly, treedChains)
		// Back to front as the mesh draws: the parent's segment, which took the tip's triangles, and then the root bone's.
		assertEquals(changed.chains.single().segmentIds + listOf(RIG_ORIGINAL, RIG_OTHER), changed.puppet.renderRoot.children.map { node -> (node as RenderDrawable).id })
	}

	/** With two drawables beside the chain swapped in the session, the file's order says nothing, and the session's stands. */
	@Test
	fun whereTheSessionReorderedAListItsOrderStands() {
		val extra = DrawableId("Extra")
		val wide = stored.copy(drawables = stored.drawables + stored.drawable(RIG_OTHER).copy(id = extra, maskedBy = emptyList())).withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(extra)) }
		val wideLift = liftSkinningChains(wide, listOf(stripChain(wide)))
		val wideChains = StoredChains(wide, wideLift.puppet, wideLift.lifted)
		val swapped = wideLift.puppet.withPart(RIG_PART) { part -> part.copy(children = listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(extra), OrgChild.Drawable(RIG_OTHER))) }

		assertEquals(wide.part(RIG_PART).children, lowerSkins(wideLift.puppet, wideChains).puppet.part(RIG_PART).children)
		assertEquals(
			listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(RIG_SKINNING_PART), OrgChild.Drawable(extra), OrgChild.Drawable(RIG_OTHER)),
			lowerSkins(swapped, wideChains).puppet.part(RIG_PART).children,
		)
	}

	@Test
	fun somethingTheSessionAddedStandsAfterWhatItFollows() {
		val added = DrawableId("Added")
		val session =
			lifted
				.copy(drawables = lifted.drawables + lifted.drawable(RIG_OTHER).copy(id = added, maskedBy = emptyList()))
				.withPart(RIG_PART) { part -> part.copy(children = listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Drawable(added), OrgChild.Drawable(RIG_OTHER))) }
		val lowered = lowerSkins(session, storedChains).puppet

		assertEquals(listOf(OrgChild.Drawable(RIG_ORIGINAL), OrgChild.Part(RIG_SKINNING_PART), OrgChild.Drawable(added), OrgChild.Drawable(RIG_OTHER)), lowered.part(RIG_PART).children)
		assertEquals(stored.drawables.map { drawable -> drawable.id } + added, lowered.drawables.map { drawable -> drawable.id })
	}

	/** A file may keep the hidden mesh inside the segments' part, where no corpus file does. */
	@Test
	fun aHiddenMeshTheFileKeepsInThePartGoesBackIntoIt() {
		val inside =
			stored
				.withPart(RIG_PART) { part -> part.copy(children = listOf(OrgChild.Part(RIG_SKINNING_PART), OrgChild.Drawable(RIG_OTHER))) }
				.withPart(RIG_SKINNING_PART) { part -> part.copy(children = listOf(OrgChild.Drawable(RIG_ORIGINAL)) + part.children) }
				.withDerivedRenderRoot()
		val insideLift = liftSkinningChains(inside, listOf(stripChain(inside)))
		val lowered = lowerSkins(insideLift.puppet, StoredChains(inside, insideLift.puppet, insideLift.lifted)).puppet

		assertEquals(RIG_SKINNING_PART, insideLift.lifted.single().removedPartId)
		assertEquals(inside.parts, lowered.parts)
		assertTrue(diffPuppetModels(inside, lowered).isEmpty)
	}

	/**
	 * The rig with a second chain beside the strip's, the strip's own three meshes under the band's ids in a part of
	 * their own, and the strip masked by the band's two segments.
	 *
	 * @return PuppetModel The file's puppet.
	 */
	private fun bandedFile(): PuppetModel {
		val bandOf = mapOf(RIG_SEGMENT_TIP to BAND_TIP, RIG_SEGMENT_ROOT to BAND_ROOT, RIG_ORIGINAL to BAND)
		val bandPart = PartId("Band7_Skinning")
		val bandMeshes = bandOf.map { (stripId, bandId) -> stored.drawable(stripId).copy(id = bandId) }
		val strip = stored.drawables.map { drawable -> if (drawable.id in bandOf) drawable.copy(maskedBy = listOf(BAND_ROOT, BAND_TIP)) else drawable }

		return stored
			.copy(drawables = strip + bandMeshes, glues = stored.glues + Glue(BAND_ROOT, BAND_TIP, stored.glues.single().pairs))
			.withPart(RIG_PART) { part -> part.copy(children = part.children + listOf(OrgChild.Drawable(BAND), OrgChild.Part(bandPart))) }
			.let { puppet -> puppet.copy(parts = puppet.parts + Part(id = bandPart, name = "Band(Skinning)", children = listOf(OrgChild.Drawable(BAND_ROOT), OrgChild.Drawable(BAND_TIP)), drawOrder = 420)) }
			.withDerivedRenderRoot()
	}

	/**
	 * The band's chain of [bandedFile] as a detector hands it to the lift.
	 *
	 * @param PuppetModel file The file's puppet.
	 * @return SegmentChain The chain.
	 */
	private fun bandChain(file: PuppetModel): SegmentChain =
		SegmentChain(
			segmentIds = listOf(BAND_ROOT, BAND_TIP),
			glues = file.glues.filter { glue -> glue.meshA == BAND_ROOT && glue.meshB == BAND_TIP },
			original = ChainOriginal(BAND, listOf(originalVerticesOf(RIG_ROOT_VERTICES), originalVerticesOf(RIG_TIP_VERTICES))),
		)

	/** A file being written over still holds what the session deleted, and something new under that id would be written onto it. */
	@Test
	fun aNewSegmentAndItsPartPassOverIdsTheTargetHolds() {
		val target = lifted.copy(drawables = lifted.drawables + lifted.drawable(RIG_OTHER).copy(id = DrawableId("Strip2"), maskedBy = emptyList()), parts = lifted.parts + Part(id = PartId("Strip_Skinning"), name = "Emptied", children = emptyList()))
		val chain = lowerSkins(lifted, target = target).chains.single()

		assertEquals(listOf(DrawableId("Strip3"), DrawableId("Strip4")), chain.segmentIds)
		assertEquals(PartId("Strip_Skinning2"), chain.partId)
	}

	/** The file a chain was lifted from holds a drawable the session deleted, and the parent's new segment does not take its id. */
	@Test
	fun aNewSegmentPassesOverAnIdItsFileHoldsForSomethingDeleted() {
		val gone = DrawableId("Strip2")
		val wide = stored.copy(drawables = stored.drawables + stored.drawable(RIG_OTHER).copy(id = gone, maskedBy = emptyList())).withPart(RIG_PART) { part -> part.copy(children = part.children + OrgChild.Drawable(gone)) }.withDerivedRenderRoot()
		val wideLift = liftSkinningChains(wide, listOf(stripChain(wide)))
		val session =
			wideLift.puppet
				.copy(drawables = wideLift.puppet.drawables.filter { drawable -> drawable.id != gone })
				.withPart(RIG_PART) { part -> part.copy(children = part.children - OrgChild.Drawable(gone)) }
				.withDrawable(RIG_ORIGINAL) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.filter { influence -> influence.deformerId == RIG_BONE_ROOT })) }
				.withDerivedRenderRoot()
		val lowered = lowerSkins(session, StoredChains(wide, wideLift.puppet, wideLift.lifted))

		assertEquals(listOf(DrawableId("Strip3"), RIG_SEGMENT_ROOT), lowered.chains.single().segmentIds)
		assertTrue(diffPuppetModels(wide, lowered.puppet).drawables.any { entry -> entry is EntityDiff.Deleted && entry.id == gone }, "what the session deleted is deleted from the file")
	}

	/** A chain masked by another keeps its file's own mask list only while that other chain has the segments the list names. */
	@Test
	fun aChainMaskedByAChangedChainNamesItsNewSegments() {
		val file = bandedFile()
		val bandedLift = liftSkinningChains(file, listOf(stripChain(file), bandChain(file)))
		val chains = StoredChains(file, bandedLift.puppet, bandedLift.lifted)
		val stripMeshes = listOf(RIG_ORIGINAL, RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP)

		assertEquals(emptyList(), bandedLift.refused.map { chain -> chain.violations.map { violation -> violation.description } })
		assertEquals(listOf(BAND), bandedLift.puppet.drawable(RIG_ORIGINAL).maskedBy, "merged, the strip is masked by the band")

		val untouched = lowerSkins(bandedLift.puppet, chains).puppet
		assertTrue(diffPuppetModels(file, untouched).isEmpty, "untouched, both chains are the file's: ${diffPuppetModels(file, untouched)}")
		stripMeshes.forEach { id -> assertSame(file.drawable(id), untouched.drawable(id)) }

		// The band loses its tip bone: the parent takes what that bone carried, in a segment the file does not hold.
		val session = bandedLift.puppet.withDrawable(BAND) { drawable -> drawable.copy(skin = SkinBinding(checkNotNull(drawable.skin).influences.filter { influence -> influence.deformerId == RIG_BONE_ROOT })) }
		val lowered = lowerSkins(session, chains)
		val bandSegments = lowered.chains.single { chain -> chain.drawableId == BAND }.segmentIds

		assertEquals(listOf(DrawableId("Band10"), BAND_ROOT), bandSegments)
		assertEquals(listOf(bandSegments, bandSegments, bandSegments), stripMeshes.map { id -> lowered.puppet.drawable(id).maskedBy })
		assertTrue(lowered.puppet.drawables.none { drawable -> drawable.maskedBy.any { maskId -> lowered.puppet.drawables.none { held -> held.id == maskId } } }, "no mask names a mesh that is not written")
	}

	/** A tree a file stored lists a chain's segments as they draw, so it follows them when the mesh draws them in another order. */
	@Test
	fun aStoredRenderTreeFollowsSegmentsRedrawnInAnotherOrder() {
		val treed = stripPuppet().copy(renderRoot = RenderGroup(null, 500, listOf(RenderDrawable(RIG_SEGMENT_TIP), RenderDrawable(RIG_SEGMENT_ROOT), RenderDrawable(RIG_ORIGINAL), RenderDrawable(RIG_OTHER))))
		val treedLift = liftSkinningChains(treed, listOf(stripChain(treed)), keepsStoredStructure = true)
		val treedChains = StoredChains(treed, treedLift.puppet, treedLift.lifted)
		// The merged mesh draws the tip's two triangles and then the root's; here the root's come first.
		val redrawn =
			treedLift.puppet.withDrawable(RIG_ORIGINAL) { drawable ->
				val mesh = checkNotNull(drawable.mesh)

				drawable.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, mesh.indices.copyOfRange(6, 12) + mesh.indices.copyOfRange(0, 6)))
			}

		assertEquals(treed.renderRoot, lowerSkins(treedLift.puppet, treedChains).puppet.renderRoot, "drawn as merged, the file's tree stands")
		assertEquals(
			listOf(RIG_SEGMENT_ROOT, RIG_SEGMENT_TIP, RIG_ORIGINAL, RIG_OTHER),
			lowerSkins(redrawn, treedChains).puppet.renderRoot.children.map { node -> (node as RenderDrawable).id },
			"back to front as the mesh now draws: the root bone's segment, and the tip's over it",
		)
	}

	private companion object {
		/** A second skinned drawable's id, numbered so its segments' ids count up from it. */
		val BAND = DrawableId("Band7")

		/** The root segment of a second chain a file holds for [BAND]. */
		val BAND_ROOT = DrawableId("Band8")

		/** That chain's tip segment. */
		val BAND_TIP = DrawableId("Band9")
	}
}