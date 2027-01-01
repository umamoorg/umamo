package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.withAtlasRepack
import org.umamo.edit.atlas.withTileDeleted
import org.umamo.edit.parameter.withParameterDeleted
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.edit.structure.withObjectsDuplicated
import org.umamo.edit.structure.withPartDeleted
import org.umamo.runtime.model.ArtFrame
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.artLayerOf
import org.umamo.runtime.model.lineageRoot
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.runtime.modifier.ModifierId
import org.umamo.runtime.modifier.ModifierKindId
import org.umamo.runtime.modifier.ModifierValue
import org.umamo.runtime.modifier.ObjectModifier
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies id allocation, reference remapping/dropping, missing-parent handling, and UV updates
 * during paste.  Placement order is covered by [PasteLandingTest].
 */
class ObjectPasteTest {
	private val rig = ClipboardTestRig
	private val model = rig.model()

	private fun drawable(id: DrawableId) = SelectionTarget.Drawable(id)

	private fun deformer(id: DeformerId) = SelectionTarget.Deformer(id)

	private fun part(id: PartId) = SelectionTarget.Part(id)

	private fun PuppetModel.copyOf(vararg targets: SelectionTarget): ObjectCopy = assertNotNull(objectCopyOf(targets.toList()))

	/** Pastes [objects] beside originals without modifying coordinates of reparented items. */
	private fun PuppetModel.pasted(objects: ObjectCopy): PastedObjects = withObjectsPasted(objects, PasteLanding.BesideOriginals()) { _, unwrapped, _ -> unwrapped }

	private fun PuppetModel.drawableOf(id: DrawableId): Drawable = drawables.single { drawable -> drawable.id == id }

	private fun PuppetModel.without(id: DeformerId): PuppetModel = withDeformerDeleted(id, emptyMap())

	private fun PastedObjects.copyOf(id: DrawableId): Drawable = model.drawableOf(drawableCopies.getValue(id))

	private fun PastedObjects.copyOf(id: DeformerId): Deformer = model.deformerById.getValue(deformerCopies.getValue(id))

	// Ids and names.

	@Test
	fun pastingTwiceGivesTwoSetsOfIds() {
		val objects = model.copyOf(part(rig.body), deformer(rig.upper))
		val first = model.pasted(objects)
		val second = first.model.pasted(objects)

		assertEquals(mapOf(rig.hand to DrawableId("hand_001"), rig.mask to DrawableId("mask_001"), rig.meshless to DrawableId("meshless_001"), rig.arm to DrawableId("arm_001")), first.drawableCopies)
		assertEquals(mapOf(rig.hand to DrawableId("hand_002"), rig.mask to DrawableId("mask_002"), rig.meshless to DrawableId("meshless_002"), rig.arm to DrawableId("arm_002")), second.drawableCopies)
		assertEquals(mapOf(rig.upper to DeformerId("upper_002")), second.deformerCopies)
		assertEquals(mapOf(rig.body to PartId("body_002"), rig.inner to PartId("inner_002")), second.partCopies)
		assertEquals("arm.002", second.copyOf(rig.arm).name)
		assertEquals("upper.002", second.copyOf(rig.upper).name)
		assertEquals("body.002", second.model.partById.getValue(PartId("body_002")).name)
	}

	@Test
	fun anIdNothingHasIsKept() {
		val objects = model.copyOf(drawable(rig.loose), deformer(rig.spare), part(rig.extra))
		val pasted = model.withDrawableDeleted(rig.loose).without(rig.spare).withPartDeleted(rig.extra, cascade = true).pasted(objects)

		assertEquals(mapOf(rig.loose to rig.loose), pasted.drawableCopies)
		assertEquals(mapOf(rig.spare to rig.spare), pasted.deformerCopies)
		assertEquals(mapOf(rig.extra to rig.extra), pasted.partCopies)
		assertEquals("loose", pasted.copyOf(rig.loose).name)
		assertNull(pasted.copyOf(rig.loose).textureSourceId, "it is keyed by its own id, which it kept")
	}

