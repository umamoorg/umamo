package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.KeyformAim
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterSelection
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.keyform.PoseKeyKind
import org.umamo.edit.keyform.captureKeysOnTracks
import org.umamo.edit.keyform.posedKeyTracks
import org.umamo.edit.keyform.rotationGridPivotAt
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.TransformRowSpace
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.transformGestureParametersOf
import org.umamo.edit.withParameter
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.moveIn
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins G / R / S over whole bones in Pose mode, driven through the real Object overlay: a gesture previews the
 * bone's pivot with no model push and lands as one pending step the strip reruns, a turn and a scale land where the
 * viewport would draw them, a Scale locked to an axis keeps the head on it and still scales the bone by one number, a
 * second gesture builds on the first, a selected chain moves once or curls by the pivot mode, a cancel leaves nothing,
 * a gesture that ends where it began records nothing, and a key stores the pose.
 */
@OptIn(ExperimentalTestApi::class)
class PoseBoneGestureTest {
	private val tipId = LATTICE_RIG_TIP
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val tip = SelectionTarget.Deformer(tipId)

	/** Where the pointer rests before a gesture latches: the gesture measures from here. */
	private val gestureStart = LATTICE_RIG_GESTURE_START

	/** Forty pixels right of [gestureStart]: ten world units at the rig's zoom. */
	private val tenUnitsRight = LATTICE_RIG_TEN_UNITS_RIGHT

	/**
	 * A session over the lattice rig's bone chain ([latticeRigModelWithBoneChain]) with the given bones selected, the
	 * last active, and Pose mode entered: whole bones are what is selected.
	 *
	 * @param List<SelectionTarget> selected The bones to select.
	 * @return EditorSession The session.
	 */
	private fun bonePosingSession(selected: List<SelectionTarget>): EditorSession {
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(selected.toSet(), selected.lastOrNull()))
		session.togglePoseMode()
		assertEquals(EditorMode.Pose, session.mode.value)
		assertTrue(session.meshSelection.value.owners.isEmpty(), "a bone active poses bones, with no lattice in the session")

