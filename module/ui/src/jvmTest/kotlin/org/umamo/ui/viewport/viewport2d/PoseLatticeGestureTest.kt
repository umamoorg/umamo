package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.DepthSurface
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.KeyformAim
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshSelectMode
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterSelection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.keyform.captureKeysOnTracks
import org.umamo.edit.setMeshSelectMode
import org.umamo.edit.transform.PIVOT_DEPTH_STEP
import org.umamo.edit.transform.RotationAxis
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.transform.depthOffsetOf
import org.umamo.edit.withParameter
import org.umamo.render.eval.warpLatticeAt
import org.umamo.render.pick.PickCandidate
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.valuesFor
import org.umamo.ui.transform.MedianCoordinate
import org.umamo.ui.transform.coveredMedianMove
import org.umamo.ui.transform.elementEditStageOf
import org.umamo.ui.transform.moveCoveredMedianAdjustable
import org.umamo.ui.viewport.LiveParams
import org.umamo.ui.viewport.LiveParamsAdapter
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.gizmoAreaTag
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.workspace.commands.CommandRouting
import org.umamo.ui.workspace.commands.SessionAvailability
import org.umamo.ui.workspace.commands.topologyCommands
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Pose mode on a warp's lattice through the 2D overlay itself, at a pose between the rig's keys: Ctrl+Tab opens
 * the selected warp's points, the select modes pick points, grid lines, and cells, a drag previews through the
 * renderer's lattice preview so the art follows with no model push, and the confirm holds the shape pending as one
 * step the strip amends; keying it stores the shape and clears the mark, a scrub discards it with a notice, and Alt+Q
 * moves the session to another warp.
 *
 * The lattice rig's body warp spans world x 0..40 and z -40..0: points 0 (0, 0), 1 (40, 0), 2 (0, -40), and
 * 3 (40, -40), one cell between them; the head warp sits inside it.
 */
@OptIn(ExperimentalTestApi::class)
class PoseLatticeGestureTest {
	private val body: ElementOwner = ElementOwner.Deformer(LATTICE_RIG_BODY)

	/** Where the pointer rests before a gesture latches: the gesture measures from here. */
	private val gestureStart = LATTICE_RIG_GESTURE_START

	/** Forty pixels right of [gestureStart]: ten world units at the rig's zoom. */
	private val tenUnitsRight = LATTICE_RIG_TEN_UNITS_RIGHT

	/** The pose the cases shape at: between the rig's two keys. */
	private val pose = mapOf(LATTICE_RIG_PARAMETER to 0.5f)

