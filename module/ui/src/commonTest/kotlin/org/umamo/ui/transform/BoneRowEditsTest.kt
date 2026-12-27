package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.render.eval.DeformerPlacement
import org.umamo.render.eval.deformerPlacement
import org.umamo.runtime.model.BoneEnvelope
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.envelopeOrDefault
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HELD_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_PARAMETER
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TIP
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigModelWithBoneChain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins what a bone's Transform rows write in each mode.  Pose mode: the Head, the Angle, and the Scale pose the bone
 * unkeyed, the row reading back what was typed, and nothing else writes.  Edit mode: the Head, the Tail, the Length,
 * and the Base Angle edit the rest of a bone the session edits, with what is under the bone resting where it rested,
 * the Length and the Base Angle exactly as typed.  Object mode: the Head and the Scale move the whole bone, every key,
 * with its art following and the operation strip registered, only at the default pose and under no unkeyed pose, and
 * previewed over a pose the bone holds itself; the Length and the Base Angle are set as they are at any pose.  The
 * envelope is set where the Length is.  A plan writes nothing.
 *
 * The rig's root bone rests from the world origin to twenty above it, turned by nothing, at a scale of one.  A bone
 * of length ten sits on its tail, and a quad of art hangs under the root bone over x 0..5, centered on (2.5, 7.5).
 */
class BoneRowEditsTest {
	private val turn = LATTICE_RIG_TURN
	private val tip = LATTICE_RIG_TIP

	/**
	 * A session over the bone chain with the root bone selected, in [mode].
	 *
	 * @param EditorMode  mode  The mode to enter.
	 * @param Map         pose  The rig's pose.
	 * @param PuppetModel model The rig.
	 * @return EditorSession The session.
	 */
	private fun sessionIn(mode: EditorMode, pose: Map<ParameterId, Float> = emptyMap(), model: PuppetModel = latticeRigModelWithBoneChain()): EditorSession {
		val session = EditorSession(model, initialPose = pose)
		val target = SelectionTarget.Deformer(turn)
		session.setSelection(Selection(setOf(target), target))
		session.setMode(mode)
		assertEquals(mode, session.mode.value)

		return session
	}

	/** The bone as the session shows it with no gesture running. */
	private fun shownBone(session: EditorSession, boneId: DeformerId = turn): DeformerPlacement.Rotation {
		val shown = session.shownPlacement()

		return assertNotNull(deformerPlacement(session.model.value, shown.pose, boneId, shown.heldForms) as? DeformerPlacement.Rotation)
	}

	private fun bone(session: EditorSession, boneId: DeformerId = turn): Deformer.Rotation = session.model.value.deformerById.getValue(boneId) as Deformer.Rotation

	private fun artCenter(session: EditorSession): Pair<Float, Float> {
		val bounds = assertNotNull(drawableWorldTransform(session.model.value, session.shownPlacement(), LATTICE_RIG_HELD_ART, session.mode.value)).bounds

		return bounds.centerX to bounds.centerY
	}

	private fun lastLabel(session: EditorSession): String? = session.historyView.value.steps.last().labelKey

