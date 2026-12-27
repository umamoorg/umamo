package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.withDeformerDeleted
import org.umamo.edit.structure.withDrawableDeleted
import org.umamo.edit.structure.withPartDeleted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.deriveRenderRoot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Pins where a paste lands: which place each kind of active object picks, and what that place comes to in the parts
 * tree and in the list of deformers.
 */
class PasteLandingTest {
	private val rig = ClipboardTestRig
	private val model = rig.model()

	private fun drawable(id: DrawableId) = SelectionTarget.Drawable(id)

	private fun deformer(id: DeformerId) = SelectionTarget.Deformer(id)

	private fun part(id: PartId) = SelectionTarget.Part(id)

	private fun PuppetModel.copyOf(vararg targets: SelectionTarget): ObjectCopy = assertNotNull(objectCopyOf(targets.toList()))

	/** A paste with [active] the active object, as the paste command makes it. */
	private fun PuppetModel.pasted(objects: ObjectCopy, active: SelectionTarget?, lastPaste: Map<SelectionTarget, SelectionTarget> = emptyMap()): PastedObjects =
		withObjectsPasted(objects, pasteLandingFor(objects, active, lastPaste)) { _, unwrapped, _ -> unwrapped }

	private fun PuppetModel.without(id: DeformerId): PuppetModel = withDeformerDeleted(id, emptyMap())

	/** What a part holds, or the top level for null, by id. */
	private fun PuppetModel.childrenOf(id: PartId?): List<String> =
		(if (id == null) rootChildren else partById.getValue(id).children).map { child ->
			when (child) {
				is OrgChild.Drawable -> child.id.raw
				is OrgChild.Part -> child.id.raw
			}
		}

	private fun PuppetModel.deformerOrder(): List<String> = deformers.map { deformer -> deformer.id.raw }

	// With what was copied still active.

	@Test
	fun eachLandsRightAfterItsOriginalWhileOneOfThemIsActive() {
		val pasted = model.pasted(model.copyOf(drawable(rig.hand), drawable(rig.loose), part(rig.inner), deformer(rig.upper)), active = drawable(rig.hand)).model

		assertEquals(listOf("hand", "hand_001", "inner", "inner_001", "arm"), pasted.childrenOf(rig.body))
		assertEquals(listOf("body", "loose", "loose_001", "extra"), pasted.childrenOf(null))
		assertEquals(listOf("mask_001", "meshless_001"), pasted.childrenOf(PartId("inner_001")))
		assertEquals(listOf("warp", "upper", "upper_001", "lower", "spare", "patch"), pasted.deformerOrder())
		assertEquals(pasted.deriveRenderRoot(), pasted.renderRoot)
	}

	/** Into the selected part would put the second copy inside the first, which the first paste left active. */
	@Test
	fun aPartPastedAgainLandsAfterTheLastPasteAndNotInsideIt() {
		val objects = model.copyOf(part(rig.body))
		val first = model.pasted(objects, active = part(rig.body))
		val second = first.model.pasted(objects, first.active, first.copies)
		val third = second.model.pasted(objects, second.active, second.copies)

		assertEquals(part(PartId("body_001")), first.active)
		assertEquals(listOf("body", "body_001", "body_002", "body_003", "loose", "extra"), third.model.childrenOf(null))
		assertEquals(listOf("hand_001", "inner_001", "arm_001"), third.model.childrenOf(PartId("body_001")))
	}

	@Test
	fun somethingInsideACopiedPartIsNoPlaceToPasteItInto() {
		val objects = model.copyOf(part(rig.body))

		assertEquals(PasteLanding.BesideOriginals(), pasteLandingFor(objects, part(rig.inner), emptyMap()))
		assertEquals(PasteLanding.BesideOriginals(), pasteLandingFor(objects, drawable(rig.arm), emptyMap()))
	}

	@Test
	fun aPasteAfterTheLastOneIsUndoneGoesBesideTheOriginals() {
		val objects = model.copyOf(drawable(rig.hand), deformer(rig.upper))
		val first = model.pasted(objects, active = drawable(rig.hand))
		val again = model.withObjectsPasted(objects, PasteLanding.BesideOriginals(first.copies)) { _, unwrapped, _ -> unwrapped }

		assertEquals(first.model.childrenOf(rig.body), again.model.childrenOf(rig.body))
		assertEquals(first.model.deformerOrder(), again.model.deformerOrder())
	}

	@Test
	fun aSecondPasteOfADeformerIsListedAfterTheFirst() {
		val objects = model.copyOf(deformer(rig.upper))
		val first = model.pasted(objects, active = deformer(rig.upper))
		val second = first.model.pasted(objects, first.active, first.copies)

		assertEquals(listOf("warp", "upper", "upper_001", "upper_002", "lower", "spare", "patch"), second.model.deformerOrder())
	}

	@Test
	fun oneOfThemThatIsGoneGoesBackWhereItWas() {
		val pasted = model.withDrawableDeleted(rig.arm).pasted(model.copyOf(drawable(rig.hand), drawable(rig.arm)), active = drawable(rig.hand)).model

		assertEquals(listOf("hand", "hand_001", "inner", "arm"), pasted.childrenOf(rig.body))
	}

	// With something else active.