	/** Returns the rig with loose, spare, and extra renamed to collide with existing siblings. */
	private fun modelWithSharedNames(): PuppetModel =
		model.copy(
			drawables = model.drawables.map { drawable -> if (drawable.id == rig.loose) drawable.copy(name = "arm") else drawable },
			deformers = model.deformers.map { deformer -> if (deformer is Deformer.Rotation && deformer.id == rig.spare) deformer.copy(name = "upper") else deformer },
			parts = model.parts.map { part -> if (part.id == rig.extra) part.copy(name = "body") else part },
		)

	/** Names are not unique, so a shared name does not indicate the original object still exists. */
	@Test
	fun anObjectBackUnderItsOwnIdKeepsANameItShared() {
		val shared = modelWithSharedNames()
		val objects = shared.copyOf(drawable(rig.loose), deformer(rig.spare), part(rig.extra))
		val pasted = shared.withDrawableDeleted(rig.loose).without(rig.spare).withPartDeleted(rig.extra, cascade = true).pasted(objects)

		assertEquals("arm", pasted.copyOf(rig.loose).name)
		assertEquals("upper", pasted.copyOf(rig.spare).name)
		assertEquals("body", pasted.model.partById.getValue(rig.extra).name)

		val second = pasted.model.pasted(objects)
		assertEquals("arm.001", second.copyOf(rig.loose).name, "the next paste makes a new object")
		assertEquals("upper.001", second.copyOf(rig.spare).name)
		assertEquals("body.001", second.model.partById.getValue(second.partCopies.getValue(rig.extra)).name)
	}

	/** When two copied objects share a name, only the one still present gets a numeric suffix. */
	@Test
	fun onlyTheCopyOfWhatIsStillThereIsNumbered() {
		val shared = modelWithSharedNames()
		val pasted = shared.withDrawableDeleted(rig.loose).pasted(shared.copyOf(drawable(rig.loose), drawable(rig.arm)))

		assertEquals("arm", pasted.copyOf(rig.loose).name)
		assertEquals("arm.001", pasted.copyOf(rig.arm).name)
	}

	// Modifiers.

	/** A list of two modifiers named after the object that holds them. */
	private fun modifiersOf(owner: String): List<ObjectModifier> =
		listOf(
			ObjectModifier(ModifierId("first"), ModifierKindId("test.kind"), "$owner first", isInExport = false, settings = mapOf("levels" to ModifierValue.Number(2.0))),
			ObjectModifier(ModifierId("second"), ModifierKindId("unknown.kind"), "$owner second"),
		)

	/** Modifier ids are unique within one object, so a copy keeps them. */
	@Test
	fun aCopyOfEachKindOfObjectKeepsItsModifiers() {
		val modified =
			model.copy(
				parts = model.parts.map { part -> if (part.id == rig.body) part.copy(modifiers = modifiersOf("part")) else part },
				drawables = model.drawables.map { drawable -> if (drawable.id == rig.arm) drawable.copy(modifiers = modifiersOf("drawable")) else drawable },
				deformers =
					model.deformers.map { deformer ->
						when {
							deformer is Deformer.Warp && deformer.id == rig.warp -> deformer.copy(modifiers = modifiersOf("warp"))
							deformer is Deformer.Rotation && deformer.id == rig.upper -> deformer.copy(modifiers = modifiersOf("bone"))
							else -> deformer
						}
					},
			)
		val targets = listOf(part(rig.body), deformer(rig.warp), deformer(rig.upper))
		val cut = modified.withPartDeleted(rig.body, cascade = true).without(rig.upper).without(rig.warp)
		val results =
			mapOf(
				"a paste" to modified.pasted(modified.copyOf(*targets.toTypedArray())),
				"a paste of what was cut" to cut.pasted(modified.copyOf(*targets.toTypedArray())),
				"a duplicate" to assertNotNull(modified.withObjectsDuplicated(targets)),
			)

		for ((way, pasted) in results) {
			assertEquals(modifiersOf("part"), pasted.model.partById.getValue(pasted.partCopies.getValue(rig.body)).modifiers, way)
			assertEquals(modifiersOf("drawable"), pasted.copyOf(rig.arm).modifiers, way)
			assertEquals(modifiersOf("warp"), pasted.copyOf(rig.warp).modifiers, way)
			assertEquals(modifiersOf("bone"), pasted.copyOf(rig.upper).modifiers, way)
		}
	}

