package org.umamo.ui.viewport.viewport2d

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.selectsObjects
import org.umamo.edit.transform.snapToWorldGrid
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.transform.captureDrawableWorld
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Shift+S over whole bones.  In Object mode a bone snaps as a whole by its head, the bone on its tail following,
 * as one "Move Objects" step; art and a bone each land on the target, selected art and a selected bone on another
 * selected bone included, with only Keep Offset leaving them to be carried; and the cursor snaps read a bone's head,
 * an unkeyed pose included.  In Pose mode a selection snap poses the bone unkeyed, keeping the turn and the scale of a
 * pose it already holds, and the cursor snaps read the posed bones.  There every selected bone goes to a target of
 * its own, a bone on another selected bone included, since no bone is connected to the one it is on; Keep Offset
 * alone moves them as one piece.
 *
 * The rig's bone chain: a root bone of length 20 with its head on the world origin, and a bone of length 10 on its
 * tail.
 */
class ObjectBoneSnapTest {
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val tip = SelectionTarget.Deformer(LATTICE_RIG_TIP)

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

	/**
	 * Art under a bone that holds an unkeyed pose is drawn where the pose puts it, which the cursor snaps read; a
	 * selection snap would write it through a form no key describes, so it moves nothing and says why.
	 */
	@Test
	fun artUnderAnUnkeyedPoseIsReadAsDrawnAndNotSnapped() {
		val session = boneRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_HELD_ART)))
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(30f, 20f, 0f, 1f))))
		val modelBefore = session.model.value
		val stepsBefore = session.historyView.value.steps.size

		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)

		val cursor = assertNotNull(session.cursor2d.value)
		assertEquals(32.5f, cursor.worldX, 1e-3f, "the art's center, 30 right and 20 down of where its keys put it")
		assertEquals(-12.5f, cursor.worldZ, 1e-3f)

		session.setCursor2d(100f, -100f)
		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertSame(modelBefore, session.model.value, "nothing is written through the unkeyed pose")
		assertEquals(stepsBefore, session.historyView.value.steps.size)
		assertEquals("notice.transform.underUnkeyedPose", session.notice.value?.messageKey)
	}

	private fun artCenter(session: EditorSession, drawableId: DrawableId): Pair<Float, Float> {
		val world = assertNotNull(captureDrawableWorld(session.model.value, emptyMap(), drawableId), "$drawableId is drawn at rest").world
		val count = world.size / 2

		return (0 until count).sumOf { index -> world[index * 2].toDouble() }.toFloat() / count to (0 until count).sumOf { index -> world[index * 2 + 1].toDouble() }.toFloat() / count
	}

	private fun assertRestHeadAt(expected: Pair<Float, Float>, session: EditorSession, boneId: DeformerId, message: String) {
		val bone = atRest(session, boneId)
		assertEquals(expected.first, bone.headWorldX, 1e-3f, "$message: $boneId's head x")
		assertEquals(expected.second, bone.headWorldZ, 1e-3f, "$message: $boneId's head z")
	}

	/**
	 * In Object mode too a selected bone on a selected bone, and selected art on one, are each sent to the cursor: no
	 * bone is connected to the one it is on, and art is its own object.  One step moves them all.
	 */
	@Test
	fun everySelectedItemLandsOnTheCursorWhateverItIsOn() {
		val session = boneRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_HELD_ART), tip, turn))
		val before = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertRestHeadAt(100f to -100f, session, LATTICE_RIG_TURN, "to the cursor")
		assertRestHeadAt(100f to -100f, session, LATTICE_RIG_TIP, "to the cursor")
		val (artX, artZ) = artCenter(session, LATTICE_RIG_HELD_ART)
		assertEquals(100f, artX, 1e-3f, "the art on the bone, by its centroid")
		assertEquals(-100f, artZ, 1e-3f)
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "in one undo step")
		assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)

		session.undo()
		assertSame(before, session.model.value)
	}

	/** Each selected item goes to the grid point nearest where it rested, an item on another that moves included. */
	@Test
	fun eachSelectedItemGoesToItsOwnGridPoint() {
		val session = boneRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_HELD_ART), tip, turn))
		// The upper bone moved off the grid, so everything on it starts off the grid by another amount.
		session.setSelection(Selection(setOf(turn), turn))
		session.setCursor2d(3f, -2f)
		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)
		session.setSelection(Selection(setOf(SelectionTarget.Drawable(LATTICE_RIG_HELD_ART), tip, turn), turn))
		val model = session.model.value
		val turnTarget = atRest(session, LATTICE_RIG_TURN).let { bone -> model.snapToWorldGrid(bone.headWorldX, bone.headWorldZ, 7f) }
		val tipTarget = atRest(session, LATTICE_RIG_TIP).let { bone -> model.snapToWorldGrid(bone.headWorldX, bone.headWorldZ, 7f) }
		val artTarget = artCenter(session, LATTICE_RIG_HELD_ART).let { (centerX, centerZ) -> model.snapToWorldGrid(centerX, centerZ, 7f) }

		handleObjectSnapRequest(session, SnapKind.SelectionToGrid, gridStep = 7f)

		assertRestHeadAt(turnTarget, session, LATTICE_RIG_TURN, "to its own grid point")
		assertRestHeadAt(tipTarget, session, LATTICE_RIG_TIP, "to its own grid point")
		val (artX, artZ) = artCenter(session, LATTICE_RIG_HELD_ART)
		assertEquals(artTarget.first, artX, 1e-3f, "the art to its own grid point")
		assertEquals(artTarget.second, artZ, 1e-3f)
	}

	/**
	 * Keep Offset moves the selection as one piece, its center to the cursor: the upper bone is written, and what is
	 * on it is carried.
	 */
	@Test
	fun keepOffsetCarriesWhatIsOnASelectedBone() {
		val session = boneRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_HELD_ART), tip, turn))
		val tipBefore = session.model.value.deformerById[LATTICE_RIG_TIP]
		val artBefore = session.model.value.drawables.single { drawable -> drawable.id == LATTICE_RIG_HELD_ART }
		val tipHeadBefore = atRest(session, LATTICE_RIG_TIP)
		val turnHeadBefore = atRest(session, LATTICE_RIG_TURN)
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursorOffset, 1f)

		val turnAfter = atRest(session, LATTICE_RIG_TURN)
		assertTrue(turnAfter.headWorldX != turnHeadBefore.headWorldX, "the upper bone moved")
		assertRestHeadAt(
			(turnAfter.headWorldX + tipHeadBefore.headWorldX - turnHeadBefore.headWorldX) to (turnAfter.headWorldZ + tipHeadBefore.headWorldZ - turnHeadBefore.headWorldZ),
			session,
			LATTICE_RIG_TIP,
			"the bone on it keeps its offset",
		)
		assertSame(tipBefore, session.model.value.deformerById[LATTICE_RIG_TIP], "without being written")
		assertSame(artBefore, session.model.value.drawables.single { drawable -> drawable.id == LATTICE_RIG_HELD_ART }, "and so does the art on it")
		session.setCursor2d(0f, 0f)
		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)
		assertEquals(100f, assertNotNull(session.cursor2d.value).worldX, 1e-3f, "the selection's center is on the cursor, where Cursor to Selected reads it")
		assertEquals(-100f, assertNotNull(session.cursor2d.value).worldZ, 1e-3f)
	}

	/** Cursor to Selected reads the middle of every selected item, an item on another selected one included. */
	@Test
	fun cursorToSelectedReadsTheMiddleOfEverySelectedItem() {
		val session = boneRigSession(listOf(tip, turn))

		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)

		val cursor = assertNotNull(session.cursor2d.value)
		assertEquals(0f, cursor.worldX, 1e-3f)
		assertEquals(10f, cursor.worldZ, 1e-3f, "halfway between the upper bone's head on the origin and the head of the bone twenty up it")

		// Art on a selected bone weighs by its points: the quad's four corners and the bone's head.
		val withArt = boneRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_HELD_ART), turn))

		handleObjectSnapRequest(withArt, SnapKind.CursorToSelected, 1f)

		val overArt = assertNotNull(withArt.cursor2d.value)
		assertEquals(2f, overArt.worldX, 1e-3f, "the corners at x 0 and 5 twice over, and the head at 0")
		assertEquals(6f, overArt.worldZ, 1e-3f, "the corners at z 5 and 10 twice over, and the head at 0")
	}

	/**
	 * A session over the bone chain with its parameter off the default, the given bones selected, the last active, and
	 * Pose mode entered: whole bones are posed, at a pose Object mode would refuse to move anything at.
	 *
	 * @param List<SelectionTarget> selected The bones to select.
	 * @return EditorSession The session.
	 */
	private fun bonePosingSession(selected: List<SelectionTarget>): EditorSession {
		val session = boneRigSession(selected)
		session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + mapOf(LATTICE_RIG_PARAMETER to 0.5f))
		session.setMode(EditorMode.Pose)
		assertTrue(session.selectsObjects, "a bone active poses bones")

		return session
	}

	private fun drawn(session: EditorSession, boneId: DeformerId): BonePose = assertNotNull(bonePoseAt(session.model.value, session.pose.value, boneId, session.pendingDeformerForms.value), "$boneId is drawn")

	/** While bones are posed a selection snap is a pose: the head lands on the cursor unkeyed, and no key moves. */
	@Test
	fun inPoseModeASelectionSnapPosesTheBone() {
		val session = bonePosingSession(listOf(turn))
		val modelBefore = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		assertSame(modelBefore, session.model.value, "the document is untouched")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
		assertEquals("change.pose.bone.move", session.historyView.value.steps.last().labelKey)
		assertEquals(100f, drawn(session, LATTICE_RIG_TURN).headWorldX, 1e-3f, "the head is drawn on the cursor")
		assertEquals(-100f, drawn(session, LATTICE_RIG_TURN).headWorldZ, 1e-3f)
		assertEquals(100f, drawn(session, LATTICE_RIG_TIP).headWorldX, 1e-3f, "and the bone on its tail follows")

		session.undo()
		assertTrue(session.pendingDeformerForms.value.isEmpty, "undo takes the pose back")
	}

	/** A bone that already holds a pose keeps it unkeyed through a snap: the snap moves the pose it holds. */
	@Test
	fun inPoseModeASnapMovesTheHeldPoseAndKeepsItsTurn() {
		val session = bonePosingSession(listOf(turn))
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(30f, 20f, 45f, 1.5f))))
		session.setCursor2d(-10f, 5f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		val held = assertNotNull(session.pendingDeformerForms.value.pivots[LATTICE_RIG_TURN], "the pose is still held, not cleared")
		assertEquals(-10f, held.originX, 1e-3f, "with its head on the cursor")
		assertEquals(-5f, held.originY, 1e-3f)
		assertEquals(45f, held.angle, 1e-3f, "and the turn and the scale it had")
		assertEquals(1.5f, held.scale, 1e-3f)
	}

	@Test
	fun inPoseModeTheCursorSnapsReadThePosedBones() {
		val session = bonePosingSession(listOf(turn, tip))
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(30f, 20f, 0f, 1f))))

		handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)
		val selected = assertNotNull(session.cursor2d.value)
		assertEquals(30f, selected.worldX, 1e-3f, "the middle of the selected bones' heads, each as it is drawn")
		assertEquals(-10f, selected.worldZ, 1e-3f, "halfway between the upper bone's head and the head of the bone twenty up it")

		handleObjectSnapRequest(session, SnapKind.CursorToActive, 1f)
		val active = assertNotNull(session.cursor2d.value)
		assertEquals(30f, active.worldX, 1e-3f, "the active bone's own head, though it follows the other")
		assertEquals(0f, active.worldZ, 1e-3f, "twenty up the bone it sits on")
	}

	private val chain = listOf(LATTICE_RIG_TURN, LATTICE_RIG_TIP)

	private fun headOf(session: EditorSession, boneId: DeformerId): Pair<Float, Float> = drawn(session, boneId).let { bone -> bone.headWorldX to bone.headWorldZ }

	private fun assertHeadAt(expected: Pair<Float, Float>, session: EditorSession, boneId: DeformerId, message: String) {
		val head = headOf(session, boneId)
		assertEquals(expected.first, head.first, 1e-3f, "$message: $boneId's head x")
		assertEquals(expected.second, head.second, 1e-3f, "$message: $boneId's head z")
	}

	/**
	 * No bone is connected to the bone it is on, so a selected bone under a selected bone is sent to the cursor as its
	 * parent is: both heads land on it.  Leaving the lower one to follow would keep its offset from the upper one.
	 */
	@Test
	fun inPoseModeEverySelectedBoneLandsOnTheCursor() {
		val session = bonePosingSession(listOf(turn, tip))
		val modelBefore = session.model.value
		val stepsBefore = session.historyView.value.steps.size
		session.setCursor2d(100f, -100f)

		handleObjectSnapRequest(session, SnapKind.SelectionToCursor, 1f)

		for (boneId in chain) {
			assertHeadAt(100f to -100f, session, boneId, "to the cursor")
		}

		assertEquals(chain.toSet(), session.pendingDeformerForms.value.pivots.keys, "each is posed")
		assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "in one undo step")
		assertSame(modelBefore, session.model.value, "and the document is untouched")
	}

	/** Every other selected bone comes to the active bone's head, whichever way the two are nested, and the active one stays. */
	@Test
	fun inPoseModeSelectionToActiveBringsEveryOtherBoneToTheActiveOnesHead() {
		val lowerActive = bonePosingSession(listOf(turn, tip))
		val tipHead = headOf(lowerActive, LATTICE_RIG_TIP)

		handleObjectSnapRequest(lowerActive, SnapKind.SelectionToActive, 1f)

		assertHeadAt(tipHead, lowerActive, LATTICE_RIG_TURN, "the upper bone comes to the active lower one")
		assertHeadAt(tipHead, lowerActive, LATTICE_RIG_TIP, "which stays where it was, though the bone it is on moved")

		val upperActive = bonePosingSession(listOf(tip, turn))
		val turnHead = headOf(upperActive, LATTICE_RIG_TURN)

		handleObjectSnapRequest(upperActive, SnapKind.SelectionToActive, 1f)

		assertHeadAt(turnHead, upperActive, LATTICE_RIG_TIP, "the lower bone comes to the active upper one")
		assertHeadAt(turnHead, upperActive, LATTICE_RIG_TURN, "which does not move")
		assertEquals(setOf(LATTICE_RIG_TIP), upperActive.pendingDeformerForms.value.pivots.keys, "and is not posed")
	}

	/** Each selected bone goes to the grid point nearest where it was drawn, a bone on another that moves included. */
	@Test
	fun inPoseModeSelectionToGridPutsEachSelectedBoneOnItsOwnGridPoint() {
		val session = bonePosingSession(listOf(turn, tip))
		// Off the grid by different amounts, so one bone's move cannot land the other.
		session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(3f, 2f, 0f, 1f))))
		val model = session.model.value
		val nearest = chain.associateWith { boneId -> headOf(session, boneId).let { (headX, headZ) -> model.snapToWorldGrid(headX, headZ, 7f) } }
		assertTrue(chain.any { boneId -> headOf(session, boneId) != nearest.getValue(boneId) }, "the fixture's bones must start off the grid")

		handleObjectSnapRequest(session, SnapKind.SelectionToGrid, gridStep = 7f)

		for (boneId in chain) {
			assertHeadAt(nearest.getValue(boneId), session, boneId, "to its own grid point")
		}
	}

	/**
	 * A bone the bone above it carries to within a thousandth of a unit of its own target is on it: it keeps the pose
	 * it held and is given no new one, so rounding in the carry never marks a bone as posed.
	 */
	@Test
	fun inPoseModeABoneCarriedOntoItsTargetIsNotPosedAgain() {
		val session = bonePosingSession(listOf(turn, tip))
		// The upper bone 3 right and 2 down of a grid point, and the lower one the same but for half a thousandth.
		val tipHeld = RotationPivotForm(0.0005f, -21f, 0f, 1f)
		session.commitPendingDeformerForms(
			DeformerChange.PoseBone(chain, MeshOperatorKind.Grab),
			DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to RotationPivotForm(3f, 2f, 0f, 1f), LATTICE_RIG_TIP to tipHeld)),
		)
		assertEquals(3.0005f, headOf(session, LATTICE_RIG_TIP).first, 1e-5f, "the fixture's lower bone must sit a hair off the upper one's column")

		handleObjectSnapRequest(session, SnapKind.SelectionToGrid, gridStep = 7f)

		assertHeadAt(0f to 0f, session, LATTICE_RIG_TURN, "the upper bone snaps")
		assertSame(tipHeld, session.pendingDeformerForms.value.pivots[LATTICE_RIG_TIP], "and the lower one, carried onto its grid point, keeps the pose it held")
	}

	/**
	 * Keep Offset is the one selection snap that moves the selection as one piece: its center, the middle of every
	 * selected bone's head, goes to the cursor.  The lower bone is carried there by the upper one, so it is given no
	 * pose of its own, whatever turn and scale the upper bone's pose carries it by.
	 */
	@Test
	fun inPoseModeKeepOffsetMovesTheSelectedBonesAsOnePiece() {
		for (held in listOf(null, RotationPivotForm(31.7f, 19.3f, 47f, 1.37f))) {
			val session = bonePosingSession(listOf(turn, tip))

			if (held != null) {
				session.commitPendingDeformerForms(DeformerChange.PoseBone(listOf(LATTICE_RIG_TURN), MeshOperatorKind.Rotate), DeformerFormOverrides(pivots = mapOf(LATTICE_RIG_TURN to held)))
			}

			val turnBefore = headOf(session, LATTICE_RIG_TURN)
			val tipBefore = headOf(session, LATTICE_RIG_TIP)
			session.setCursor2d(103.3f, -98.6f)

			handleObjectSnapRequest(session, SnapKind.SelectionToCursorOffset, 1f)

			val turnAfter = headOf(session, LATTICE_RIG_TURN)
			assertHeadAt((turnAfter.first + tipBefore.first - turnBefore.first) to (turnAfter.second + tipBefore.second - turnBefore.second), session, LATTICE_RIG_TIP, "the bone on the upper one keeps its offset")
			assertEquals(103.3f, (turnAfter.first + headOf(session, LATTICE_RIG_TIP).first) / 2f, 1e-3f, "and the middle of the two heads is on the cursor")
			assertEquals(-98.6f, (turnAfter.second + headOf(session, LATTICE_RIG_TIP).second) / 2f, 1e-3f)
			session.setCursor2d(0f, 0f)
			handleObjectSnapRequest(session, SnapKind.CursorToSelected, 1f)
			assertEquals(103.3f, assertNotNull(session.cursor2d.value).worldX, 1e-3f, "which is where Cursor to Selected reads the selection")
			assertEquals(-98.6f, assertNotNull(session.cursor2d.value).worldZ, 1e-3f)
			val poseBone = session.historyView.value.steps.last()
			assertEquals("change.pose.bone.move", poseBone.labelKey)
			val posed = session.pendingDeformerForms.value.pivots
			assertTrue(LATTICE_RIG_TIP !in posed, "the lower bone is carried, not posed (held pose: ${held != null})")
			assertNotNull(posed[LATTICE_RIG_TURN])
		}
	}
}