package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.ParameterNode
import org.umamo.runtime.model.PartId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what a copy holds: what a part brings with it, the parents above, the glue between two copied meshes, and the
 * parameters, tiles, and artwork entries the copied objects use, and no others.
 */
class ObjectCopyTest {
	private val rig = ClipboardTestRig
	private val model = rig.model()

	/**
	 * A copy of [targets] from the rig, which must hold something.
	 *
	 * @param Array<SelectionTarget> targets The objects.
	 * @return ObjectCopy The copy.
	 */
	private fun copyOf(vararg targets: SelectionTarget): ObjectCopy = assertNotNull(model.objectCopyOf(targets.toList()))

	@Test
	fun nothingToCopyGivesNoCopy() {
		assertNull(model.objectCopyOf(emptyList()))
		assertNull(model.objectCopyOf(listOf(SelectionTarget.Drawable(rig.meshless))), "a drawable with no mesh is not copied on its own")
		assertNull(
			model.objectCopyOf(listOf(SelectionTarget.Drawable(DrawableId("gone")), SelectionTarget.Deformer(DeformerId("gone")), SelectionTarget.Part(PartId("gone")))),
			"an object the model does not hold is not copied",
		)
	}

	@Test
	fun aPartBringsItsSubPartsAndDrawablesAndNotTheDeformersFiledInIt() {
		val copy = copyOf(SelectionTarget.Part(rig.body))

		assertEquals(listOf(rig.body, rig.inner), copy.model.parts.map { part -> part.id })
		assertEquals(listOf(rig.hand, rig.mask, rig.meshless, rig.arm), copy.model.drawables.map { drawable -> drawable.id })
		assertEquals(emptyList(), copy.deformerIds, "upper is filed in body and is not copied with it")
		assertEquals(listOf<OrgChild>(OrgChild.Part(rig.body)), copy.model.rootChildren)
		assertEquals(listOf(OrgChild.Drawable(rig.hand), OrgChild.Part(rig.inner), OrgChild.Drawable(rig.arm)), copy.model.partById.getValue(rig.body).children)
		assertEquals(model.partById.getValue(rig.inner).children, copy.model.partById.getValue(rig.inner).children, "a drawable with no mesh is there like any other")
	}

	@Test
	fun anObjectSelectedOnItsOwnAndInsideASelectedPartIsCopiedOnce() {
		val copy = copyOf(SelectionTarget.Drawable(rig.arm), SelectionTarget.Part(rig.inner), SelectionTarget.Part(rig.body))

		assertEquals(listOf(rig.arm, rig.mask, rig.meshless, rig.hand), copy.model.drawables.map { drawable -> drawable.id })
		assertEquals(listOf(rig.inner, rig.body), copy.model.parts.map { part -> part.id })
		assertEquals(listOf<OrgChild>(OrgChild.Part(rig.body)), copy.model.rootChildren)
	}

	@Test
	fun objectsKeepTheGivenOrderAndTheTopLevelFollowsTheOutliner() {
		val copy = copyOf(SelectionTarget.Drawable(rig.loose), SelectionTarget.Drawable(rig.arm), SelectionTarget.Drawable(rig.hand), SelectionTarget.Deformer(rig.spare), SelectionTarget.Deformer(rig.lower))

		assertEquals(listOf(rig.loose, rig.arm, rig.hand), copy.model.drawables.map { drawable -> drawable.id })
		assertEquals(listOf(rig.spare, rig.lower), copy.deformerIds)
		assertEquals(listOf<OrgChild>(OrgChild.Drawable(rig.hand), OrgChild.Drawable(rig.arm), OrgChild.Drawable(rig.loose)), copy.model.rootChildren)
	}

	@Test
	fun aDrawableOffThePartsTreeIsCopiedToTheEndOfTheTopLevel() {
		val stray = rig.triangle(DrawableId("stray"))
		val copy = assertNotNull(model.copy(drawables = listOf(stray) + model.drawables).objectCopyOf(listOf(SelectionTarget.Drawable(stray.id), SelectionTarget.Drawable(rig.loose))))

		assertEquals(listOf<OrgChild>(OrgChild.Drawable(rig.loose), OrgChild.Drawable(stray.id)), copy.model.rootChildren)
	}

	@Test
	fun theParentsAboveAreHeldAndNotCopied() {
		val drawableCopy = copyOf(SelectionTarget.Drawable(rig.hand))

		assertEquals(emptyList(), drawableCopy.deformerIds)
		assertEquals(setOf(rig.warp, rig.upper, rig.lower), drawableCopy.model.deformerById.keys)

		val boneCopy = copyOf(SelectionTarget.Deformer(rig.upper))

		assertEquals(listOf(rig.upper), boneCopy.deformerIds)
		assertEquals(setOf(rig.warp, rig.upper), boneCopy.model.deformerById.keys, "what a bone carries is not copied with it")
	}