	/** Prevents an earlier renumbered copy from claiming d_001 when the second copy keeps that id. */
	@Test
	fun noCopyIsNumberedOntoAnIdAnotherOneKeeps() {
		val first = rig.triangle(DrawableId("d"))
		val second = rig.triangle(DrawableId("d_001")).copy(name = "d.001")
		val both = model.copy(drawables = listOf(first, second), glues = emptyList(), parts = emptyList(), rootChildren = listOf(OrgChild.Drawable(first.id), OrgChild.Drawable(second.id)))
		val pasted = both.withDrawableDeleted(second.id).pasted(both.copyOf(drawable(first.id), drawable(second.id)))

		assertEquals(mapOf(first.id to DrawableId("d_002"), second.id to second.id), pasted.drawableCopies)
		assertEquals("d.002", pasted.copyOf(first.id).name)
		assertEquals("d.001", pasted.copyOf(second.id).name)
	}

	@Test
	fun aCopyUnderANewIdFindsItsTextureThroughWhatItWasCopiedFrom() {
		val pasted = model.pasted(model.copyOf(drawable(rig.arm), drawable(rig.hand)))

		assertEquals(rig.arm, pasted.copyOf(rig.arm).textureSourceId)
		assertEquals(rig.handTexture, pasted.copyOf(rig.hand).textureSourceId, "a copy of a copy keeps the original's key")
	}

	// Masks.

	@Test
	fun aMaskIsTheCopyWhenItWasCopiedAndTheOriginalWhenItWasNot() {
		val together = model.pasted(model.copyOf(drawable(rig.arm), drawable(rig.mask)))

		assertEquals(listOf(DrawableId("mask_001")), together.copyOf(rig.arm).maskedBy)
		assertEquals(listOf(rig.mask), together.model.drawableOf(rig.arm).maskedBy, "the original keeps its own mask")

		val alone = model.pasted(model.copyOf(drawable(rig.arm)))

		assertEquals(listOf(rig.mask), alone.copyOf(rig.arm).maskedBy)
		assertEquals(emptyList(), alone.droppedReferences)
	}

	@Test
	fun aMaskDeletedBeforeThePasteIsDroppedAndReported() {
		val pasted = model.withDrawableDeleted(rig.mask).pasted(model.copyOf(drawable(rig.arm)))

		assertEquals(emptyList(), pasted.copyOf(rig.arm).maskedBy)
		assertEquals(listOf<DroppedReference>(DroppedReference.Mask(drawable(DrawableId("arm_001")), drawable(rig.mask))), pasted.droppedReferences)
	}

	@Test
	fun theMasksOfAPartFollowTheSameRule() {
		val objects = model.copyOf(part(rig.body))
		val alone = model.pasted(objects)
		val composite = alone.model.partById.getValue(PartId("body_001")).composite

		assertEquals(listOf(rig.loose), composite.maskedBy, "the drawable was not copied")
		assertEquals(listOf(PartId("inner_001")), composite.maskedByParts, "the part was")

		val together = model.pasted(model.copyOf(part(rig.body), drawable(rig.loose)))

		assertEquals(listOf(DrawableId("loose_001")), together.model.partById.getValue(PartId("body_001")).composite.maskedBy)

		// Masked by a non-copied part that is deleted before paste.
		val byExtra = model.copy(parts = model.parts.map { part -> if (part.id == rig.body) part.copy(composite = part.composite.copy(maskedByParts = listOf(rig.extra))) else part })
		val byExtraCopy = byExtra.copyOf(part(rig.body))

		assertEquals(listOf(rig.extra), byExtra.pasted(byExtraCopy).model.partById.getValue(PartId("body_001")).composite.maskedByParts)

		val bothGone = byExtra.withPartDeleted(rig.extra, cascade = true).withDrawableDeleted(rig.loose).pasted(byExtraCopy)
		val left = bothGone.model.partById.getValue(PartId("body_001")).composite

		assertTrue(left.maskedBy.isEmpty() && left.maskedByParts.isEmpty())
		assertEquals(
			listOf<DroppedReference>(DroppedReference.Mask(part(PartId("body_001")), drawable(rig.loose)), DroppedReference.Mask(part(PartId("body_001")), part(rig.extra))),
			bothGone.droppedReferences,
		)
	}

