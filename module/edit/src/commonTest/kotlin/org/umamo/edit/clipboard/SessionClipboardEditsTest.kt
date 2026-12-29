package org.umamo.edit.clipboard

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.ClipboardChange
import org.umamo.edit.transformableTargets
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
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

	private val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)
	private val spine = PoseBoneTestRig.spine
	private val tip = PoseBoneTestRig.tip
	private val late = PoseBoneTestRig.late

	private fun bone(id: DeformerId): SelectionTarget = SelectionTarget.Deformer(id)

	/** A session that edits the spine, with its tail selected. */
	private fun editingTheSpine(): EditorSession =
		EditorSession(PoseBoneTestRig.model()).apply {
			setSelection(Selection(setOf(bone(spine)), bone(spine)))
			setMode(EditorMode.Edit)
			setMeshSelection(meshSelection.value.copy(elementsByOwner = mapOf(ElementOwner.Bone(spine) to setOf<MeshElement>(tail)), activeElement = ActiveMeshElement(ElementOwner.Bone(spine), tail)))
		}

	/** Tab opens on what is selected, so a pasted bone that did not join would be out of reach until the mode is left. */
	@Test
	fun bonesPastedWhileBonesAreEditedJoinThem() {
		val session = editingTheSpine()
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		val spineCopy = DeformerId("spine_001")
		val tipCopy = DeformerId("tip_001")

		paste(session, listOf(bone(spine), bone(tip)), active = bone(spine))

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size)
		assertEquals("change.clipboard.paste", session.historyView.value.steps.last().labelKey)
		val edited = session.meshSelection.value
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine), ElementOwner.Bone(spineCopy), ElementOwner.Bone(tipCopy)), edited.owners)
		assertEquals(listOf(spineCopy, tipCopy), edited.wholeBoneIds)
		assertEquals(emptySet(), edited.elementsOf(ElementOwner.Bone(spine)), "the original's tail is let go")
		assertEquals(ActiveMeshElement(ElementOwner.Bone(spineCopy), tail), edited.activeElement)
		assertEquals(ElementOwner.Bone(spineCopy), edited.activeOwner)
		assertEquals(Selection(setOf(bone(spine), bone(spineCopy), bone(tipCopy)), bone(spineCopy)), session.selection.value)
		assertEquals(EditorMode.Edit, session.mode.value)

		session.undo()
		assertSame(before, session.model.value)
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine)), session.meshSelection.value.owners)
		assertEquals(setOf<MeshElement>(tail), session.meshSelection.value.elementsOf(ElementOwner.Bone(spine)))
	}

	/** Edit mode does not open on a bone the default pose does not draw, so a paste does not bring one into it. */
	@Test
	fun aPastedBoneThatIsNotDrawnAtTheDefaultPoseDoesNotJoin() {
		val withAnother = editingTheSpine()
		paste(withAnother, listOf(bone(tip), bone(late)), active = bone(late))
		assertNotNull(withAnother.model.value.deformerById[DeformerId("late_001")], "it is in the model")
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine), ElementOwner.Bone(DeformerId("tip_001"))), withAnother.meshSelection.value.owners)
		assertEquals(ElementOwner.Bone(DeformerId("tip_001")), withAnother.meshSelection.value.activeOwner)
		assertEquals(Selection(setOf(bone(spine), bone(DeformerId("tip_001"))), bone(DeformerId("tip_001"))), withAnother.selection.value)

		val alone = editingTheSpine()
		val selectionBefore = alone.selection.value
		val editedBefore = alone.meshSelection.value
		paste(alone, listOf(bone(late)))
		assertNotNull(alone.model.value.deformerById[DeformerId("late_001")], "it is in the model")
		assertEquals(selectionBefore to editedBefore, alone.selection.value to alone.meshSelection.value)
	}

	@Test
	fun onlyBonesArePastedWhileBonesAreEdited() {
		val model = PoseBoneTestRig.model()
		val warp = model.deformers.first { deformer -> deformer is Deformer.Warp }.id
		val drawable = SelectionTarget.Drawable(model.drawables.first { candidate -> candidate.mesh != null }.id)

		fun holdsOnlyBones(vararg targets: SelectionTarget): Boolean = assertNotNull(model.objectCopyOf(targets.toList())).holdsOnlyBones

		assertTrue(holdsOnlyBones(bone(spine), bone(tip)))
		assertTrue(!holdsOnlyBones(bone(spine), bone(warp)), "a warp")
		assertTrue(!holdsOnlyBones(bone(spine), drawable), "a drawable")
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