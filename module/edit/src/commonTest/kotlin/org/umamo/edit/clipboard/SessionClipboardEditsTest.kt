package org.umamo.edit.clipboard

import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.transformableTargets
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PartId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins the step a paste records, what it leaves selected, and what tells one open document from another. */
class SessionClipboardEditsTest {
	private val rig = ClipboardTestRig

	/** Pastes a copy of [targets] into [session], as the paste command does. */
	private fun paste(session: EditorSession, targets: List<SelectionTarget>, active: SelectionTarget? = null): PastedObjects {
		val model: PuppetModel = session.model.value
		val objects = assertNotNull(model.objectCopyOf(targets, active))
		val pasted = model.withObjectsPasted(objects, pasteLandingFor(objects, session.selection.value.active, emptyMap())) { _, unwrapped, _ -> unwrapped }
		session.commitObjectsPasted(pasted, ClipboardChange.Paste(pasted.copies.values.toList()))

		return pasted
	}

	@Test
	fun aPasteIsOneStepThatSelectsWhatItMade() {
		val session = EditorSession(rig.model())
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		val pasted = paste(session, listOf(SelectionTarget.Drawable(rig.arm), SelectionTarget.Deformer(rig.upper)), active = SelectionTarget.Drawable(rig.arm))

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("change.clipboard.paste", session.historyView.value.steps.last().labelKey)
		assertSame(pasted.model, session.model.value)
		assertEquals(
			Selection(setOf(SelectionTarget.Drawable(DrawableId("arm_001")), SelectionTarget.Deformer(DeformerId("upper_001"))), SelectionTarget.Drawable(DrawableId("arm_001"))),
			session.selection.value,
		)

		session.undo()
		assertSame(before, session.model.value)
		assertTrue(session.selection.value.isEmpty)

		session.redo()
		assertSame(pasted.model, session.model.value)
		assertEquals(2, session.selection.value.size)
	}

	/** A transform passes over a part, so a paste that selected the part alone would leave Grab with nothing to move. */
	@Test
	fun aPastedPartIsSelectedWithWhatItHoldsSoThatItCanBeMoved() {
		val session = EditorSession(rig.model())
		paste(session, listOf(SelectionTarget.Part(rig.inner)))

		assertEquals(setOf(SelectionTarget.Part(PartId("inner_001")), SelectionTarget.Drawable(DrawableId("mask_001")), SelectionTarget.Drawable(DrawableId("meshless_001"))), session.selection.value.targets)
		assertEquals(SelectionTarget.Part(PartId("inner_001")), session.selection.value.active)
		assertEquals(listOf(DrawableId("mask_001")), transformableTargets(session.selection.value, session.model.value)?.drawableIds)
	}

	@Test
	fun theLastObjectNamedStandsInForAnActiveOneThatWasNotCopied() {
		val model = rig.model()
		val targets = listOf(SelectionTarget.Drawable(rig.arm), SelectionTarget.Drawable(rig.loose), SelectionTarget.Drawable(rig.meshless))

		assertEquals(SelectionTarget.Drawable(rig.arm), assertNotNull(model.objectCopyOf(targets, SelectionTarget.Drawable(rig.arm))).active)
		assertEquals(SelectionTarget.Drawable(rig.loose), assertNotNull(model.objectCopyOf(targets, SelectionTarget.Drawable(rig.meshless))).active)
		assertEquals(SelectionTarget.Drawable(rig.loose), assertNotNull(model.objectCopyOf(targets)).active)
	}

	@Test
	fun eachSessionHasADocumentKeyOfItsOwn() {
		val model = rig.model()
		val session = EditorSession(model)

		assertSame(session.documentKey, session.documentKey)
		assertNotEquals(session.documentKey, EditorSession(model).documentKey)
	}
}