	// Weights.

	@Test
	fun weightsGoToTheCopyOfADeformerThatWasCopiedAndElseToTheOriginal() {
		val pasted = model.pasted(model.copyOf(drawable(rig.arm), deformer(rig.lower)))

		assertEquals(listOf(DeformerId("lower_001"), rig.spare), pasted.copyOf(rig.arm).skin?.influences?.map { influence -> influence.deformerId })
		assertEquals(listOf(rig.lower, rig.spare), pasted.model.drawableOf(rig.arm).skin?.influences?.map { influence -> influence.deformerId })
	}

	@Test
	fun weightsOnADeformerThatIsGoneAreDroppedAndReported() {
		val objects = model.copyOf(drawable(rig.arm))
		val oneGone = model.without(rig.spare).pasted(objects)

		assertEquals(listOf(rig.lower), oneGone.copyOf(rig.arm).skin?.influences?.map { influence -> influence.deformerId })
		assertEquals(listOf<DroppedReference>(DroppedReference.Weights(DrawableId("arm_001"), rig.spare)), oneGone.droppedReferences)
		assertNull(model.without(rig.spare).without(rig.lower).pasted(objects).copyOf(rig.arm).skin, "with none left it has no skin")
	}

	/** Temporarily restoring a missing parent for placement must not restore skin weights to it. */
	@Test
	fun weightsOnAMissingParentAreDroppedToo() {
		val underWarp = model.copy(deformers = model.deformers.map { deformer -> if (deformer.id == rig.upper) (deformer as Deformer.Rotation).copy(parent = rig.spare) else deformer })
		val pasted = underWarp.without(rig.upper).without(rig.spare).pasted(underWarp.copyOf(drawable(rig.arm)))

		assertEquals(listOf(rig.lower), pasted.copyOf(rig.arm).skin?.influences?.map { influence -> influence.deformerId })
		assertEquals(listOf<DroppedReference>(DroppedReference.Weights(DrawableId("arm_001"), rig.spare)), pasted.droppedReferences)
	}

	// Parents.

	@Test
	fun aParentIsTheCopyWhenItWasCopiedAndTheOriginalWhenItWasNot() {
		val pasted = model.pasted(model.copyOf(drawable(rig.arm), drawable(rig.hand), deformer(rig.upper)))

		assertEquals(DeformerId("upper_001"), pasted.copyOf(rig.arm).parentDeformerId)
		assertEquals(rig.lower, pasted.copyOf(rig.hand).parentDeformerId, "its own parent was not copied, though the one above was")
		assertEquals(rig.warp, pasted.copyOf(rig.upper).parent)
	}

	@Test
	fun anObjectWhoseParentIsGoneGoesUnderTheNearestAncestorLeft() {
		val objects = model.copyOf(drawable(rig.hand))

		assertEquals(rig.upper, model.without(rig.lower).pasted(objects).copyOf(rig.hand).parentDeformerId)
		assertEquals(rig.warp, model.without(rig.lower).without(rig.upper).pasted(objects).copyOf(rig.hand).parentDeformerId)

		val noneLeft = model.without(rig.lower).without(rig.upper).without(rig.warp)
		val pasted = noneLeft.pasted(objects)

		assertNull(pasted.copyOf(rig.hand).parentDeformerId)
		assertEquals(noneLeft.deformers, pasted.model.deformers, "no parent brought back for the paste stays")
	}

	/** When the direct parent is missing, the nearest surviving copied ancestor takes ownership. */
	@Test
	fun aCopiedAncestorTakesWhatAMissingParentHeld() {
		val pasted = model.without(rig.lower).pasted(model.copyOf(drawable(rig.hand), deformer(rig.upper)))

		assertEquals(DeformerId("upper_001"), pasted.copyOf(rig.hand).parentDeformerId)
	}