	/**
	 * The lattice rig posed between its keys with the body warp selected, then Ctrl+Tab, with [points] selected and
	 * [active] the active one.
	 *
	 * @param Set<Int> points The selected points.
	 * @param Int?     active The active point, or null.
	 * @return EditorSession The session, in Pose mode.
	 */
	private fun poseSession(
		points: Set<Int> = emptySet(),
		active: Int? = null,
	): EditorSession {
		val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_BODY)))
		session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + pose)
		session.setParameterSelection(ParameterSelection(setOf(LATTICE_RIG_PARAMETER), LATTICE_RIG_PARAMETER))
		session.togglePoseMode()
		assertEquals(EditorMode.Pose, session.mode.value)
		assertEquals(listOf(body), session.meshSelection.value.owners, "Ctrl+Tab on the warp poses its lattice")

		session.selectLatticePoints(body, points, active)

		return session
	}

	/**
	 * A warp's lattice in world space as the session's pose draws it with its pending lattices.
	 *
	 * @param EditorSession session    The session.
	 * @param DeformerId    deformerId The warp.
	 * @return FloatArray The world points.
	 */
	private fun posedWorld(
		session: EditorSession,
		deformerId: DeformerId,
	): FloatArray = assertNotNull(warpLatticeAt(session.model.value, session.pose.value, deformerId, session.pendingDeformerForms.value)).world

	/** A Z-locked Pose Rotate lands in depth at the wheel-pushed pivot, and its strip rows rerun and write back. */
	@Test
	fun aZLockedDepthRotationLandsAndTheStripBendsIt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(0, 1, 2, 3), active = 3))
			val session = fixture.session
			val before = posedWorld(session, LATTICE_RIG_BODY)
			val pivotX = (before[0] + before[2] + before[4] + before[6]) / 4f
			val pivotZ = (before[1] + before[3] + before[5] + before[7]) / 4f
			session.setPivotDepth(10f)
			moveIn(LEFT_AREA, listOf(gestureStart))

			session.beginMeshOperator(MeshOperatorKind.Rotate, LEFT_AREA)
			waitForIdle()
			session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
			assertEquals(TransformAxisConstraint.AxisZ, session.axisConstraint.value, "a Pose Rotate locks the axis it turns about")

			// The primary-modifier wheel pushes the pivot away (wheel up), one fixed world step per event.
			onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performKeyInput { keyDown(Key.CtrlLeft) }
			scrollIn(LEFT_AREA, -1f)
			onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performKeyInput { keyUp(Key.CtrlLeft) }
			val pushedDepth = session.pivotDepth.value
			assertEquals(10f + PIVOT_DEPTH_STEP, pushedDepth, "one wheel step pushes the pivot one fixed step into the screen")
			val radiusBefore = session.proportionalSettings.value.radiusWorld
			scrollIn(LEFT_AREA, -1f)
			assertEquals(pushedDepth, session.pivotDepth.value, "the plain wheel leaves the depth alone")
			assertEquals(radiusBefore, session.proportionalSettings.value.radiusWorld, "and resizes no halo while proportional editing is off")

			// The test input's first move after a scroll arrives as an Enter, which drives nothing, so step through a
			// point first.
			moveIn(LEFT_AREA, listOf(gestureStart + Offset(1f, 0f), tenUnitsRight))
			clickIn(LEFT_AREA, tenUnitsRight)

			val record = assertNotNull(session.adjustableOperation.value)
			val angle = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.ANGLE } as OperatorParameter.FloatParameter
			val radians = angle.value * PI.toFloat() / 180f
			assertEquals(40f * PI.toFloat() / RIG_AREA_HEIGHT, radians, 1e-3f, "forty pixels across a 300 px shorter side")
			assertEquals(RotationAxis.Z.choiceKey, (record.parameters.first { parameter -> parameter.key == TransformParameterKeys.AXIS } as OperatorParameter.ChoiceParameter).value)
			val landed = posedWorld(session, LATTICE_RIG_BODY)

			for (pointIndex in 0 until 4) {
				val expectedX = pivotX + (before[pointIndex * 2] - pivotX) * cos(radians) + pushedDepth * sin(radians)
				assertEquals(expectedX, landed[pointIndex * 2], 1e-2f, "point $pointIndex squashes and slides")
				assertEquals(before[pointIndex * 2 + 1], landed[pointIndex * 2 + 1], 1e-3f, "and keeps its height")
			}

			assertEquals(pivotZ, (landed[1] + landed[3] + landed[5] + landed[7]) / 4f, 1e-3f)

			// Cylinder on the strip reruns from the base and sticks for the next turn; so does a typed depth.
			val surface = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.DEPTH_SURFACE } as OperatorParameter.ChoiceParameter
			session.adjustLastOperation(
				record.parameters.withParameter(TransformParameterKeys.DEPTH_SURFACE, surface.copy(value = DepthSurface.Cylinder.choiceKey)),
				adjustedKey = TransformParameterKeys.DEPTH_SURFACE,
			)
			assertEquals(DepthSurface.Cylinder, session.depthSurface.value, "the Surface row writes back")
			val bent = posedWorld(session, LATTICE_RIG_BODY)
			val cornerDepth = depthOffsetOf(before[0] - pivotX, before[1] - pivotZ, 0f, pushedDepth, DepthSurface.Cylinder, RotationAxis.Z)
			assertEquals(pivotX + (before[0] - pivotX) * cos(radians) - cornerDepth * sin(radians), bent[0], 1e-2f, "the corner sits on the cylinder")

			val adjusted = assertNotNull(session.adjustableOperation.value)
			val depthRow = adjusted.parameters.first { parameter -> parameter.key == TransformParameterKeys.PIVOT_DEPTH } as OperatorParameter.FloatParameter
			session.adjustLastOperation(adjusted.parameters.withParameter(TransformParameterKeys.PIVOT_DEPTH, depthRow.copy(value = 75f)), adjustedKey = TransformParameterKeys.PIVOT_DEPTH)
			assertEquals(75f, session.pivotDepth.value, "the Depth row writes back")
		}

	/** A Z lock pressed after the pointer moved re-drives at once, so an Enter with no move after it lands the depth rotation. */
	@Test
	fun aLockPressedMidRotationLandsInDepthWithoutAMove() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(0, 1, 2, 3), active = 3))
			val session = fixture.session
			val before = posedWorld(session, LATTICE_RIG_BODY)
			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Rotate, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			val previewsBefore = fixture.service.pushedLatticePreviews.size

			session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
			waitForIdle()
			assertEquals(previewsBefore + 1, fixture.service.pushedLatticePreviews.size, "the lock re-drove the preview")
			session.requestMeshConfirm()
			waitForIdle()

			val record = assertNotNull(session.adjustableOperation.value)
			val axis = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.AXIS } as OperatorParameter.ChoiceParameter
			assertEquals(RotationAxis.Z.choiceKey, axis.value, "the rotation landed about Z")
			val landed = posedWorld(session, LATTICE_RIG_BODY)

			for (pointIndex in 0 until 4) {
				assertEquals(before[pointIndex * 2 + 1], landed[pointIndex * 2 + 1], 1e-3f, "point $pointIndex keeps its height, as a turn about Z does")
			}
		}

	/** Partial wheel notches gathered about one axis are dropped as the lock moves to the other, so they never add up to a push. */
	@Test
	fun partialNotchesDoNotCarryAcrossALockChange() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(0, 1, 2, 3), active = 3))
			val session = fixture.session
			session.setPivotDepth(10f)
			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Rotate, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
			waitForIdle()

			onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performKeyInput { keyDown(Key.CtrlLeft) }
			scrollIn(LEFT_AREA, -0.6f)
			assertEquals(10f, session.pivotDepth.value, "a partial notch pushes nothing yet")
			session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
			waitForIdle()
			scrollIn(LEFT_AREA, -0.6f)
			onNodeWithTag(gizmoAreaTag(LEFT_AREA)).performKeyInput { keyUp(Key.CtrlLeft) }

			assertEquals(10f, session.pivotDepth.value, "the partial notch about Z went with the lock change")
		}

	/** A surface cycled mid-rotation re-drives with no pointer move, and the rotation lands on it. */
	@Test
	fun aSurfaceCycledMidRotationReDrivesAtOnceAndLands() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(0, 1, 2, 3), active = 3))
			val session = fixture.session
			val before = posedWorld(session, LATTICE_RIG_BODY)
			val pivotX = (before[0] + before[2] + before[4] + before[6]) / 4f
			val pivotZ = (before[1] + before[3] + before[5] + before[7]) / 4f
			session.setPivotDepth(30f)
			session.setDepthSurface(DepthSurface.Flat)
			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Rotate, LEFT_AREA)
			waitForIdle()
			session.toggleAxisConstraint(TransformAxisConstraint.AxisZ)
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			val previewsBefore = fixture.service.pushedLatticePreviews.size

			// T's cycle (the key ladder calls this) re-drives with no pointer move, Flat on to Cylinder.
			session.cycleDepthSurface(announce = false)
			waitForIdle()
			assertEquals(previewsBefore + 1, fixture.service.pushedLatticePreviews.size, "the cycle re-drove the preview")

			clickIn(LEFT_AREA, tenUnitsRight)

			val record = assertNotNull(session.adjustableOperation.value)
			val surface = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.DEPTH_SURFACE } as OperatorParameter.ChoiceParameter
			assertEquals(DepthSurface.Cylinder.choiceKey, surface.value, "the rotation landed Cylinder")
			val angle = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.ANGLE } as OperatorParameter.FloatParameter
			val radians = angle.value * PI.toFloat() / 180f
			val landed = posedWorld(session, LATTICE_RIG_BODY)
			val cornerDepth = depthOffsetOf(before[0] - pivotX, before[1] - pivotZ, 0f, 30f, DepthSurface.Cylinder, RotationAxis.Z)
			assertEquals(pivotX + (before[0] - pivotX) * cos(radians) - cornerDepth * sin(radians), landed[0], 1e-2f, "the corner sits on the cylinder")
		}

	@Test
	fun theSelectModesPickPointsGridLinesAndCells() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession())
			val session = fixture.session

			clickIn(LEFT_AREA, rigScreenOf(40f, 0f))
			assertEquals(setOf<MeshElement>(MeshElement.Vertex(1)), session.meshSelection.value.elementsOf(body), "a click picks the point under it")

			session.setMeshSelectMode(MeshSelectMode.Edge)
			waitForIdle()
			clickIn(LEFT_AREA, rigScreenOf(20f, 0f))
			assertEquals(setOf<MeshElement>(MeshElement.Edge(0, 1)), session.meshSelection.value.elementsOf(body), "2 picks the grid line under the click")

			session.setMeshSelectMode(MeshSelectMode.Face)
			waitForIdle()
			clickIn(LEFT_AREA, rigScreenOf(21f, -21f))
			assertEquals(setOf<MeshElement>(MeshElement.Face(0)), session.meshSelection.value.elementsOf(body), "3 picks the whole cell")
		}

	@Test
	fun aGridLineGrabMovesBothItsPoints() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession())
			val session = fixture.session
			session.setMeshSelectMode(MeshSelectMode.Edge)
			waitForIdle()
			clickIn(LEFT_AREA, rigScreenOf(20f, 0f))
			moveIn(LEFT_AREA, listOf(gestureStart))

			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			clickIn(LEFT_AREA, tenUnitsRight)

			val landed = posedWorld(session, LATTICE_RIG_BODY)
			assertEquals(10f, landed[0], 1e-3f, "the line's first point moved")
			assertEquals(50f, landed[2], 1e-3f, "and its second")
			assertEquals(0f, landed[4], 1e-3f, "the rest held")
		}

	@Test
	fun aDragPreviewsTheArtAndLandsAsOnePendingStep() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(3), active = 3))
			val session = fixture.session
			val modelBefore = session.model.value
			val headBefore = posedWorld(session, LATTICE_RIG_HEAD)
			moveIn(LEFT_AREA, listOf(gestureStart))
			val stepsBefore = session.historyView.value.steps.size
			val pushesBefore = fixture.service.pushedModels.size

			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))

			assertEquals(pushesBefore, fixture.service.pushedModels.size, "a posed drag pushes no model")
			assertNotNull(fixture.service.pushedLatticePreviews.lastOrNull()?.get(LATTICE_RIG_BODY), "the art follows through the lattice preview")
			assertNotNull(fixture.livePreview.latticeFormsByDeformer?.get(LATTICE_RIG_BODY), "and the cage through the same forms")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertNull(session.activeMeshOperator.value, "the confirm cleared the operator")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
			assertEquals("change.pose.move", session.historyView.value.steps.last().labelKey)
			assertSame(modelBefore, session.model.value, "the document is untouched")
			val landed = posedWorld(session, LATTICE_RIG_BODY)
			assertEquals(50f, landed[6], 1e-3f, "the point is held where it was dragged")
			assertEquals(-40f, landed[7], 1e-3f)
			assertTrue(posedWorld(session, LATTICE_RIG_HEAD).contentEquals(headBefore).not(), "the warp inside follows, as the art does")
			assertSame(session.pendingDeformerForms.value.lattices, fixture.service.pushedLatticeOverrides.last(), "the renderer took the pending lattice")
			assertTrue(fixture.service.pushedLatticePreviews.last().isEmpty(), "before the preview cleared")

			// The strip's Move X reruns the drag from the step's base and amends the pending lattice.
			val record = assertNotNull(session.adjustableOperation.value)
			val row = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.MOVE_X } as OperatorParameter.FloatParameter
			session.adjustLastOperation(record.parameters.withParameter(TransformParameterKeys.MOVE_X, row.copy(value = 4f)), adjustedKey = TransformParameterKeys.MOVE_X)
			assertEquals(44f, posedWorld(session, LATTICE_RIG_BODY)[6], 1e-3f, "the rerun holds it four units right instead")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "amending the same step")

			session.undo()
			assertTrue(session.pendingDeformerForms.value.lattices.isEmpty(), "undo takes the shape back")
		}

	@Test
	fun shiftVSlidesAPointAndHoldsItAtThePose() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(0), active = 0))
			val session = fixture.session
			val modelBefore = session.model.value
			val slide = topologyCommands(session, CommandRouting { null }, SessionAvailability(session)).single { command -> command.id == "mesh.vertexSlide" }
			assertTrue(slide.availability.isAvailable(), "Shift+V applies wherever points are edited, Pose mode included")
			moveIn(LEFT_AREA, listOf(rigScreenOf(0f, 0f)))

			session.beginMeshOperator(MeshOperatorKind.VertexSlide, LEFT_AREA)
			waitForIdle()
			assertNotNull(session.activeMeshOperator.value, "a posed point has grid-line neighbors to slide toward")
			moveIn(LEFT_AREA, listOf(rigScreenOf(20f, 0f)))
			clickIn(LEFT_AREA, rigScreenOf(20f, 0f))

			assertEquals("change.pose.slide", session.historyView.value.steps.last().labelKey)
			assertSame(modelBefore, session.model.value, "the document is untouched")
			val landed = posedWorld(session, LATTICE_RIG_BODY)
			assertTrue(landed[0] > 1f && landed[0] < 40f, "the point slid along the top line: x ${landed[0]}")
			assertEquals(0f, landed[1], 1e-3f, "and stayed on it")
		}

	/** A posed Grab's strip carries Move Depth, which reruns the Grab with the points pushed into the screen. */
	@Test
	fun aPosedGrabsMoveDepthRowPushesThePointsIntoTheScreen() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(3), active = 3))
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(gestureStart))

			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			assertNotNull(fixture.livePreview.latticeDepthByDeformer?.get(LATTICE_RIG_BODY), "the live preview carries the drag's depth")
			clickIn(LEFT_AREA, tenUnitsRight)

			val record = assertNotNull(session.adjustableOperation.value)
			val depthRow = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.MOVE_DEPTH } as OperatorParameter.FloatParameter
			assertEquals(0f, depthRow.value, "the drag moved nothing in depth")
			session.adjustLastOperation(record.parameters.withParameter(TransformParameterKeys.MOVE_DEPTH, depthRow.copy(value = 12f)), adjustedKey = TransformParameterKeys.MOVE_DEPTH)

			val pending = assertNotNull(session.pendingDeformerForms.value.lattices[LATTICE_RIG_BODY])
			assertContentEquals(floatArrayOf(0f, 0f, 0f, 12f), pending.depth.valuesFor(4), "the moved point sits 12 deep")
			val landed = posedWorld(session, LATTICE_RIG_BODY)
			assertEquals(50f, landed[6], 1e-3f, "and stays where it was dragged")
			assertEquals(-40f, landed[7], 1e-3f)
		}

	@Test
	fun aTypedMedianHoldsThePointsPending() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(3), active = 3))
			val session = fixture.session
			val modelBefore = session.model.value
			val stage = elementEditStageOf(session.mode.value, session.pose.value, session.pendingDeformerForms.value)
			val owners = editOwnerGeometries(session.model.value, session.meshSelection.value.owners, stage)
			val move =
				assertNotNull(
					coveredMedianMove(session.meshSelection.value, owners.map { geometry -> geometry.worldGeometry }, owners.associate { geometry -> geometry.owner to geometry.topology }, stage),
				)

			session.moveCoveredMedianAdjustable(move, MedianCoordinate.X, 50f, LEFT_AREA)

			assertEquals("change.pose.move", session.historyView.value.steps.last().labelKey)
			assertSame(modelBefore, session.model.value, "a posed median holds pending rather than writing the document")
			assertEquals(50f, posedWorld(session, LATTICE_RIG_BODY)[6], 1e-3f, "the point is held where it was typed")
			assertNotNull(session.adjustableOperation.value, "and the strip can adjust it")
		}

	@Test
	fun aCancelLeavesNothingPending() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(3), active = 3))
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(gestureStart))
			val stepsBefore = session.historyView.value.steps.size

			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			clickIn(LEFT_AREA, tenUnitsRight, MouseButton.Secondary)

			assertEquals(stepsBefore, session.historyView.value.steps.size)
			assertTrue(session.pendingDeformerForms.value.lattices.isEmpty())
			assertTrue(fixture.service.pushedLatticePreviews.last().isEmpty(), "the preview is gone")
			assertNull(fixture.livePreview.latticeFormsByDeformer)
		}

	@Test
	fun keyingStoresTheShapeAndAScrubDiscardsAnother() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(3), active = 3))
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			clickIn(LEFT_AREA, tenUnitsRight)
			val held = assertNotNull(session.pendingDeformerForms.value.lattices[LATTICE_RIG_BODY])

			session.captureKeysOnTracks(listOf(KeyformTrackRef.Geometry(KeyformOwner.Deformer(LATTICE_RIG_BODY))), null, KeyformAim.Pose)

			assertTrue(session.pendingDeformerForms.value.lattices.isEmpty(), "the key consumed the shape")
			val grid = assertNotNull((session.model.value.deformers.first { deformer -> deformer.id == LATTICE_RIG_BODY } as Deformer.Warp).geometryGrid)
			assertEquals(listOf(-1f, 0.5f, 1f), grid.axes.single().keys.toList())
			assertEquals(50f, posedWorld(session, LATTICE_RIG_BODY)[6], 1e-3f, "the keyed lattice shows the shape at the pose")
			assertEquals(50f, held.controlPoints[6], 1e-3f, "the shape keyed is the one that was held")
			assertEquals(40f, assertNotNull(warpLatticeAt(session.model.value, mapOf(LATTICE_RIG_PARAMETER to 1f), LATTICE_RIG_BODY)).world[6], 1e-3f, "and the other keys are what they were")

			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginMeshOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			clickIn(LEFT_AREA, tenUnitsRight)
			assertEquals(1, session.pendingDeformerForms.value.lattices.size)

			LiveParamsAdapter(LiveParams(session.pose.value), session).preview(LATTICE_RIG_PARAMETER, 0.75f)

			assertTrue(session.pendingDeformerForms.value.lattices.isEmpty(), "a scrub discards it")
		}

	@Test
	fun altQPosesTheWarpUnderThePointer() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession())
			val session = fixture.session
			moveIn(LEFT_AREA, listOf(rigScreenOf(70f, -10f)))

			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_GUIDE)
			session.requestSwitchObjectUnderCursor(LEFT_AREA)
			waitForIdle()
			assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(LATTICE_RIG_GUIDE)), session.meshSelection.value.owners, "a drawn lattice under the pointer")

			fixture.service.deformerStackByArea[LEFT_AREA] = emptyList()
			fixture.service.stackByArea[LEFT_AREA] = listOf(PickCandidate(LATTICE_RIG_ART, 0f, 0f))
			session.requestSwitchObjectUnderCursor(LEFT_AREA)
			waitForIdle()
			assertEquals(listOf<ElementOwner>(ElementOwner.Deformer(LATTICE_RIG_GUIDE)), session.meshSelection.value.owners, "art no warp moves switches nothing")
		}

	/** Two drawn lattices under the pointer open the picker in the asking area, best first, and switch nothing yet. */
	@Test
	fun altQOverTwoLatticesAsksForThePicker() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession())
			val session = fixture.session
			val ownersBefore = session.meshSelection.value.owners
			moveIn(LEFT_AREA, listOf(rigScreenOf(70f, -10f)))

			fixture.service.deformerStackByArea[LEFT_AREA] = listOf(LATTICE_RIG_GUIDE, LATTICE_RIG_HEAD)
			session.requestSwitchObjectUnderCursor(LEFT_AREA)
			waitForIdle()

			val (areaId, _, candidates) = fixture.overlapRequests.single()
			assertEquals(LEFT_AREA, areaId)
			assertEquals(listOf(SelectionTarget.Deformer(LATTICE_RIG_GUIDE), SelectionTarget.Deformer(LATTICE_RIG_HEAD)), candidates.map { candidate -> candidate.target })
			assertEquals(ownersBefore, session.meshSelection.value.owners)
		}

	@Test
	fun theObjectOverlayStaysOutOfPoseMode() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession())
			val session = fixture.session
			val selectionBefore = session.selection.value

			clickIn(LEFT_AREA, rigScreenOf(-30f, 20f))

			assertEquals(selectionBefore, session.selection.value, "an empty click clears the points, never the object selection")
			assertEquals(listOf(body), session.meshSelection.value.owners)
		}

	/** In Pose mode a snap is a pose: the point lands on the cursor unkeyed, over what the lattice already holds. */
	@Test
	fun aSnapPosesThePointsAndKeepsWhatTheLatticeHolds() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(poseSession(points = setOf(3), active = 3))
			val session = fixture.session
			val modelBefore = session.model.value
			session.setCursor2d(30f, -30f)

			session.requestSnap(SnapKind.SelectionToCursor, LEFT_AREA)
			waitForIdle()

			assertSame(modelBefore, session.model.value, "a posed snap writes no key")
			assertEquals("change.pose.move", session.historyView.value.steps.last().labelKey)
			assertEquals(30f, posedWorld(session, LATTICE_RIG_BODY)[6], 1e-3f, "the point is held on the cursor")
			assertEquals(-30f, posedWorld(session, LATTICE_RIG_BODY)[7], 1e-3f)

			session.selectLatticePoints(body, setOf(0), 0)
			session.setCursor2d(-5f, 5f)
			session.requestSnap(SnapKind.SelectionToCursor, LEFT_AREA)
			waitForIdle()

			assertSame(modelBefore, session.model.value)
			assertEquals(-5f, posedWorld(session, LATTICE_RIG_BODY)[0], 1e-3f, "a second snap poses another point")
			assertEquals(30f, posedWorld(session, LATTICE_RIG_BODY)[6], 1e-3f, "and the first keeps the pose it was given")
		}
}