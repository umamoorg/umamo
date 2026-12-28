package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.edit.structure.withPartDeleted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Pins what a paste does with ids, names, and references when the copy is from another document.  The document pasted
 * into is the rig as well, so every id in the copy is one this document has for something else.
 */
class ObjectPasteFromAnotherDocumentTest {
	private val rig = ClipboardTestRig
	private val model = rig.model()

	private fun drawable(id: DrawableId) = SelectionTarget.Drawable(id)

	private fun deformer(id: DeformerId) = SelectionTarget.Deformer(id)

	private fun part(id: PartId) = SelectionTarget.Part(id)

	private fun copyOf(vararg targets: SelectionTarget): ObjectCopy = assertNotNull(model.objectCopyOf(targets.toList()))

	/** A paste from another document, over this model opened as [opened], that leaves what falls to another parent where it is. */
	private fun PuppetModel.pastedFromAnother(
		objects: ObjectCopy,
		active: SelectionTarget? = null,
		lastPaste: Map<SelectionTarget, SelectionTarget> = emptyMap(),
		opened: PuppetModel = this,
	): PastedObjects {
		val from = CopiedFrom.AnotherDocument(opened, rig.artOf(objects))

		return withObjectsPasted(objects, pasteLandingFor(objects, active, lastPaste, from), from) { _, unwrapped, _ -> unwrapped }
	}

	private fun PastedObjects.copyOf(id: DrawableId): Drawable = model.drawables.single { drawable -> drawable.id == drawableCopies.getValue(id) }

	private fun PastedObjects.copyOf(id: DeformerId): Deformer = model.deformerById.getValue(deformerCopies.getValue(id))

	private fun PuppetModel.childrenOf(id: PartId?): List<String> =
		(if (id == null) rootChildren else partById.getValue(id).children).map { child ->
			when (child) {
				is OrgChild.Drawable -> child.id.raw
				is OrgChild.Part -> child.id.raw
			}
		}

	// References.

	@Test
	fun aDrawableIsTiedToNothingByAnIdThatIsTheSameHere() {
		val pasted = model.pastedFromAnother(copyOf(drawable(rig.arm)))
		val arm = pasted.copyOf(rig.arm)

		assertNull(arm.parentDeformerId)
		assertEquals(emptyList(), arm.maskedBy)
		assertNull(arm.skin)
		assertEquals(
			listOf(DroppedReference.Mask(drawable(arm.id), drawable(rig.mask)), DroppedReference.Weights(arm.id, rig.lower), DroppedReference.Weights(arm.id, rig.spare)),
			pasted.droppedReferences,
		)
		assertEquals(model.deformers, pasted.model.deformers, "none of the parents it had there is added")
	}

	@Test
	fun aDeformerIsTiedToNothingEither() {
		val upper = model.pastedFromAnother(copyOf(deformer(rig.upper))).copyOf(rig.upper)

		assertNull(upper.parent)
		assertNull(upper.partId)
	}

	@Test
	fun aPartIsClippedOnlyByWhatWasCopiedWithIt() {
		val pasted = model.pastedFromAnother(copyOf(part(rig.body)))
		val composite = pasted.model.partById.getValue(PartId("body_001")).composite

		assertEquals(emptyList(), composite.maskedBy, "loose was not copied")
		assertEquals(listOf(PartId("inner_001")), composite.maskedByParts, "inner is inside it")
	}

	@Test
	fun whatWasCopiedTogetherStaysTiedTogether() {
		val pasted = model.pastedFromAnother(copyOf(part(rig.body), deformer(rig.upper), deformer(rig.lower), deformer(rig.spare)))
		val arm = pasted.copyOf(rig.arm)

		assertEquals(DeformerId("upper_001"), arm.parentDeformerId)
		assertEquals(DeformerId("lower_001"), pasted.copyOf(rig.hand).parentDeformerId)
		assertEquals(listOf(DrawableId("mask_001")), arm.maskedBy)
		assertEquals(listOf(DeformerId("lower_001"), DeformerId("spare_001")), arm.skin?.influences?.map { influence -> influence.deformerId })
		assertEquals(PartId("body_001"), pasted.copyOf(rig.upper).partId)
		assertEquals(DrawableId("arm_001") to DrawableId("hand_001"), pasted.model.glues.last().let { glue -> glue.meshA to glue.meshB })
	}