	@Test
	fun eachMissingParentIsTakenOutOnceTheDeepestFirst() {
		val sister = rig.triangle(DrawableId("sister"), parent = rig.lower)
		val withSister = model.copy(drawables = model.drawables + sister, rootChildren = model.rootChildren + OrgChild.Drawable(sister.id))
		val objects = withSister.copyOf(drawable(rig.hand), drawable(sister.id))
		val gone = withSister.without(rig.lower).without(rig.upper)
		val removed = ArrayList<DeformerId>()
		val pasted =
			gone.withObjectsPasted(objects, PasteLanding.BesideOriginals()) { before, unwrapped, removedId ->
				val held = before.drawables.filter { drawable -> drawable.parentDeformerId == removedId }.map { drawable -> drawable.id }
				val parent = before.deformerById.getValue(removedId).parent

				assertEquals(listOf(DrawableId("hand_001"), DrawableId("sister_001")), held, "both copies hang from the one parent")
				assertTrue(removedId !in unwrapped.deformerById)
				assertTrue(held.all { id -> unwrapped.drawableOf(id).parentDeformerId == parent })
				removed.add(removedId)

				// The next step and final result build on the model returned by the hook.
				unwrapped.copy(canvasWidth = unwrapped.canvasWidth + 1f)
			}

		assertEquals(listOf(rig.lower, rig.upper), removed)
		assertEquals(gone.canvasWidth + 2f, pasted.model.canvasWidth)
		assertEquals(gone.deformers, pasted.model.deformers)
	}

	/** A temporarily restored missing parent must not occupy an id needed by a copy. */
	@Test
	fun aParentBroughtBackNeverTakesACopysNumber() {
		val base = model.deformerById.getValue(rig.spare) as Deformer.Rotation
		val parent = base.copy(id = DeformerId("x_001"), name = "x.001")
		val child = base.copy(id = DeformerId("x"), name = "x", parent = parent.id)
		val chain = model.copy(deformers = model.deformers + parent + child)

		val pasted = chain.without(parent.id).pasted(chain.copyOf(deformer(child.id)))

		assertEquals(mapOf(child.id to DeformerId("x_001")), pasted.deformerCopies)
		assertNull(pasted.copyOf(child.id).parent, "and taking the parent out again leaves the copy that has the id")
	}

	// Parameters, art, and parts.

	@Test
	fun aParameterThatIsGoneIsAddedBackAtTheEnd() {
		val before = model.withParameterDeleted(rig.armGeometry)
		val pasted = before.pasted(model.copyOf(drawable(rig.arm)))

		assertEquals(mapOf(rig.armGeometry to rig.armGeometry), pasted.addedParameters)
		assertEquals(before.parameters + model.parameters.first { parameter -> parameter.id == rig.armGeometry }, pasted.model.parameters)
		assertEquals(before.parameterTree + ParameterNode.Param(rig.armGeometry), pasted.model.parameterTree)
		assertEquals(model.parameters, model.pasted(model.copyOf(drawable(rig.arm))).model.parameters, "one the document has is used as it is")

		val ungrouped = before.copy(parameterTree = emptyList())

		assertEquals(emptyList(), ungrouped.pasted(model.copyOf(drawable(rig.arm))).model.parameterTree, "with no groups the panel shows the flat list")
	}

	@Test
	fun aParameterOnlyAMissingParentUsedIsNotAdded() {
		val before = model.without(rig.lower).without(rig.upper).without(rig.warp).withParameterDeleted(rig.upperPivot).withParameterDeleted(rig.warpLattice)
		val pasted = before.pasted(model.copyOf(drawable(rig.hand)))

		assertEquals(emptyMap(), pasted.addedParameters)
		assertEquals(before.parameters, pasted.model.parameters)
		assertEquals(before.parameterTree, pasted.model.parameterTree)
	}

