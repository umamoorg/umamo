package org.umamo.interop.skinning

import org.umamo.interop.diffPuppetModels
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.BlendMode
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Part
import org.umamo.runtime.model.PartComposite
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Which session changes reach a lifted chain, over the chain built by hand ([stripPuppet]): a CMO3 export writes
 * none of a session whose changes reach one, so each rule is pinned from both sides, the change that reaches and
 * the one beside it that does not.
 */
class LiftedChainReachTest {
	private val otherTile = AtlasTileId("other-art")
	private val extraId = DrawableId("Extra")
	private val newPartId = PartId("New")

	/** The rig with its art placed on a page, as a file read from disk has it. */
	private val stored =
		stripPuppet().let { puppet ->
			puppet
				.copy(
					atlas =
						PuppetAtlas(
							pages = listOf(AtlasPage(64, 64)),
							tiles =
								listOf(
									AtlasTile(RIG_TILE, "strip", 20, 20, AtlasPlacement(0, 0f, 0f, 1f, 1f, 0f)),
									AtlasTile(otherTile, "other", 8, 8, AtlasPlacement(0, 32f, 0f, 1f, 1f, 0f)),
								),
						),
				).withDrawable(RIG_OTHER) { other -> other.copy(atlasTileId = otherTile) }
		}

	/** The chain lifted as its hidden original, with its part taken out. */
	private val lift = liftSkinningChains(stored, listOf(stripChain(stored)))
	private val baseline = lift.puppet
	private val chain = lift.lifted.single()

	/** A drawable the file does not hold. */
	private val extra: Drawable = rigMesh(extraId, "Extra", RIG_HEAD, intArrayOf(0, 1, 2), 0f, intArrayOf(0, 1, 2), null).copy(atlasTileId = null)

	private fun reached(edited: PuppetModel, chains: List<LiftedChain> = lift.lifted, from: PuppetModel = baseline): List<DrawableId> =
		liftedChainsReachedBy(diffPuppetModels(from, edited), from, edited, chains).map { reachedChain -> reachedChain.drawableId }

	private fun PuppetModel.withRootDrawable(drawable: Drawable): PuppetModel = copy(drawables = drawables + drawable, rootChildren = rootChildren + OrgChild.Drawable(drawable.id))

	private fun PuppetModel.withRootPart(part: Part): PuppetModel = copy(parts = parts + part, rootChildren = rootChildren + OrgChild.Part(part.id))

	/** The chain's record standing in other child lists, to set one rule apart from the child-list rule. */
	private fun chainStandingIn(childLists: Set<PartId?>): LiftedChain = LiftedChain(chain.drawableId, chain.segmentIds, chain.segmentVertices, chain.originalId, chain.removedPartId, chain.refiledDeformerIds, childLists)

	@Test
	fun theRigLiftsAsTheTestsBelowAssume() {
		assertEquals(emptyList(), lift.refused)
		assertEquals(RIG_ORIGINAL, chain.drawableId)
		assertEquals(RIG_SKINNING_PART, chain.removedPartId)
		assertEquals(setOf<PartId?>(RIG_PART, RIG_SKINNING_PART), chain.childLists)
		assertEquals(listOf(RIG_ORIGINAL), baseline.drawable(RIG_OTHER).maskedBy, "the other drawable is masked by the lifted one")
		assertEquals(RIG_TILE, baseline.drawable(RIG_ORIGINAL).atlasTileId)
	}

	@Test
	fun anUnchangedSessionReachesNothing() {
		assertEquals(emptyList(), reached(baseline))
	}