		return session
	}

	/**
	 * Latches [kind] in the left area and drags it ten world units right from [gestureStart], through a point on the
	 * way: a Rotate measures its angle from one pointer sample to the next, so it needs two.
	 *
	 * @param EditorSession    session The session.
	 * @param MeshOperatorKind kind    The operator.
	 */
	private fun ComposeUiTest.dragTenUnitsRight(session: EditorSession, kind: MeshOperatorKind) {
		moveIn(LEFT_AREA, listOf(gestureStart))
		session.beginObjectOperator(kind, LEFT_AREA)
		waitForIdle()
		moveIn(LEFT_AREA, listOf(Offset((gestureStart.x + tenUnitsRight.x) / 2f, gestureStart.y), tenUnitsRight))
	}

	private fun pending(session: EditorSession, boneId: DeformerId): RotationPivotForm = assertNotNull(session.pendingDeformerForms.value.pivots[boneId], "$boneId holds a pose")

	private fun drawn(session: EditorSession, boneId: DeformerId): BonePose = assertNotNull(bonePoseAt(session.model.value, session.pose.value, boneId, session.pendingDeformerForms.value))

	@Test
	fun aGrabPreviewsTheBoneAndLandsAsOnePendingStep() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session
			val modelBefore = session.model.value
			val stepsBefore = session.historyView.value.steps.size
			val pushesBefore = fixture.service.pushedModels.size

			dragTenUnitsRight(session, MeshOperatorKind.Grab)

			assertEquals(pushesBefore, fixture.service.pushedModels.size, "posing a bone pushes no model")
			val preview = assertNotNull(fixture.service.pushedPosePreviews.lastOrNull()?.pivots?.get(LATTICE_RIG_TURN), "it previews the pivot")
			assertEquals(10f, preview.originX, 1e-3f, "ten units right, in the bone's parent space")
			assertEquals(0f, preview.angle, 1e-3f, "a grab turns nothing")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertNull(session.activeObjectOperator.value, "the confirm cleared the operator")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
			assertEquals("change.pose.bone.move", session.historyView.value.steps.last().labelKey)
			assertSame(modelBefore, session.model.value, "the document is untouched")
			assertEquals(10f, pending(session, LATTICE_RIG_TURN).originX, 1e-3f, "the pose is held where it was dragged")
			assertSame(session.pendingDeformerForms.value, fixture.service.pushedPoseOverrides.last(), "the teardown handed the renderer the held pose")
			assertTrue(fixture.service.pushedPosePreviews.last().isEmpty, "and then cleared the preview")

			// The strip's Move X poses the bone again from where the gesture found it and amends the step.
			val record = assertNotNull(session.adjustableOperation.value)
			assertEquals(LEFT_AREA, record.areaId)
			val row = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.MOVE_X } as OperatorParameter.FloatParameter
			session.adjustLastOperation(record.parameters.withParameter(TransformParameterKeys.MOVE_X, row.copy(value = 4f)), adjustedKey = TransformParameterKeys.MOVE_X)
			assertEquals(4f, pending(session, LATTICE_RIG_TURN).originX, 1e-3f, "the rerun lands four units right instead")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "amending the same step")

			session.undo()
			assertTrue(session.pendingDeformerForms.value.isEmpty, "undo takes the pose back")
		}

	@Test
	fun aSecondGrabBuildsOnThePoseTheBoneHolds() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session

			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			clickIn(LEFT_AREA, tenUnitsRight)
			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals(20f, pending(session, LATTICE_RIG_TURN).originX, 1e-3f, "ten units from where the first grab left it")
		}

	@Test
	fun aRotateTurnsTheBoneAboutItsHeadAsTheViewportDrawsIt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session
			val before = drawn(session, LATTICE_RIG_TURN)

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals("change.pose.bone.rotate", session.historyView.value.steps.last().labelKey)
			assertNotEquals(0f, pending(session, LATTICE_RIG_TURN).angle, "the drag turned it")

			// Set the strip's Angle to a turn worth seeing, and hold the bone to what that turn does to its tail.
			val record = assertNotNull(session.adjustableOperation.value)
			val row = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.ANGLE } as OperatorParameter.FloatParameter
			val adjusted = record.parameters.withParameter(TransformParameterKeys.ANGLE, row.copy(value = 30f))
			session.adjustLastOperation(adjusted, adjustedKey = TransformParameterKeys.ANGLE)
			val radians = transformGestureParametersOf(MeshOperatorKind.Rotate, TransformRowSpace.World, adjusted).rotationRadians
			val after = drawn(session, LATTICE_RIG_TURN)
			val offsetX = before.tailWorldX - before.headWorldX
			val offsetZ = before.tailWorldZ - before.headWorldZ

			assertNotEquals(0f, radians, "the row turns the bone")
			assertEquals(30f, abs(pending(session, LATTICE_RIG_TURN).angle), 1e-3f, "the keyed angle moves by the turn")
			assertEquals(before.headWorldX, after.headWorldX, 1e-3f, "the head stays")
			assertEquals(before.headWorldZ, after.headWorldZ, 1e-3f)
			assertEquals(before.headWorldX + offsetX * cos(radians) - offsetZ * sin(radians), after.tailWorldX, 1e-2f, "the tail swings by the turn")
			assertEquals(before.headWorldZ + offsetX * sin(radians) + offsetZ * cos(radians), after.tailWorldZ, 1e-2f)
		}

	@Test
	fun aScaleGrowsTheBoneAboutItsOwnHead() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session

			dragTenUnitsRight(session, MeshOperatorKind.Scale)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals("change.pose.bone.scale", session.historyView.value.steps.last().labelKey)
			val posed = pending(session, LATTICE_RIG_TURN)
			assertNotEquals(1f, posed.scale, "the drag scaled it")
			assertEquals(0f, posed.originX, 1e-3f, "about its own head")
			assertEquals(0f, posed.angle, 1e-3f)
		}

	/**
	 * A Scale about the 2D cursor, locked to an axis: the head goes out from the cursor along that axis alone, the bone
	 * scales by the gesture's one factor all the same, and the strip shows that factor as the locked axis's row alone,
	 * so its rerun keeps the lock.
	 */
	@Test
	fun aScaleLockedToAnAxisKeepsTheHeadOnItAndStillScalesTheBone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session
			// Ten units left of the head and ten below it, so an unlocked Scale would move the head along both axes.
			val cursor = -10f
			session.setPivotMode(TransformPivotMode.Cursor)
			session.setCursor2d(cursor, cursor)
			assertEquals(0f, drawn(session, LATTICE_RIG_TURN).headWorldX, 1e-6f, "precondition: the head is at the origin")
			assertEquals(0f, drawn(session, LATTICE_RIG_TURN).headWorldZ, 1e-6f)

			for ((axis, rowKey) in listOf(TransformAxisConstraint.AxisX to TransformParameterKeys.SCALE_X, TransformAxisConstraint.AxisZ to TransformParameterKeys.SCALE_Z)) {
				moveIn(LEFT_AREA, listOf(gestureStart))
				session.beginObjectOperator(MeshOperatorKind.Scale, LEFT_AREA)
				waitForIdle()
				session.toggleAxisConstraint(axis)
				assertEquals(axis, session.axisConstraint.value, "a posed bone's Scale takes the lock")
				moveIn(LEFT_AREA, listOf(tenUnitsRight))
				clickIn(LEFT_AREA, tenUnitsRight)

				assertEquals("change.pose.bone.scale", session.historyView.value.steps.last().labelKey)
				val record = assertNotNull(session.adjustableOperation.value)
				val row = record.parameters.single() as OperatorParameter.FloatParameter
				assertEquals(rowKey, row.key, "the strip shows the locked axis's factor alone")
				assertNotEquals(1f, row.value, "the drag scaled it")
				assertHeadOutFrom(cursor, axis, row.value, session)

				// The strip's one row scales the bone again from where the gesture found it, still along the locked axis.
				session.adjustLastOperation(record.parameters.withParameter(rowKey, row.copy(value = 2f)), adjustedKey = rowKey)
				assertHeadOutFrom(cursor, axis, 2f, session)

				session.undo()
				assertTrue(session.pendingDeformerForms.value.isEmpty, "undo takes the pose back")
			}
		}

	/**
	 * Asserts the root bone, whose head started at the origin, is scaled by [factor] with its head moved out from a
	 * pivot at ([pivot], [pivot]) by that factor along [axis] alone.
	 *
	 * @param Float                   pivot   The pivot's world x and z.
	 * @param TransformAxisConstraint axis    The locked axis.
	 * @param Float                   factor  The Scale's factor.
	 * @param EditorSession           session The session.
	 */
	private fun assertHeadOutFrom(pivot: Float, axis: TransformAxisConstraint, factor: Float, session: EditorSession) {
		val along = pivot - pivot * factor
		val bone = drawn(session, LATTICE_RIG_TURN)

		assertEquals(factor, pending(session, LATTICE_RIG_TURN).scale, 1e-4f, "$axis: the bone scales by the one factor")
		assertEquals(if (axis == TransformAxisConstraint.AxisX) along else 0f, bone.headWorldX, 1e-3f, "$axis: the head's x")
		assertEquals(if (axis == TransformAxisConstraint.AxisZ) along else 0f, bone.headWorldZ, 1e-3f, "$axis: the head's z")
	}

	@Test
	fun aBoneUnderASelectedBoneMovesWithItOnceAndAChainCurlsAboutIndividualOrigins() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(tip, turn)))
			val session = fixture.session

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)
			assertEquals(setOf(LATTICE_RIG_TURN), session.pendingDeformerForms.value.pivots.keys, "the bone on the tail follows its parent")

			session.undo()
			session.setPivotMode(TransformPivotMode.IndividualOrigins)
			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals(setOf(LATTICE_RIG_TURN, tipId), session.pendingDeformerForms.value.pivots.keys, "about their own heads, both turn")
			assertEquals(pending(session, LATTICE_RIG_TURN).angle, pending(session, tipId).angle, 1e-3f, "by the same angle")
			assertNotEquals(0f, pending(session, tipId).angle)
			assertEquals(-20f, pending(session, tipId).originY, 1e-3f, "and the bone on the tail stays on the tail")
		}

	@Test
	fun aCancelLeavesNothingHeld() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session
			val stepsBefore = session.historyView.value.steps.size

			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			assertFalse(fixture.service.pushedPosePreviews.last().isEmpty)
			clickIn(LEFT_AREA, tenUnitsRight, MouseButton.Secondary)

			assertNull(session.activeObjectOperator.value)
			assertEquals(stepsBefore, session.historyView.value.steps.size, "nothing is recorded")
			assertTrue(session.pendingDeformerForms.value.isEmpty)
			assertTrue(fixture.service.pushedPosePreviews.last().isEmpty, "the preview is cleared")
		}

	/** A Grab locked to X and dragged along Z alone goes nowhere: it records no step and leaves the bone unposed. */
	@Test
	fun aGestureThatEndsWhereItBeganRecordsNothing() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session
			val stepsBefore = session.historyView.value.steps.size
			val straightDown = Offset(gestureStart.x, gestureStart.y + 40f)

			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginObjectOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
			moveIn(LEFT_AREA, listOf(straightDown))
			clickIn(LEFT_AREA, straightDown)

			assertNull(session.activeObjectOperator.value, "the confirm cleared the operator")
			assertEquals(stepsBefore, session.historyView.value.steps.size, "nothing moved, so nothing is recorded")
			assertTrue(session.pendingDeformerForms.value.isEmpty, "and the bone holds no pose")
			assertNull(session.adjustableOperation.value, "with no step for the strip to rerun")
		}

	@Test
	fun leavingTheModeMidGestureDropsIt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session

			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			session.togglePoseMode()
			waitForIdle()

			assertNull(session.activeObjectOperator.value)
			assertTrue(session.pendingDeformerForms.value.isEmpty, "an abandoned gesture holds nothing")
			assertTrue(fixture.service.pushedPosePreviews.last().isEmpty, "and its preview is cleared")
		}

	@Test
	fun insertKeyStoresThePoseOnTheBone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn)))
			val session = fixture.session
			session.setParameterSelection(ParameterSelection(setOf(LATTICE_RIG_PARAMETER), LATTICE_RIG_PARAMETER))

			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			clickIn(LEFT_AREA, tenUnitsRight)
			session.captureKeysOnTracks(assertNotNull(session.posedKeyTracks(PoseKeyKind.Held)), null, KeyformAim.Pose)

			assertTrue(session.pendingDeformerForms.value.isEmpty, "the key consumed the pose")
			assertEquals(10f, assertNotNull(session.model.value.rotationGridPivotAt(LATTICE_RIG_TURN, session.pose.value)).originX, 1e-3f, "and stores it at the pose")
		}

	@Test
	fun theActiveBonesHeadIsThePivotEvenWhenItFollowsASelectedBone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(bonePosingSession(listOf(turn, tip)))
			val session = fixture.session
			session.setPivotMode(TransformPivotMode.ActiveElement)
			val tipBefore = drawn(session, tipId)

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals(setOf(LATTICE_RIG_TURN), session.pendingDeformerForms.value.pivots.keys, "the outer bone alone is posed")
			assertNotEquals(0f, pending(session, LATTICE_RIG_TURN).angle, "and it turned")
			assertEquals(tipBefore.headWorldX, drawn(session, tipId).headWorldX, 1e-3f, "about the active bone's head, which stays where it was")
			assertEquals(tipBefore.headWorldZ, drawn(session, tipId).headWorldZ, 1e-3f)
			assertNotEquals(0f, drawn(session, LATTICE_RIG_TURN).headWorldX, "so the outer bone's head swings round it")
		}
}