	@Test
	fun aTileThatIsGoneIsAddedBackOffThePageWithItsArtworkEntry() {
		val withoutLoose = model.withDrawableDeleted(rig.loose).withTileDeleted(rig.looseTile).let { left -> left.copy(sources = left.sources.filter { source -> source.id != rig.looseArt }) }
		val pinned = model.copy(atlas = model.atlas.copy(tiles = model.atlas.tiles.map { tile -> tile.copy(pinned = true) }))
		val pasted = withoutLoose.pasted(pinned.copyOf(drawable(rig.loose)))
		val tile = pasted.model.atlas.tileById.getValue(rig.looseTile)

		assertEquals(listOf(rig.looseTile), pasted.tilesToPack)
		assertNull(tile.placement)
		assertTrue(!tile.pinned, "a tile on no page has no place to keep")
		assertEquals(rig.looseArt, tile.source?.sourceId)
		assertEquals(model.sources.toSet(), pasted.model.sources.toSet())
		assertEquals(rig.looseTile, pasted.copyOf(rig.loose).atlasTileId)

		val untouched = model.pasted(model.copyOf(drawable(rig.loose)))

		assertEquals(emptyList(), untouched.tilesToPack)
		assertSame(model.sources.first(), untouched.model.sources.first())
		assertEquals(model.atlas, untouched.model.atlas)
	}

	@Test
	fun aDeformersPartIsTheCopyThenTheOriginalThenNone() {
		assertEquals(PartId("body_001"), model.pasted(model.copyOf(part(rig.body), deformer(rig.upper))).copyOf(rig.upper).partId)

		val alone = model.copyOf(deformer(rig.upper))

		assertEquals(rig.body, model.pasted(alone).copyOf(rig.upper).partId)
		assertNull(model.withPartDeleted(rig.body, cascade = true).pasted(alone).copyOf(rig.upper).partId)
	}

	@Test
	fun aGlueWeldsTheCopiesAndKeepsItsIdOnlyWhenFree() {
		val objects = model.copyOf(drawable(rig.arm), drawable(rig.hand))
		val pasted = model.pasted(objects)
		val glue = pasted.model.glues.last()

		assertEquals(2, pasted.model.glues.size)
		assertSame(model.glues.single(), pasted.model.glues.first())
		assertEquals(DrawableId("arm_001") to DrawableId("hand_001"), glue.meshA to glue.meshB)
		assertNull(glue.id)
		assertSame(model.glues.single().pairs, glue.pairs)

		assertEquals("Glue__arm__hand", model.withDrawableDeleted(rig.arm).pasted(objects).model.glues.single().id)
	}

	// Texture coordinates.

	@Test
	fun aRepackBetweenCopyAndPasteKeepsTheArtUnderTheMesh() {
		val objects = model.copyOf(drawable(rig.arm))
		val placements = model.atlas.tiles.associate { tile -> tile.id to AtlasPlacement(pageIndex = 0, positionX = 40f, positionY = 8f, scaleX = 0.5f, scaleY = 0.5f, rotationDegrees = 90f) }
		val repacked = model.withAtlasRepack(listOf(AtlasPage(128, 32)), placements)
		val pasted = repacked.pasted(objects)
		val pastedUvs = assertNotNull(pasted.copyOf(rig.arm).mesh).uvs

		assertContentEquals(assertNotNull(repacked.drawableOf(rig.arm).mesh).uvs, pastedUvs, "it samples what the original samples")

		val artBefore = applyAffine(assertNotNull(model.drawableOf(rig.arm).mesh).uvs, assertNotNull(model.atlas.storedToArtAffineForTile(rig.armTile)))
		val artAfter = applyAffine(pastedUvs, assertNotNull(pasted.model.atlas.storedToArtAffineForTile(rig.armTile)))

		artBefore.forEachIndexed { index, expected -> assertEquals(expected, artAfter[index], 1e-4f) }
	}

	@Test
	fun coordinatesNothingMovedAreNotRewritten() {
		val pasted = model.pasted(model.copyOf(drawable(rig.arm)))

		assertSame(model.drawableOf(rig.arm).mesh?.uvs, pasted.copyOf(rig.arm).mesh?.uvs)
	}

	// Art reloaded between copy and paste.

	private val armLayer = SourceLayerRef(rig.armArt, "layer-arm", stableKey = true)
	private val reloadedTile = AtlasTileId("arm~1")