	@Test
	fun aGlueIsCopiedOnlyWithBothItsMeshes() {
		val both = copyOf(SelectionTarget.Drawable(rig.arm), SelectionTarget.Drawable(rig.hand))

		assertSame(model.glues.single(), both.model.glues.single())
		assertTrue(copyOf(SelectionTarget.Drawable(rig.arm)).model.glues.isEmpty(), "one mesh of the pair is not enough")
		assertTrue(copyOf(SelectionTarget.Drawable(rig.hand)).model.glues.isEmpty(), "nor is the other")
	}

	/** Each parameter of the rig is keyed by one kind of track, so one missing from the set names the track missed. */
	@Test
	fun everyKindOfTrackBringsItsParameter() {
		assertEquals(
			setOf(rig.armGeometry, rig.armOpacity, rig.armBlend, rig.armLimit, rig.armOffsets, rig.upperPivot, rig.warpLattice),
			copyOf(SelectionTarget.Drawable(rig.arm)).model.parameters.mapTo(HashSet()) { parameter -> parameter.id },
			"the arm's own, and those of the parents above it",
		)
		assertEquals(
			model.parameters.filter { parameter -> parameter.id != rig.unused },
			copyOf(SelectionTarget.Part(rig.body)).model.parameters,
			"the part's and the glue's as well, in the document's order, each as the document has it",
		)
		assertEquals(emptyList(), copyOf(SelectionTarget.Drawable(rig.loose)).model.parameters)
	}

	/** A paste into another document places the parameters it adds by these. */
	@Test
	fun parametersBringTheirGroupAndTheirLinkAndNoOthers() {
		val arm = copyOf(SelectionTarget.Drawable(rig.arm)).model

		assertEquals(model.parameterLinks, arm.parameterLinks)
		assertEquals(model.parameterTree.first(), arm.parameterTree.first())
		assertEquals(arm.parameters.drop(2).map { parameter -> ParameterNode.Param(parameter.id) }, arm.parameterTree.drop(1))

		val hand = copyOf(SelectionTarget.Drawable(rig.hand)).model

		assertEquals(emptyList(), hand.parameterLinks)
		assertEquals(listOf<ParameterNode>(ParameterNode.Param(rig.upperPivot), ParameterNode.Param(rig.warpLattice)), hand.parameterTree, "a group with nothing in it is left out")
	}

	@Test
	fun onlyTheArtTheCopyUsesComesAlong() {
		val copy = copyOf(SelectionTarget.Drawable(rig.arm), SelectionTarget.Drawable(rig.hand))

		assertEquals(listOf(rig.armTile), copy.model.atlas.tiles.map { tile -> tile.id })
		assertEquals(listOf(rig.armArt), copy.model.sources.map { source -> source.id })
		assertEquals(model.atlas.pages, copy.model.atlas.pages, "a placement needs the size of its page")
	}

	@Test
	fun referencesToWhatWasNotCopiedAreLeftForThePaste() {
		val arm = copyOf(SelectionTarget.Drawable(rig.arm)).model.drawables.single()

		assertSame(model.drawables.first { drawable -> drawable.id == rig.arm }, arm)
	}

	/** What another editor has of a copy: its model, which deformers were copied, their order, and the active one. */
	@Test
	fun aCopyIsPutTogetherAgainFromItsModel() {
		val copy = assertNotNull(model.objectCopyOf(listOf(SelectionTarget.Drawable(rig.arm), SelectionTarget.Deformer(rig.spare), SelectionTarget.Deformer(rig.lower)), SelectionTarget.Deformer(rig.lower)))
		val order = copy.deformerOrder.filter(copy.deformerIds::contains)
		val again = assertNotNull(objectCopyFrom(copy.model, copy.deformerIds, order, copy.active))

		assertSame(copy.model, again.model)
		assertEquals(copy.deformerIds, again.deformerIds)
		assertEquals(copy.targets.toList(), again.targets.toList(), "the parents above are not among them")
		assertEquals(copy.active, again.active)
		assertEquals(order, again.deformerOrder)
		assertTrue(again.places.isEmpty())
	}

	@Test
	fun aModelIsNotTakenForACopyItIsNotOf() {
		val copy = copyOf(SelectionTarget.Deformer(rig.lower))
		val gone = DeformerId("gone")

		assertNull(objectCopyFrom(copy.model, copy.deformerIds, copy.deformerIds, SelectionTarget.Deformer(gone)), "the active one is not there")
		assertNull(objectCopyFrom(copy.model, copy.deformerIds, copy.deformerIds, SelectionTarget.Deformer(rig.upper)), "or is only a parent")
		assertNull(objectCopyFrom(copy.model, copy.deformerIds + gone, copy.deformerIds + gone, copy.active), "a deformer is not there")
		assertNull(objectCopyFrom(copy.model, copy.deformerIds, emptyList(), copy.active), "the order leaves one out")
	}
}