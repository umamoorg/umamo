package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.structure.RehomeParameterKeys
import org.umamo.edit.structure.clearParentTargets
import org.umamo.edit.structure.setParentTargets
import org.umamo.edit.withParameter
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.transform.StructureTestRig.arm
import org.umamo.ui.transform.StructureTestRig.assertStayed
import org.umamo.ui.transform.StructureTestRig.cage
import org.umamo.ui.transform.StructureTestRig.deformer
import org.umamo.ui.transform.StructureTestRig.drawable
import org.umamo.ui.transform.StructureTestRig.hand
import org.umamo.ui.transform.StructureTestRig.placesAt
import org.umamo.ui.transform.StructureTestRig.sessionSelecting
import org.umamo.ui.transform.StructureTestRig.spin
import org.umamo.ui.transform.StructureTestRig.swung
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Set Parent and Clear Parent over the object selection: every other selected drawable, warp, and bone goes
 * directly under the active deformer, or to the root, as one step with each resting where it rested; what is already
 * there is left out; a deformer the new parent sits inside is held back with a notice, which is all that happens when
 * nothing else is selected; the strip's Keep in Place reruns the step with the numbers kept; and only Object mode
 * re-parents.
 */
class SetParentTest {
	private fun parentOf(model: PuppetModel, drawableId: String): DeformerId? = model.drawables.first { candidate -> candidate.id == DrawableId(drawableId) }.parentDeformerId

	@Test
	fun everyOtherSelectedObjectGoesUnderTheActiveDeformerAndRestsWhereItDid() {
		val session = sessionSelecting(drawable("left"), deformer(cage), deformer(arm))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val targets = assertNotNull(session.setParentTargets())

		assertEquals(arm, targets.parentId, "the active deformer is the parent")
		assertEquals(listOf(drawable("left"), deformer(cage)), targets.targets)
		session.setParentKeepingRest(targets, "area")

		val after = session.model.value
		assertEquals(arm, parentOf(after, "left"))
		assertEquals(arm, after.deformerById[cage]?.parent)
		assertEquals(cage, after.deformerById[spin]?.parent, "what the warp carries stays in it")
		assertStayed(before, after, listOf("left", "cage", "caged", "spin", "spun", "arm", "sleeve"))
		assertStayed(before, after, listOf("caged", "spun"), swung)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step for both kinds")
		assertEquals("change.relation.setParent", session.historyView.value.steps.last().labelKey)
		assertNull(session.notice.value)

		// The strip's Keep in Place, unticked, reruns the step with each object's own numbers kept, so they move.
		val record = assertNotNull(session.adjustableOperation.value)
		assertEquals("area", record.areaId)
		val keep = record.parameters.first { parameter -> parameter.key == RehomeParameterKeys.KEEP_IN_PLACE } as OperatorParameter.BooleanParameter
		session.adjustLastOperation(record.parameters.withParameter(keep.key, keep.copy(value = false)), adjustedKey = keep.key)

		val unkept = session.model.value
		assertEquals(arm, parentOf(unkept, "left"), "still re-parented")
		val moved = abs(assertNotNull(placesAt(unkept)["left"])[0] - assertNotNull(placesAt(before)["left"])[0])
		assertTrue(moved > 1f, "with its numbers kept the art follows its new parent's space (moved $moved px)")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "amending the same step")

		session.undo()
		assertSame(before, session.model.value)
	}

	@Test
	fun aDeformerTheNewParentSitsInsideIsHeldBackWithANotice() {
		// The hand is on the arm, so the arm cannot go under the hand.
		val session = sessionSelecting(drawable("left"), deformer(arm), deformer(hand))
		val before = session.model.value
		val targets = assertNotNull(session.setParentTargets())

		assertEquals(1, targets.heldBack)
		assertEquals(listOf(drawable("left")), targets.targets, "what can move still does")
		session.setParentKeepingRest(targets, null)

		assertNull(session.model.value.deformerById[arm]?.parent, "the arm stays at the root")
		assertEquals(hand, parentOf(session.model.value, "left"))
		assertStayed(before, session.model.value, listOf("left", "arm", "hand", "palm"))
		assertEquals("notice.parent.heldBack", session.notice.value?.messageKey)
		assertEquals(listOf("1"), session.notice.value?.arguments)
	}

	/** With nothing selected but a deformer the parent sits inside, Set Parent still answers: it says why, and records nothing. */
	@Test
	fun aSelectionOfNothingButAHeldBackDeformerIsToldWhyAndRecordsNothing() {
		val session = sessionSelecting(deformer(arm), deformer(hand))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val targets = assertNotNull(session.setParentTargets(), "the command is still offered, so the rigger is told why")

		assertEquals(1, targets.heldBack)
		assertTrue(targets.targets.isEmpty())
		session.setParentKeepingRest(targets, "area")

		assertSame(before, session.model.value, "nothing moved")
		assertEquals(stepsBefore, session.historyView.value.steps.size, "and no step was recorded")
		assertNull(session.adjustableOperation.value, "nor a strip shown")
		assertEquals("notice.parent.heldBack", session.notice.value?.messageKey)
	}

	@Test
	fun whatIsAlreadyUnderTheParentIsLeftOutAndTheActiveItemMustBeADeformer() {
		assertNull(sessionSelecting(drawable("sleeve"), deformer(hand), deformer(arm)).setParentTargets(), "both are already on the arm")
		assertNull(sessionSelecting(deformer(cage), drawable("left")).setParentTargets(), "a drawable cannot be a parent")
		assertNull(sessionSelecting(deformer(arm)).setParentTargets(), "the parent alone moves nothing")
	}

	@Test
	fun clearParentPutsTheSelectionAtTheRootWhereItRested() {
		val session = sessionSelecting(drawable("left"), drawable("spun"), deformer(spin), deformer(hand))
		val before = session.model.value
		val targets = assertNotNull(session.clearParentTargets())

		assertNull(targets.parentId)
		assertEquals(listOf(drawable("spun"), deformer(spin), deformer(hand)), targets.targets, "what already sits at the root is left out")
		session.setParentKeepingRest(targets, null)

		val after = session.model.value
		assertNull(parentOf(after, "spun"))
		assertNull(after.deformerById[spin]?.parent)
		assertNull(after.deformerById[hand]?.parent)
		assertStayed(before, after, listOf("spun", "spin", "hand", "palm", "caged", "sleeve"))
		assertEquals("change.relation.clearParent", session.historyView.value.steps.last().labelKey)

		assertNull(sessionSelecting(drawable("left"), deformer(arm)).clearParentTargets(), "nothing selected has a parent")
	}

	@Test
	fun onlyObjectModeReParents() {
		for (mode in listOf(EditorMode.Pose, EditorMode.Edit)) {
			// Art on one bone, with another bone active: it can go under that one, and it can leave the one it is on.
			val session = sessionSelecting(drawable("spun"), deformer(arm))
			assertNotNull(session.setParentTargets(), "Object mode sets the parent")
			assertNotNull(session.clearParentTargets(), "and clears it")
			session.setMode(mode)
			assertEquals(mode, session.mode.value)
			session.setSelection(Selection(setOf(drawable("spun"), deformer(arm)), deformer(arm)))

			assertNull(session.setParentTargets(), "$mode sets no parent")
			assertNull(session.clearParentTargets(), "$mode clears none")
		}
	}
}