	/** Returns the model with the arm layer listed at [frame] in its artwork source. */
	private fun PuppetModel.withArmLayerAt(frame: ArtFrame): PuppetModel =
		copy(
			sources =
				sources.map { source ->
					if (source.id == rig.armArt) source.copy(layers = listOf(ArtSourceLayer(armLayer.layerKey, "arm", "", frame.left, frame.top, frame.width, frame.height, visible = true))) else source
				},
		)

	/** Replaces the tile lineage with [tile] and updates the arm layer entry to [frame]. */
	private fun PuppetModel.reloadedOnto(tile: AtlasTile, frame: ArtFrame): PuppetModel =
		copy(
			atlas = atlas.copy(tiles = atlas.tiles.filter { held -> held.id.lineageRoot != tile.id.lineageRoot } + tile),
			drawables = drawables.map { drawable -> if (drawable.atlasTileId?.lineageRoot == tile.id.lineageRoot) drawable.copy(atlasTileId = tile.id) else drawable },
		).withArmLayerAt(frame)

	private fun armTileOf(frame: ArtFrame, placement: AtlasPlacement?): AtlasTile =
		AtlasTile(reloadedTile, "arm", frame.width, frame.height, placement, armLayer, replaces = rig.armTile)

	/** Returns canvas pixel coordinates sampled by each vertex of [drawable]. */
	private fun PuppetModel.canvasPixelsUnder(drawable: Drawable): List<Float> {
		val tile = atlas.tileById.getValue(assertNotNull(drawable.atlasTileId))
		val layer = assertNotNull(artLayerOf(assertNotNull(tile.source)))
		val artUvs = applyAffine(assertNotNull(drawable.mesh).uvs, assertNotNull(atlas.storedToArtAffineForTile(tile.id)))

		return artUvs.mapIndexed { component, value -> if (component % 2 == 0) layer.left + value * tile.width else layer.top + value * tile.height }
	}

	private fun assertSamePixels(expected: List<Float>, actual: List<Float>) {
		assertEquals(expected.size, actual.size)
		expected.forEachIndexed { index, value -> assertEquals(value, actual[index], 1e-3f, "component $index") }
	}

	private val firstFrame = ArtFrame(left = 10, top = 20, width = 16, height = 16)
	private val grownFrame = ArtFrame(left = 6, top = 17, width = 24, height = 20)
	private val turned = AtlasPlacement(pageIndex = 0, positionX = 40f, positionY = 8f, scaleX = 0.5f, scaleY = 0.5f, rotationDegrees = 90f)

	@Test
	fun artReloadedAfterTheCopyIsWhatThePasteShows() {
		val before = model.withArmLayerAt(firstFrame)
		val reloaded = before.reloadedOnto(armTileOf(grownFrame, turned), grownFrame)
		val pasted = reloaded.pasted(before.copyOf(drawable(rig.arm)))

		assertEquals(reloadedTile, pasted.copyOf(rig.arm).atlasTileId)
		assertEquals(reloaded.atlas, pasted.model.atlas, "a lineage never has two tiles")
		assertEquals(emptyList(), pasted.tilesToPack)
		assertSamePixels(before.canvasPixelsUnder(before.drawableOf(rig.arm)), pasted.model.canvasPixelsUnder(pasted.copyOf(rig.arm)))
	}

	@Test
	fun aReloadUndoneAfterTheCopyPutsTheFirstArtUnderThePaste() {
		val before = model.withArmLayerAt(firstFrame)
		val reloaded = before.reloadedOnto(armTileOf(grownFrame, turned), grownFrame)
		val pasted = before.pasted(reloaded.copyOf(drawable(rig.arm)))

		assertEquals(rig.armTile, pasted.copyOf(rig.arm).atlasTileId)
		assertEquals(before.atlas, pasted.model.atlas)
		assertSamePixels(reloaded.canvasPixelsUnder(reloaded.drawableOf(rig.arm)), pasted.model.canvasPixelsUnder(pasted.copyOf(rig.arm)))
	}