	/** Its texture is found through its tile alone: a page number or another drawable's id would be this document's. */
	@Test
	fun aDrawableKeepsNoWordOfTheOtherDocumentsPages() {
		val onPage = model.copy(drawables = model.drawables.map { drawable -> drawable.copy(texturePage = 1) })
		val pasted = model.pastedFromAnother(assertNotNull(onPage.objectCopyOf(listOf(drawable(rig.hand), drawable(rig.loose)))))

		for (id in listOf(rig.hand, rig.loose)) {
			assertNull(pasted.copyOf(id).textureSourceId)
			assertEquals(-1, pasted.copyOf(id).texturePage)
		}

		assertEquals(1, onPage.pastedInPlace(drawable(rig.hand)).texturePage, "in its own document the page is its own")
	}

	private fun PuppetModel.pastedInPlace(target: SelectionTarget.Drawable): Drawable =
		withObjectsPasted(assertNotNull(objectCopyOf(listOf(target))), PasteLanding.BesideOriginals()) { _, unwrapped, _ -> unwrapped }.copyOf(target.id)

	// Ids and names.

	@Test
	fun anIdNothingHereHasIsKept() {
		val without = model.withDrawableDeleted(rig.loose).withDeformerDeleted(rig.spare, emptyMap()).withPartDeleted(rig.extra, cascade = true)
		val pasted = without.pastedFromAnother(copyOf(drawable(rig.loose), deformer(rig.spare), part(rig.extra)))

		assertEquals(rig.loose, pasted.drawableCopies.getValue(rig.loose))
		assertEquals(rig.spare, pasted.deformerCopies.getValue(rig.spare))
		assertEquals(rig.extra, pasted.partCopies.getValue(rig.extra))
		assertEquals("loose", pasted.copyOf(rig.loose).name)
	}

	/** An export patches the opened file by id, so a pasted object under a deleted one's id would be written over it. */
	@Test
	fun anIdTheOpenedFileHadIsTakenAfterItsObjectIsDeleted() {
		val without = model.withDrawableDeleted(rig.loose).withDeformerDeleted(rig.spare, emptyMap()).withPartDeleted(rig.extra, cascade = true)
		val pasted = without.pastedFromAnother(copyOf(drawable(rig.loose), deformer(rig.spare), part(rig.extra)), opened = model)

		assertEquals(DrawableId("loose_001"), pasted.drawableCopies.getValue(rig.loose))
		assertEquals(DeformerId("spare_001"), pasted.deformerCopies.getValue(rig.spare))
		assertEquals(PartId("extra_001"), pasted.partCopies.getValue(rig.extra))
		assertEquals("loose", pasted.copyOf(rig.loose).name, "its name is free, and names are not what an export goes by")
	}

	@Test
	fun aGlueTakesNoIdTheOpenedFileHad() {
		val objects = copyOf(drawable(rig.arm), drawable(rig.hand))
		val without = model.withDrawableDeleted(rig.arm)

		assertEquals("Glue__arm__hand", without.pastedFromAnother(objects).model.glues.single().id)
		assertNull(without.pastedFromAnother(objects, opened = model).model.glues.single().id)
	}

	/** The hand here is a copy of a drawable that is gone, and its texture is still found under that one's id. */
	@Test
	fun anIdATextureIsFoundByIsTaken() {
		val named = model.copy(drawables = model.drawables.map { drawable -> if (drawable.id == rig.loose) drawable.copy(id = rig.handTexture) else drawable }, rootChildren = listOf(OrgChild.Drawable(rig.handTexture)))
		val pasted = model.pastedFromAnother(assertNotNull(named.objectCopyOf(listOf(drawable(rig.handTexture)))))

		assertEquals(DrawableId("hand-original_001"), pasted.drawableCopies.getValue(rig.handTexture))
	}