	@Test
	fun anotherPartTakesThemAtItsEnd() {
		val pasted = model.pasted(model.copyOf(drawable(rig.loose), drawable(rig.arm)), active = part(rig.inner)).model

		assertEquals(listOf("mask", "meshless", "arm_001", "loose_001"), pasted.childrenOf(rig.inner), "in the order the tree has them")
		assertEquals(model.childrenOf(rig.body), pasted.childrenOf(rig.body))
		assertEquals(model.childrenOf(null), pasted.childrenOf(null))
	}

	@Test
	fun anotherDrawableHasThemRightAfterItInTheOrderTheyWereIn() {
		val objects = model.copyOf(drawable(rig.arm), drawable(rig.hand))

		assertEquals(listOf("body", "loose", "hand_001", "arm_001", "extra"), model.pasted(objects, active = drawable(rig.loose)).model.childrenOf(null))
		assertEquals(listOf("mask", "hand_001", "arm_001", "meshless"), model.pasted(objects, active = drawable(rig.mask)).model.childrenOf(rig.inner))
	}

	// With nothing, or a deformer, active.

	@Test
	fun withNothingOrADeformerActiveTheyGoBackWhereTheyWereCopiedFrom() {
		val objects = model.copyOf(drawable(rig.arm), drawable(rig.loose))
		val expected = listOf("hand", "inner", "arm", "arm_001")

		assertEquals(PasteLanding.WhereCopiedFrom, pasteLandingFor(objects, null, emptyMap()))
		assertEquals(expected, model.pasted(objects, active = null).model.childrenOf(rig.body))
		assertEquals(expected, model.pasted(objects, active = deformer(rig.spare)).model.childrenOf(rig.body))
		assertEquals(listOf("body", "loose", "loose_001", "extra"), model.pasted(objects, active = null).model.childrenOf(null))
	}

	/** What a cut and a paste do: everything is back at the place it had, the first of a part's children included. */
	@Test
	fun whatWasDeletedGoesBackToTheSamePlace() {
		val objects = model.copyOf(drawable(rig.hand), drawable(rig.arm), drawable(rig.loose), deformer(rig.warp), deformer(rig.lower))
		val left = model.withDrawableDeleted(rig.hand).withDrawableDeleted(rig.arm).withDrawableDeleted(rig.loose).without(rig.lower).without(rig.warp)
		val pasted = left.pasted(objects, active = null).model

		assertEquals(model.childrenOf(rig.body), pasted.childrenOf(rig.body))
		assertEquals(model.childrenOf(null), pasted.childrenOf(null))
		assertEquals(model.deformerOrder(), pasted.deformerOrder())
	}

	@Test
	fun severalInARowThatWereDeletedKeepTheirOrder() {
		val objects = model.copyOf(part(rig.inner), drawable(rig.arm), drawable(rig.hand), deformer(rig.spare), deformer(rig.lower), deformer(rig.upper))

		val afterHand = model.withPartDeleted(rig.inner, cascade = true).withDrawableDeleted(rig.arm).pasted(objects, active = null).model
		assertEquals(listOf("hand", "hand_001", "inner", "arm"), afterHand.childrenOf(rig.body))

		val emptied = model.withPartDeleted(rig.inner, cascade = true).withDrawableDeleted(rig.arm).withDrawableDeleted(rig.hand).without(rig.lower).without(rig.upper).without(rig.spare)
		val pasted = emptied.pasted(objects, active = null).model
		assertEquals(emptyList(), emptied.childrenOf(rig.body))
		assertEquals(listOf("hand", "inner", "arm"), pasted.childrenOf(rig.body))
		assertEquals(model.deformerOrder(), pasted.deformerOrder())
	}

	@Test
	fun aPartThatIsGoneLeavesThemAtTheTopLevel() {
		val pasted = model.withPartDeleted(rig.body, cascade = true).pasted(model.copyOf(drawable(rig.hand)), active = null).model

		assertEquals(listOf("loose", "extra", "hand"), pasted.childrenOf(null))
	}

	@Test
	fun anObjectMovedToAnotherPartSinceIsStillPastedWhereItWasCopiedFrom() {
		val objects = model.copyOf(drawable(rig.arm))
		val moved =
			model.copy(
				parts =
					model.parts.map { part ->
						when (part.id) {
							rig.body -> part.copy(children = part.children - OrgChild.Drawable(rig.arm))
							rig.extra -> part.copy(children = part.children + OrgChild.Drawable(rig.arm))
							else -> part
						}
					},
			)

		assertEquals(listOf("hand", "inner", "arm_001"), moved.pasted(objects, active = null).model.childrenOf(rig.body))
		assertEquals(listOf("arm", "arm_001"), moved.pasted(objects, active = drawable(rig.arm)).model.childrenOf(rig.extra), "beside it when it is the active one")
	}

	/** Where a paste lands is about the parts tree: whatever is active, a deformer keeps the parent it was copied under. */
	@Test
	fun noLandingPicksAParentDeformer() {
		val objects = model.copyOf(deformer(rig.lower), drawable(rig.hand))

		for (active in listOf(null, deformer(rig.spare), deformer(rig.lower), part(rig.extra), drawable(rig.loose))) {
			val pasted = model.pasted(objects, active)
			val lower: Deformer = pasted.model.deformerById.getValue(pasted.deformerCopies.getValue(rig.lower))

			assertEquals(rig.upper, lower.parent, "with $active active")
			assertEquals(lower.id, pasted.model.drawables.single { drawable -> drawable.id == DrawableId("hand_001") }.parentDeformerId)
		}
	}
}