	/** A reload undone and reapplied can reuse the same tile id for art of a different size. */
	@Test
	fun theSameTileIdOverArtOfAnotherSizeIsArtThatWasReloaded() {
		val shrunkFrame = ArtFrame(left = 12, top = 25, width = 8, height = 10)
		val before = model.withArmLayerAt(firstFrame)
		val copied = before.reloadedOnto(armTileOf(grownFrame, turned), grownFrame)
		val document = before.reloadedOnto(armTileOf(shrunkFrame, turned), shrunkFrame)
		val pasted = document.pasted(copied.copyOf(drawable(rig.arm)))

		assertEquals(reloadedTile, pasted.copyOf(rig.arm).atlasTileId)
		assertSamePixels(copied.canvasPixelsUnder(copied.drawableOf(rig.arm)), pasted.model.canvasPixelsUnder(pasted.copyOf(rig.arm)))
	}

	/** When the source never recorded layer bounds, assume the art stayed at its original position. */
	@Test
	fun artWithNoRecordedPlaceIsTakenNotToHaveMoved() {
		val before = model.withArmLayerAt(firstFrame)
		val stayed = ArtFrame(left = firstFrame.left, top = firstFrame.top, width = grownFrame.width, height = grownFrame.height)
		val reloaded = before.reloadedOnto(armTileOf(stayed, turned), stayed)
		val expected = reloaded.pasted(before.copyOf(drawable(rig.arm))).copyOf(rig.arm)
		val unlisted = reloaded.pasted(model.copyOf(drawable(rig.arm))).copyOf(rig.arm)

		assertContentEquals(assertNotNull(expected.mesh).uvs, assertNotNull(unlisted.mesh).uvs)
	}

	/** Only art that previously had a page placement is queued for repacking. */
	@Test
	fun onlyArtThatWasOnAPageHasToBePacked() {
		val before = model.withArmLayerAt(firstFrame)
		val unplaced = before.reloadedOnto(armTileOf(grownFrame, placement = null), grownFrame)

		assertEquals(listOf(reloadedTile), unplaced.pasted(before.copyOf(drawable(rig.arm), drawable(rig.hand))).tilesToPack, "once, for two drawables on it")
		assertEquals(emptyList(), unplaced.pasted(unplaced.copyOf(drawable(rig.arm))).tilesToPack)
	}

	// Array isolation.

	@Test
	fun editingAPastedObjectChangesNeitherTheOriginalNorTheCopy() {
		val objects = model.copyOf(drawable(rig.arm), deformer(rig.upper))
		val pasted = model.pasted(objects)
		val original = model.drawableOf(rig.arm)
		val copy = pasted.copyOf(rig.arm)

		assertNotSame(original.mesh?.positions, copy.mesh?.positions)
		assertNotSame(original.mesh?.localPositions, copy.mesh?.localPositions)
		assertNotSame(original.skin?.influences?.first()?.restPositions, copy.skin?.influences?.first()?.restPositions)
		assertNotSame(original.geometryGrid?.cells?.first(), copy.geometryGrid?.cells?.first())
		assertNotSame(original.skin?.influences?.first()?.offsetGrid?.cells?.first(), copy.skin?.influences?.first()?.offsetGrid?.cells?.first())
		assertNotSame((model.deformerById.getValue(rig.upper) as Deformer.Rotation).geometryGrid?.cells?.first(), (pasted.copyOf(rig.upper) as Deformer.Rotation).geometryGrid?.cells?.first())
		assertSame(original, objects.model.drawables.single(), "the copy still holds the original's own arrays")
		assertContentEquals(original.mesh?.localPositions, copy.mesh?.localPositions)
	}

	@Test
	fun aMeshWhoseTwoPositionArraysAreOneStaysThatWay() {
		val shared = rig.triangle(DrawableId("shared")).copy(mesh = DrawableMesh.withLocalEqualToCanvas(FloatArray(6), FloatArray(6), intArrayOf(0, 1, 2)))
		val with = model.copy(drawables = model.drawables + shared, rootChildren = model.rootChildren + OrgChild.Drawable(shared.id))
		val mesh = assertNotNull(with.pasted(with.copyOf(drawable(shared.id))).copyOf(shared.id).mesh)

		assertSame(mesh.positions, mesh.localPositions)
	}
}