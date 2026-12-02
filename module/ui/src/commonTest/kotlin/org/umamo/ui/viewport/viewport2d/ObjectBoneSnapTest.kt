package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.DeformerChange
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Pins Object-mode Shift+S over bones: a bone snaps as a whole by its head, the bone on its tail following, as one
 * "Move Objects" step; art and a bone each land on the target; and the cursor snaps read a bone's head, an unkeyed
 * pose included.
 *
 * The rig's bone chain: a root bone of length 20 with its head on the world origin, and a bone of length 10 on its
 * tail.
 */
class ObjectBoneSnapTest {
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)

	/**
	 * A session over the lattice rig's bone chain in Object mode, the given targets selected, the last active.
	 *
	 * @param List<SelectionTarget> selected The targets to select.
	 * @return EditorSession The session.
	 */
	private fun boneRigSession(selected: List<SelectionTarget>): EditorSession {
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(selected.toSet(), selected.lastOrNull()))

		return session
	}

	private fun atRest(session: EditorSession, boneId: DeformerId): BonePose = assertNotNull(bonePoseAt(session.model.value, emptyMap(), boneId), "$boneId is drawn at rest")

	@Test
	fun aBoneSnapsToTheCursorByItsHead() {
		val session = boneRigSession(listOf(turn))
		val tipBefore = atRest(session, LATTICE_RIG_TIP)
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		val landed = atRest(session, LATTICE_RIG_TURN)
		assertEquals(100f, landed.headWorldX, 1e-3f, "the head is on the cursor")
		assertEquals(-100f, landed.headWorldZ, 1e-3f)
		assertEquals(0f, landed.tailWorldX - landed.headWorldX, 1e-3f, "the bone still points straight up")
		assertEquals(20f, landed.tailWorldZ - landed.headWorldZ, 1e-3f, "at the length it had")
		assertEquals(tipBefore.headWorldX + 100f, atRest(session, LATTICE_RIG_TIP).headWorldX, 1e-3f, "the bone on its tail followed")
		assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)
	}

	@Test
	fun artAndABoneEachLandOnTheCursor() {
		val session = boneRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART), turn))
		val stepsBefore = session.historyView.value.steps.size
		session.setCursor2d(50f, 30f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals(50f, atRest(session, LATTICE_RIG_TURN).headWorldX, 1e-3f, "the bone's head")
		assertEquals(30f, atRest(session, LATTICE_RIG_TURN).headWorldZ, 1e-3f)
		val art = session.model.value.drawables.single { drawable -> drawable.id == LATTICE_RIG_ART }.mesh!!.positions
		assertEquals(50f, (art[0] + art[2]) / 2f, 1e-3f, "and the art's centroid")
	}

	@Test
	fun theCursorSnapsReadABonesHead() {
		val session = boneRigSession(listOf(turn))
		session.setCursor2d(100f, -100f)
		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)
		session.setCursor2d(0f, 0f)

		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)

		val cursor = assertNotNull(session.cursor2d.value)
		assertEquals(100f, cursor.worldX, 1e-3f)
		assertEquals(-100f, cursor.worldZ, 1e-3f)
	}

	/** Object mode draws a bone's unkeyed pose, so the cursor snaps read the bone as drawn, not as keyed. */
	@Test
	fun theCursorSnapsReadAnUnkeyedPoseAsTheViewportDrawsIt() {
		val session = boneRigSession(listOf(turn))
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(30f, 20f, 0f, 1f))))

		handleObjectSnapRequest(session, SnapKind.CursorToActive, 1f)

		val cursor = assertNotNull(session.cursor2d.value)
		assertEquals(30f, cursor.worldX, 1e-3f, "the held pose sits 30 right and 20 down of the keyed one")
		assertEquals(-20f, cursor.worldZ, 1e-3f)
	}

	/**
	 * A selection snap moves the bone's keys, so the keyed bone is what lands on the target.  A pose held unkeyed at
	 * the defaults stood in for keys that have now moved, and is dropped.
	 */
	@Test
	fun aBoneHoldingAnUnkeyedPoseStillLandsOnTheCursor() {
		val session = boneRigSession(listOf(turn))
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(30f, 20f, 0f, 1f))))
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertTrue(session.pendingDeformerForms.value.isEmpty, "the held pose went with the keys it stood in for")
		assertEquals(100f, atRest(session, LATTICE_RIG_TURN).headWorldX, 1e-3f, "and the bone is on the cursor")
		assertEquals(-100f, atRest(session, LATTICE_RIG_TURN).headWorldZ, 1e-3f)
	}
}