	@Test
	fun poseModePosesTheBoneUnkeyedAndReadsBackWhatWasTyped() {
		val session = sessionIn(EditorMode.Pose)
		val model = session.model.value

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Head(8f, 3f), null))
		assertEquals(8f, shownBone(session).worldPivotX, 1e-4f)
		assertEquals(3f, shownBone(session).worldPivotZ, 1e-4f)
		assertEquals("change.pose.bone.move", lastLabel(session))

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Angle(30f), null))
		assertEquals(30f, shownBone(session).angleDegrees, 1e-4f)
		assertEquals(8f, shownBone(session).worldPivotX, 1e-4f, "the head the bone was posed at is kept")
		assertEquals("change.pose.bone.rotate", lastLabel(session))

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Scale(1.5f), null))
		assertEquals(1.5f, shownBone(session).scale, 1e-5f)
		assertEquals(30f, shownBone(session).angleDegrees, 1e-4f)
		assertEquals("change.pose.bone.scale", lastLabel(session))
		assertTrue(session.commitBoneRow(turn, BoneRowValue.Scale(3f), null))
		assertEquals(3f, shownBone(session).scale, 1e-5f, "the scale typed, whatever scale it had")

		assertSame(model, session.model.value, "a pose is held, not written into the document")
		assertNotNull(session.pendingDeformerForms.value.pivots[turn])
	}

	@Test
	fun poseModeWritesNothingButThePivot() {
		val session = sessionIn(EditorMode.Pose)

		for (value in listOf(BoneRowValue.Tail(5f, 5f), BoneRowValue.Length(30f), BoneRowValue.BaseAngle(15f), BoneRowValue.Envelope(BoneEnvelope(3f, 1f, 5f)))) {
			assertNull(session.planBoneRow(turn, value), "${value.field} only shows while the bone is posed")
			assertFalse(session.commitBoneRow(turn, value, null))
		}

		assertTrue(session.pendingDeformerForms.value.isEmpty)
		assertNull(session.planBoneRow(turn, BoneRowValue.Angle(shownBone(session).angleDegrees)), "the angle it already has changes nothing")
	}

	@Test
	fun editModeMovesTheHeadOrTheTailAndTheArtStays() {
		val session = sessionIn(EditorMode.Edit)
		val art = artCenter(session)

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Head(5f, 5f), null))
		assertEquals(5f, shownBone(session).worldPivotX, 1e-3f)
		assertEquals(5f, shownBone(session).worldPivotZ, 1e-3f)
		assertEquals(0f, shownBone(session).worldTailX, 1e-3f, "the tail stays where it was")
		assertEquals(20f, shownBone(session).worldTailZ, 1e-3f)
		assertEquals("change.bone.move", lastLabel(session))

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Tail(12f, 18f), null))
		assertEquals(12f, shownBone(session).worldTailX, 1e-3f)
		assertEquals(18f, shownBone(session).worldTailZ, 1e-3f)
		assertEquals(5f, shownBone(session).worldPivotX, 1e-3f, "the head stays where it was")

		assertEquals(art.first, artCenter(session).first, 1e-3f, "the art rests where it rested")
		assertEquals(art.second, artCenter(session).second, 1e-3f)
		assertEquals(0f, shownBone(session, tip).worldPivotX, 1e-3f, "and so does the bone on the old tail")
		assertEquals(20f, shownBone(session, tip).worldPivotZ, 1e-3f)
	}

	@Test
	fun editModeSetsTheLengthAndTheBaseAngleExactlyAndTheArtStays() {
		val session = sessionIn(EditorMode.Edit)
		val art = artCenter(session)
		val drawables = session.model.value.drawables

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Length(30f), null))
		assertEquals(30f, bone(session).length)
		assertEquals(0f, bone(session).baseAngle)
		assertSame(drawables, session.model.value.drawables, "a length rewrites nothing under the bone")
		assertEquals("change.bone.scale", lastLabel(session))

		assertTrue(session.commitBoneRow(turn, BoneRowValue.BaseAngle(30f), null))
		assertEquals(30f, bone(session).baseAngle, "exactly as typed")
		assertEquals(30f, shownBone(session).angleDegrees, 1e-4f)
		assertEquals("change.bone.rotate", lastLabel(session))
		assertEquals(art.first, artCenter(session).first, 1e-3f, "the art rests where it rested")
		assertEquals(art.second, artCenter(session).second, 1e-3f)
		assertEquals(0f, shownBone(session, tip).worldPivotX, 1e-3f, "and so does the bone that was on the tail")
		assertEquals(20f, shownBone(session, tip).worldPivotZ, 1e-3f)

		for (value in listOf(BoneRowValue.Angle(10f), BoneRowValue.Scale(2f))) {
			assertNull(session.planBoneRow(turn, value), "${value.field} is a key's, and Edit mode edits the rest")
		}
	}

	/** The Length row scales a bone's own envelope in the two modes that have the row, which write it by two paths. */
	@Test
	fun aTypedLengthScalesTheBonesOwnEnvelope() {
		for (mode in listOf(EditorMode.Edit, EditorMode.Object)) {
			val rig = latticeRigModelWithBoneChain()
			val sized = rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == turn) (deformer as Deformer.Rotation).copy(envelope = BoneEnvelope(4f, 2f, 10f)) else deformer })
			val session = sessionIn(mode, model = sized)

			assertTrue(session.commitBoneRow(turn, BoneRowValue.Length(30f), null), "$mode")

			assertEquals(BoneEnvelope(6f, 3f, 15f), bone(session).envelope, "$mode: from a length of 20")
		}
	}

	/** An envelope moves nothing, so both modes set it as it is, at any pose, and only what is typed off the sizes it has is a step. */
	@Test
	fun theEnvelopeIsSetAsItIsWhereTheLengthIs() {
		for ((mode, pose) in listOf(EditorMode.Edit to emptyMap(), EditorMode.Object to emptyMap(), EditorMode.Object to mapOf(LATTICE_RIG_PARAMETER to 1f))) {
			val session = sessionIn(mode, pose)
			val before = session.model.value
			val held = BoneEnvelope(2f, 1f, 5f)
			assertEquals(held, bone(session).envelopeOrDefault, "precondition: the default of a bone 20 long")

			val unchanged = assertNotNull(session.planBoneRow(turn, BoneRowValue.Envelope(held)) as? BoneRowPlan.Envelope, "$mode: a scrub passing the sizes the bone has still shows them")
			assertEquals(held, unchanged.sizes)
			assertFalse(session.commitBoneRow(turn, BoneRowValue.Envelope(held), null), "$mode: and landing on them records nothing")
			assertSame(before, session.model.value)

			assertTrue(session.commitBoneRow(turn, BoneRowValue.Envelope(held.copy(tailRadius = 3f)), null))
			assertEquals(BoneEnvelope(2f, 3f, 5f), bone(session).envelope)
			assertEquals("change.deformer.boneEnvelope", lastLabel(session))
			assertSame(before.drawables, session.model.value.drawables, "nothing under the bone changes")
			assertNull(session.adjustableOperation.value)
		}
	}

	/**
	 * Edit mode edits the bones its session holds, the ones its cage draws.  A bone shown in the panel beside them has
	 * no rest on screen for a write to show on, so its rows only show.
	 */
	@Test
	fun editModeWritesOnlyTheBonesItsSessionEdits() {
		val session = sessionIn(EditorMode.Edit)
		val model = session.model.value
		val shown = session.shownPlacement()
		assertEquals(listOf(turn), session.meshSelection.value.boneIds, "precondition: the session edits the root bone alone")

		for (value in listOf(BoneRowValue.Head(5f, 5f), BoneRowValue.Tail(12f, 18f), BoneRowValue.Length(30f), BoneRowValue.BaseAngle(30f), BoneRowValue.Envelope(BoneEnvelope(3f, 1f, 5f)))) {
			assertNotNull(session.planBoneRow(turn, value), "${value.field} writes the bone the session edits")
			assertNull(session.planBoneRow(tip, value), "${value.field} only shows for the bone beside it")
			assertFalse(session.commitBoneRow(tip, value, null))
			assertFalse(boneRowWrites(model, shown, EditorMode.Edit, bone(session, tip), value.field, inEditSession = false), "so the field is dimmed, not left to drop what is typed")
			assertTrue(boneRowWrites(model, shown, EditorMode.Edit, bone(session), value.field, inEditSession = true))
		}

		assertSame(model, session.model.value)
	}

	/**
	 * A scrub of an Object-mode row shows the moved bone's pivot in place of its keys, so it shows over an unkeyed pose
	 * the bone holds itself, exactly where the commit lands once the move has given that pose up.
	 */
	@Test
	fun anObjectMoveIsPreviewedOverThePoseTheBoneHolds() {
		val session = sessionIn(EditorMode.Pose)
		assertTrue(session.commitBoneRow(turn, BoneRowValue.Head(8f, 3f), null))
		session.setMode(EditorMode.Object)
		val held = session.pendingDeformerForms.value
		assertFalse(held.isEmpty, "precondition: the pose is still held")

		val plan = assertNotNull(session.planBoneRow(turn, BoneRowValue.Head(1f, 1f)) as? BoneRowPlan.Object)
		val scrubbed = assertNotNull(deformerPlacement(session.model.value, emptyMap(), turn, held + plan.preview) as? DeformerPlacement.Rotation)
		assertEquals(1f, scrubbed.worldPivotX, 1e-3f, "the scrub's frame lies over the held pose")
		assertEquals(1f, scrubbed.worldPivotZ, 1e-3f)

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Head(1f, 1f), null))
		assertEquals(scrubbed.worldPivotX, shownBone(session).worldPivotX, 1e-4f, "and the commit lands where it showed")
		assertEquals(scrubbed.worldPivotZ, shownBone(session).worldPivotZ, 1e-4f)
		assertEquals(scrubbed.angleDegrees, shownBone(session).angleDegrees, 1e-4f)
	}

	@Test
	fun anObjectValueTheBoneAlreadyHasPlansNothing() {
		val session = sessionIn(EditorMode.Object)
		val rest = shownBone(session)
		val steps = session.historyView.value.steps.size

		assertNull(session.planBoneRow(turn, BoneRowValue.Head(rest.worldPivotX, rest.worldPivotZ)), "the head where it is")
		assertNull(session.planBoneRow(turn, BoneRowValue.Scale(rest.scale)), "the scale it has")
		assertFalse(session.commitBoneRow(turn, BoneRowValue.Head(rest.worldPivotX, rest.worldPivotZ), "viewport-1"))
		assertEquals(steps, session.historyView.value.steps.size)
		assertNull(session.adjustableOperation.value)
	}

	@Test
	fun objectModeMovesAndScalesTheWholeBoneWithItsArt() {
		val session = sessionIn(EditorMode.Object)
		val art = artCenter(session)

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Head(8f, 3f), "viewport-1"))
		assertEquals(8f, shownBone(session).worldPivotX, 1e-3f)
		assertEquals(3f, shownBone(session).worldPivotZ, 1e-3f)
		assertEquals(art.first + 8f, artCenter(session).first, 1e-3f, "the art goes with the bone")
		assertEquals(art.second + 3f, artCenter(session).second, 1e-3f)
		assertEquals("change.object.move", lastLabel(session))
		assertEquals("viewport-1", session.adjustableOperation.value?.areaId, "and the strip can move it again")
		val grid = assertNotNull(bone(session).geometryGrid)
		assertTrue(grid.cells.all { cell -> (cell.form).originX == 8f }, "every key moved, not the shown one alone")

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Scale(2f), "viewport-1"))
		assertEquals(2f, shownBone(session).scale, 1e-5f)
		assertEquals(8f, shownBone(session).worldPivotX, 1e-3f, "from its head")
		assertTrue(assertNotNull(bone(session).geometryGrid).cells.all { cell -> cell.form.scale == 2f })
		assertEquals("change.object.scale", lastLabel(session))
		assertTrue(session.commitBoneRow(turn, BoneRowValue.Scale(3f), null))
		assertEquals(3f, shownBone(session).scale, 1e-5f, "the scale typed, whatever scale it had")

		for (value in listOf(BoneRowValue.Tail(1f, 1f), BoneRowValue.Angle(10f))) {
			assertNull(session.planBoneRow(turn, value), "${value.field} only shows in Object mode")
		}
	}

	@Test
	fun objectModeSetsTheLengthAndTheBaseAngleAtAnyPose() {
		val session = sessionIn(EditorMode.Object, mapOf(LATTICE_RIG_PARAMETER to 1f))

		assertNull(session.planBoneRow(turn, BoneRowValue.Head(8f, 3f)), "a move of every key waits for the default pose")
		assertNull(session.planBoneRow(turn, BoneRowValue.Scale(2f)))

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Length(30f), null))
		assertEquals(30f, bone(session).length)
		assertEquals("change.deformer.boneLength", lastLabel(session))

		assertTrue(session.commitBoneRow(turn, BoneRowValue.BaseAngle(15f), null))
		assertEquals(15f, bone(session).baseAngle)
		assertEquals("change.deformer.baseAngle", lastLabel(session))
		assertNull(session.adjustableOperation.value, "neither is a transform the strip reruns")
	}

	@Test
	fun objectModeMovesNoBoneThatRidesAnUnkeyedPose() {
		val session = sessionIn(EditorMode.Pose)
		assertTrue(session.commitBoneRow(turn, BoneRowValue.Head(8f, 3f), null))
		session.setMode(EditorMode.Object)
		assertFalse(session.pendingDeformerForms.value.isEmpty, "precondition: the pose is still held")

		assertNull(session.planBoneRow(tip, BoneRowValue.Head(0f, 0f)), "the bone on its tail is posed by it")
		assertNotNull(session.planBoneRow(turn, BoneRowValue.Head(1f, 1f)), "the bone holding the pose itself moves, and gives the pose up")

		assertTrue(session.commitBoneRow(turn, BoneRowValue.Head(1f, 1f), null))
		assertTrue(session.pendingDeformerForms.value.isEmpty, "the keys the pose stood in for have moved")
		assertEquals(1f, shownBone(session).worldPivotX, 1e-3f)
	}

	@Test
	fun aPlanWritesNothing() {
		for (mode in EditorMode.entries) {
			val session = sessionIn(mode)
			val model = session.model.value
			val steps = session.historyView.value.steps.size

			assertNotNull(session.planBoneRow(turn, BoneRowValue.Head(8f, 3f)), "the Head writes in $mode")

			assertSame(model, session.model.value)
			assertEquals(DeformerFormOverrides.Empty, session.pendingDeformerForms.value)
			assertEquals(steps, session.historyView.value.steps.size)
		}
	}
}