	/** In its own document an object that is back under its own id keeps a name others have; here it was never there. */
	@Test
	fun aNameThatIsTakenIsNumberedThoughTheIdWasFree() {
		val named =
			model.copy(
				drawables = model.drawables.map { drawable -> if (drawable.id == rig.loose) drawable.copy(id = DrawableId("other"), name = "arm") else drawable },
				rootChildren = listOf(OrgChild.Drawable(DrawableId("other"))),
			)
		val pasted = model.pastedFromAnother(assertNotNull(named.objectCopyOf(listOf(drawable(DrawableId("other"))))))

		assertEquals(DrawableId("other"), pasted.drawableCopies.getValue(DrawableId("other")))
		assertEquals("arm.001", pasted.copyOf(DrawableId("other")).name)
	}

	// Where they land.

	@Test
	fun withNothingActiveTheyGoToTheEnd() {
		val pasted = model.pastedFromAnother(copyOf(drawable(rig.hand), part(rig.inner), deformer(rig.upper))).model

		assertEquals(listOf("body", "loose", "extra", "hand_001", "inner_001"), pasted.childrenOf(null))
		assertEquals(model.partById.getValue(rig.body).children, pasted.partById.getValue(rig.body).children)
		assertEquals(model.deformers.map { deformer -> deformer.id } + DeformerId("upper_001"), pasted.deformers.map { deformer -> deformer.id })
	}

	/** The active object has the id of a copied one, which here says nothing. */
	@Test
	fun anActiveObjectWithACopiedIdIsAPlaceLikeAnyOther() {
		assertEquals(listOf("mask", "meshless", "body_001"), model.pastedFromAnother(copyOf(part(rig.body)), active = part(rig.inner)).model.childrenOf(rig.inner))
		assertEquals(listOf("hand", "hand_001", "inner", "arm"), model.pastedFromAnother(copyOf(drawable(rig.hand)), active = drawable(rig.hand)).model.childrenOf(rig.body))
	}

	@Test
	fun aSecondPasteLandsAfterTheFirst() {
		val objects = copyOf(part(rig.inner), deformer(rig.upper))
		val first = model.pastedFromAnother(objects, active = part(rig.body))
		val second = first.model.pastedFromAnother(objects, first.active, first.copies)

		assertEquals(listOf("hand", "inner", "arm", "inner_001", "inner_002"), second.model.childrenOf(rig.body))
		assertEquals(listOf("warp", "upper", "lower", "spare", "patch", "upper_001", "upper_002"), second.model.deformers.map { deformer -> deformer.id.raw })
	}

	/** With the first paste gone nothing is left to go beside, and the original's id is another object's. */
	@Test
	fun aPasteAfterTheLastOneIsUndoneGoesToTheEnd() {
		val objects = copyOf(drawable(rig.hand))
		val first = model.pastedFromAnother(objects, active = part(rig.body))
		val from = CopiedFrom.AnotherDocument(model, rig.artOf(objects))
		val again = model.withObjectsPasted(objects, PasteLanding.BesideOriginals(first.copies), from) { _, unwrapped, _ -> unwrapped }

		assertEquals(listOf("body", "loose", "extra", "hand_001"), again.model.childrenOf(null))
	}

	@Test
	fun nothingThatWasHereChanges() {
		val pasted = model.pastedFromAnother(copyOf(part(rig.body), deformer(rig.upper))).model

		model.drawables.forEachIndexed { index, drawable -> assertSame(drawable, pasted.drawables[index]) }
		assertEquals(model.deformers, pasted.deformers.dropLast(1))
		assertEquals(model.parts, pasted.parts.take(model.parts.size))
		assertEquals(model.parameters, pasted.parameters)
		assertEquals(model.parameterTree, pasted.parameterTree)
		assertEquals(model.parameterLinks, pasted.parameterLinks)
	}
}