	/** Changes to what stands beside a chain: each is written onto its own file object, so none reaches it. */
	@Test
	fun changesElsewhereReachNothing() {
		val nothing = emptyList<DrawableId>()

		assertEquals(nothing, reached(baseline.withDrawable(RIG_OTHER) { other -> other.copy(name = "Renamed") }), "a drawable masked by the chain, renamed")
		assertEquals(nothing, reached(baseline.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = emptyList()) }), "its mask list emptied")
		assertEquals(nothing, reached(baseline.withPart(RIG_PART) { part -> part.copy(name = "Renamed") }), "the part the chain stands in, renamed")
		assertEquals(nothing, reached(baseline.withPart(RIG_PART) { part -> part.copy(composite = part.composite.copy(blendMode = BlendMode.Multiply)) }), "its composite changed, masked by nothing")
		assertEquals(nothing, reached(baseline.copy(deformers = baseline.deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_BONE_ROOT).copy(name = "Renamed") else deformer })), "one of the chain's bones, renamed")
		assertEquals(nothing, reached(baseline.copy(parameters = baseline.parameters.map { parameter -> parameter.copy(name = "Renamed") })), "the parameter the chain is keyed on, renamed")
		assertEquals(nothing, reached(baseline.withRootDrawable(extra)), "a new drawable at the root")
		assertEquals(nothing, reached(baseline.withRootPart(Part(id = newPartId, name = "New", children = emptyList()))), "a new part at the root")
		assertEquals(
			nothing,
			reached(baseline.withRootDrawable(extra).copy(glues = listOf(Glue(RIG_OTHER, extraId, listOf(GluePair(0, 0, 0.5f, 0.5f)))))),
			"a glue between two other drawables",
		)
	}

	@Test
	fun aChangedOrDeletedLiftedDrawableReachesItsChain() {
		assertEquals(listOf(RIG_ORIGINAL), reached(baseline.withDrawable(RIG_ORIGINAL) { lifted -> lifted.copy(name = "Renamed") }))

		// Deleted, read against a record standing in no list, so the delete itself is what reaches it.
		val deleted =
			baseline
				.copy(drawables = baseline.drawables.filter { drawable -> drawable.id != RIG_ORIGINAL })
				.withPart(RIG_PART) { part -> part.copy(children = part.children.filter { child -> child != OrgChild.Drawable(RIG_ORIGINAL) }) }
				.withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = emptyList()) }

		assertEquals(listOf(RIG_ORIGINAL), reached(deleted, listOf(chainStandingIn(emptySet()))))
	}

	@Test
	fun aRebuiltChildListReachesTheChainsThatStoodInIt() {
		val reordered = baseline.withPart(RIG_PART) { part -> part.copy(children = part.children.reversed()) }
		val newRootChild = baseline.withRootDrawable(extra)
		// The part gone, with what it held moved to the root.
		val partDeleted = baseline.copy(parts = baseline.parts.filter { part -> part.id != RIG_PART }, rootChildren = baseline.part(RIG_PART).children)

		assertEquals(listOf(RIG_ORIGINAL), reached(reordered), "the list the chain stands in")
		assertEquals(emptyList(), reached(reordered, listOf(chainStandingIn(setOf(null)))), "a list it does not stand in")
		assertEquals(listOf(RIG_ORIGINAL), reached(newRootChild, listOf(chainStandingIn(setOf(null)))), "the root's list, for a chain standing at the root")
		assertEquals(listOf(RIG_ORIGINAL), reached(partDeleted), "the part it stands in, deleted")
	}

	@Test
	fun somethingNewUnderAnIdTheFileHoldsReachesTheChain() {
		val segmentAgain = extra.copy(id = RIG_SEGMENT_TIP)
		val partAgain = Part(id = RIG_SKINNING_PART, name = "Again", children = emptyList())

		assertEquals(listOf(RIG_ORIGINAL), reached(baseline.withRootDrawable(segmentAgain)), "a drawable under a segment's id")
		assertEquals(listOf(RIG_ORIGINAL), reached(baseline.withRootPart(partAgain)), "a part under the id of the part taken out")

		// A chain lifted as its root segment keeps that segment's id, and the file holds the others.
		val rootLift = liftSkinningChains(stored, listOf(stripChain(stored, withOriginal = false)))

		assertEquals(RIG_SEGMENT_ROOT, rootLift.lifted.single().drawableId)
		assertEquals(listOf(RIG_SEGMENT_ROOT), reached(rootLift.puppet.withRootDrawable(segmentAgain), rootLift.lifted, rootLift.puppet), "the same, for a chain that is its root segment")
	}

	@Test
	fun aGlueOrAMaskListNamingTheLiftedDrawableReachesItsChain() {
		val glued = baseline.copy(glues = listOf(Glue(RIG_ORIGINAL, RIG_OTHER, listOf(GluePair(0, 0, 0.5f, 0.5f)))))
		val gluedAsSecondMesh = baseline.copy(glues = listOf(Glue(RIG_OTHER, RIG_ORIGINAL, listOf(GluePair(0, 0, 0.5f, 0.5f)))))
		val maskListChanged = baseline.withRootDrawable(extra).withDrawable(RIG_OTHER) { other -> other.copy(maskedBy = other.maskedBy + extraId) }
		val newDrawableMasked = baseline.withRootDrawable(extra.copy(maskedBy = listOf(RIG_ORIGINAL)))
		val partMasked = baseline.withPart(RIG_PART) { part -> part.copy(composite = part.composite.copy(maskedBy = listOf(RIG_ORIGINAL))) }
		// A part mask is written as the drawables under that part, the lifted one among them.
		val maskedByItsPart = baseline.withRootPart(Part(id = newPartId, name = "New", children = emptyList(), composite = PartComposite(maskedByParts = listOf(RIG_PART))))

		assertEquals(listOf(RIG_ORIGINAL), reached(glued), "a new glue onto it")
		assertEquals(listOf(RIG_ORIGINAL), reached(gluedAsSecondMesh), "a new glue onto it as the glue's second mesh")
		assertEquals(listOf(RIG_ORIGINAL), reached(maskListChanged), "a mask list that names it, rewritten")
		assertEquals(listOf(RIG_ORIGINAL), reached(newDrawableMasked), "a new drawable masked by it")
		assertEquals(listOf(RIG_ORIGINAL), reached(partMasked), "a part's composite masked by it")
		assertEquals(listOf(RIG_ORIGINAL), reached(maskedByItsPart), "a new part masked by the part it stands in")
	}

	@Test
	fun movedOrRepaintedArtReachesTheChainsOnIt() {
		val withTile = { id: AtlasTileId, change: (AtlasTile) -> AtlasTile -> baseline.copy(atlas = baseline.atlas.copy(tiles = baseline.atlas.tiles.map { tile -> if (tile.id == id) change(tile) else tile })) }
		val moved = { tile: AtlasTile -> tile.copy(placement = AtlasPlacement(0, 40f, 40f, 1f, 1f, 0f)) }

		assertEquals(listOf(RIG_ORIGINAL), reached(withTile(RIG_TILE, moved)), "the chain's art placed elsewhere")
		assertEquals(
			listOf(RIG_ORIGINAL),
			reached(withTile(RIG_TILE) { tile -> tile.copy(id = AtlasTileId("${RIG_TILE.raw}~1"), replaces = RIG_TILE) }),
			"the chain's art repainted",
		)
		assertEquals(emptyList(), reached(withTile(RIG_TILE) { tile -> tile.copy(name = "Renamed") }), "the chain's art renamed")
		assertEquals(emptyList(), reached(withTile(otherTile, moved)), "other art placed elsewhere")
	}

	/**
	 * A deformer the file files under the part the lift took out is filed under the part that held it.  Moving it to
	 * another part is written against the part the model has it under, so it reaches the chain; what else changes on
	 * it, and another deformer's move, do not.
	 */
	@Test
	fun movingADeformerTheLiftRefiledReachesItsChain() {
		val filedUnderThePart = stored.copy(deformers = stored.deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_BONE_ROOT, RIG_SKINNING_PART) else deformer })
		val refiled = liftSkinningChains(filedUnderThePart, listOf(stripChain(filedUnderThePart)))
		val from = refiled.puppet
		val withNewPart = from.withRootPart(Part(id = newPartId, name = "New", children = emptyList()))
		val moved = { id: DeformerId -> withNewPart.copy(deformers = withNewPart.deformers.map { deformer -> if (deformer.id == id) rigBone(id, deformer.parent, newPartId) else deformer }) }
		val renamed = from.copy(deformers = from.deformers.map { deformer -> if (deformer.id == RIG_BONE_TIP) rigBone(RIG_BONE_TIP, RIG_BONE_ROOT).copy(name = "Renamed") else deformer })

		assertEquals(listOf(RIG_BONE_TIP), refiled.lifted.single().refiledDeformerIds)
		assertEquals(listOf(RIG_ORIGINAL), reached(moved(RIG_BONE_TIP), refiled.lifted, from), "the re-filed deformer, moved to another part")
		assertEquals(emptyList(), reached(moved(RIG_BONE_ROOT), refiled.lifted, from), "another deformer, moved")
		assertEquals(emptyList(), reached(renamed, refiled.lifted, from), "the re-filed deformer, renamed")
	}

	/** Which input every drawable shows is written drawable by drawable, so the switch reaches every chain. */
	@Test
	fun aDisplayModeSwitchReachesEveryChain() {
		assertEquals(listOf(RIG_ORIGINAL), reached(baseline.copy(rendersFromSourceLayers = !baseline.rendersFromSourceLayers)))
	}
}