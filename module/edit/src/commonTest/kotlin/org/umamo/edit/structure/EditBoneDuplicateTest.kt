package org.umamo.edit.structure

import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.PoseBoneTestRig
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Shift+D's duplicate over a bone Edit session: a bone with its head and its tail both selected is copied whole,
 * with its keys and its length, right after its source; copies keep the hierarchy among themselves; the copies join
 * the session and the object selection with both points selected, so the Grab that follows moves them whole; and with
 * no bone whole in the selection nothing is copied and a notice says why.
 */
class EditBoneDuplicateTest {
	private val spine = PoseBoneTestRig.spine
	private val tip = PoseBoneTestRig.tip
	private val head = MeshElement.Vertex(BONE_HEAD_VERTEX)
	private val tail = MeshElement.Vertex(BONE_TAIL_VERTEX)

	/**
	 * A session over the bone rig in Edit mode on [bones], the last active, with [points] selected on each.
	 *
	 * @param List<DeformerId>                   bones  The bones to edit.
	 * @param Map<DeformerId, List<MeshElement>> points The points to select, by bone.
	 * @return EditorSession The session.
	 */
	private fun editing(bones: List<DeformerId>, points: Map<DeformerId, List<MeshElement>>): EditorSession {
		val session = EditorSession(PoseBoneTestRig.model())
		val targets = bones.map { boneId -> SelectionTarget.Deformer(boneId) }
		session.setSelection(Selection(targets.toSet(), targets.last()))
		session.setMode(EditorMode.Edit)
		assertEquals(EditorMode.Edit, session.mode.value)
		session.setMeshSelection(
			session.meshSelection.value.copy(
				elementsByOwner = points.entries.associate { (boneId, elements) -> ElementOwner.Bone(boneId) to elements.toSet<MeshElement>() },
				activeElement = points.entries.lastOrNull()?.let { (boneId, elements) -> ActiveMeshElement(ElementOwner.Bone(boneId), elements.last()) },
			),
		)

		return session
	}

	private fun boneOf(session: EditorSession, id: DeformerId): Deformer.Rotation = assertNotNull(session.model.value.deformerById[id] as? Deformer.Rotation, "the bone $id")

	@Test
	fun aBoneSelectedWholeIsCopiedAndTheCopyIsWhatIsSelected() {
		val session = editing(listOf(spine), mapOf(spine to listOf(head, tail)))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertTrue(session.duplicateSelectedElements())

		val copyId = DeformerId("spine_001")
		val source = boneOf(session, spine)
		val copy = boneOf(session, copyId)
		assertEquals(source.parent, copy.parent)
		assertEquals(source.length, copy.length)
		assertEquals(assertNotNull(source.geometryGrid).cells.map { cell -> cell.form.angle }, assertNotNull(copy.geometryGrid).cells.map { cell -> cell.form.angle }, "keyed as its source is")
		assertEquals(session.model.value.deformers.indexOf(source) + 1, session.model.value.deformers.indexOf(copy))
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.object.duplicate", session.historyView.value.steps.last().labelKey)
		val meshSelection = session.meshSelection.value
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine), ElementOwner.Bone(copyId)), meshSelection.owners, "the copy joins the session")
		assertEquals(mapOf<ElementOwner, Set<MeshElement>>(ElementOwner.Bone(copyId) to setOf(head, tail)), meshSelection.elementsByOwner, "with both its points selected, and the original's let go")
		assertEquals(ElementOwner.Bone(copyId), meshSelection.activeOwner)
		assertEquals(SelectionTarget.Deformer(copyId), session.selection.value.active)
		assertNull(session.notice.value)

		session.undo()
		assertSame(before, session.model.value, "undo removes the copy")
		assertEquals(listOf<ElementOwner>(ElementOwner.Bone(spine)), session.meshSelection.value.owners)
	}

	@Test
	fun copiesOfAChainKeepItsHierarchy() {
		val session = editing(listOf(spine, tip), mapOf(spine to listOf(head, tail), tip to listOf(head, tail)))

		assertTrue(session.duplicateSelectedElements())

		assertEquals(DeformerId("spine_001"), boneOf(session, DeformerId("tip_001")).parent, "the lower copy goes under the upper copy")
		assertEquals(spine, boneOf(session, tip).parent, "the originals stay as they were")
		assertEquals(ElementOwner.Bone(DeformerId("tip_001")), session.meshSelection.value.activeOwner, "the active bone's copy is active")
	}

	@Test
	fun onlyTheBonesSelectedWholeAreCopied() {
		val session = editing(listOf(spine, tip), mapOf(spine to listOf(tail), tip to listOf(head, tail)))

		assertTrue(session.duplicateSelectedElements())

		assertNull(session.model.value.deformerById[DeformerId("spine_001")], "half a bone is not copied")
		assertEquals(spine, boneOf(session, DeformerId("tip_001")).parent, "the copy stays under the parent its source has")
	}

	@Test
	fun withNoBoneSelectedWholeNothingIsCopiedAndANoticeSaysWhy() {
		val session = editing(listOf(spine), mapOf(spine to listOf(tail)))
		val model = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		assertFalse(session.duplicateSelectedElements())

		assertSame(model, session.model.value)
		assertEquals(stepsBefore, session.historyView.value.steps.size)
		assertEquals("notice.edit.boneDuplicateNeedsWhole", session.notice.value?.messageKey)
	}
}