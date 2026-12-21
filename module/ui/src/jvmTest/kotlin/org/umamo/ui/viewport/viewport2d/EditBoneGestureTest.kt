package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.ActiveMeshElement
import org.umamo.edit.BONE_HEAD_VERTEX
import org.umamo.edit.BONE_TAIL_VERTEX
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.mesh.duplicateSelectedElements
import org.umamo.edit.mesh.extrudeBones
import org.umamo.edit.selectAllMeshElements
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.withParameter
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.keyform.withPivotsShifted
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.assertArrayNear
import org.umamo.ui.transform.MedianCoordinate
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.coveredMedianMove
import org.umamo.ui.transform.moveCoveredMedianAdjustable
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins Edit mode over a bone, driven through the real element overlay: a click takes its head or its tail and a click
 * on its kite takes both; a drag moves the cage alone, with no model push, and lands as one "Move Bone Points" step
 * with the art and the bone under it where they were; a tail scaled about its head is the length alone, and both
 * points turned about it are the base angle; the box, Select All, the snaps, and a typed median reach the two points
 * as they reach a lattice's; a cancel or leaving the mode drops the drag; an extrude pulls a new bone out of the
 * tail and leaves none when it is not pulled; and a duplicate of a whole bone is grabbed away whole.
 *
 * The rig's root bone rests with its head on world (10, -10) and its tail twenty above it on (10, 10); a bone of
 * length ten sits on its tail, and a quad of art hangs under it.
 */
@OptIn(ExperimentalTestApi::class)
class EditBoneGestureTest {
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val owner: ElementOwner = ElementOwner.Bone(LATTICE_RIG_TURN)
	private val head: MeshElement = MeshElement.Vertex(BONE_HEAD_VERTEX)
	private val tail: MeshElement = MeshElement.Vertex(BONE_TAIL_VERTEX)

	/** Where the bone's head, its tail, and the middle of its kite are on the rig's screen. */
	private val headPoint = rigScreenOf(10f, -10f)
	private val tailPoint = rigScreenOf(10f, 10f)
	private val bodyPoint = rigScreenOf(10f, 0f)

	/** Where the pointer rests before a gesture latches, and forty pixels right of it: ten world units. */
	private val gestureStart = Offset(260f, 200f)
	private val tenUnitsRight = Offset(300f, 200f)

	private val tolerance = 2e-3f

	/**
	 * A session over the lattice rig's bone chain, its root bone moved to rest on world (10, -10), after Tab on that
	 * bone, with [elements] of it selected, the last active.
	 *
	 * @param List<MeshElement> elements The points to select.
	 * @return EditorSession The session, in Edit mode over the bone.
	 */
	private fun boneEditSession(elements: List<MeshElement> = emptyList()): EditorSession {
		val rig = latticeRigModelWithBoneChain()
		val session = EditorSession(rig.copy(deformers = rig.deformers.map { deformer -> if (deformer.id == LATTICE_RIG_TURN) (deformer as Deformer.Rotation).withPivotsShifted(10f, 10f) else deformer }))
		session.setSelection(Selection(setOf(turn), turn))
		session.setMode(EditorMode.Edit)
		assertEquals(EditorMode.Edit, session.mode.value)
		assertTrue(session.meshSelection.value.editsBones, "Tab on a bone edits its points")

		if (elements.isNotEmpty()) {
			session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to elements.toSet()), activeElement = ActiveMeshElement(owner, elements.last())))
		}

		return session
	}

	/**
	 * Latches [kind] in the left area and drags it ten world units right, through a point on the way: a Rotate
	 * measures its angle from one pointer sample to the next, so it needs two.
	 *
	 * @param EditorSession    session The session.
	 * @param MeshOperatorKind kind    The operator.
	 */
	private fun ComposeUiTest.dragTenUnitsRight(session: EditorSession, kind: MeshOperatorKind) {
		moveIn(LEFT_AREA, listOf(gestureStart))
		session.beginMeshOperator(kind, LEFT_AREA)
		waitForIdle()
		moveIn(LEFT_AREA, listOf(Offset((gestureStart.x + tenUnitsRight.x) / 2f, gestureStart.y), tenUnitsRight))
	}

	private fun bone(session: EditorSession, boneId: DeformerId = LATTICE_RIG_TURN): Deformer.Rotation = session.model.value.deformerById.getValue(boneId) as Deformer.Rotation

	private fun keyed(session: EditorSession): List<RotationPivotForm> = assertNotNull(bone(session).geometryGrid).cells.map { cell -> cell.form }

	/**
	 * A bone's head, then tail, in world space at rest.
	 *
	 * @param EditorSession session The session.
	 * @param DeformerId    boneId  The bone.
	 * @return FloatArray The head's x and z, then the tail's.
	 */
	private fun atRest(session: EditorSession, boneId: DeformerId = LATTICE_RIG_TURN): FloatArray {
		val pose = assertNotNull(bonePoseAt(session.model.value, emptyMap(), boneId), "$boneId is drawn at rest")

		return floatArrayOf(pose.headWorldX, pose.headWorldZ, pose.tailWorldX, pose.tailWorldZ)
	}

	private fun heldArtAtRest(session: EditorSession): FloatArray = captureDrawableWorlds(session.model.value, emptyMap(), listOf(LATTICE_RIG_HELD_ART)).single().world

	private fun selected(session: EditorSession): Set<MeshElement> = session.meshSelection.value.elementsOf(owner)

	@Test
	fun aClickTakesAPointAndAClickOnTheKiteTakesBoth() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession())
			val session = fixture.session

			clickIn(LEFT_AREA, tailPoint)
			assertEquals(setOf(tail), selected(session), "the tail")

			clickIn(LEFT_AREA, headPoint)
			assertEquals(setOf(head), selected(session), "the head")

			clickIn(LEFT_AREA, bodyPoint)
			assertEquals(setOf(head, tail), selected(session), "the kite between them takes the whole bone")
			assertEquals(tail, session.meshSelection.value.activeElement?.element, "with its tail active")

			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, bodyPoint) }
			assertTrue(selected(session).isEmpty(), "a Shift-click on the kite of a whole selected bone deselects it")

			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, headPoint) }
			withKeyHeld(LEFT_AREA, Key.ShiftLeft) { clickIn(LEFT_AREA, bodyPoint) }
			assertEquals(setOf(head, tail), selected(session), "and on a half selected one takes the rest")

			clickIn(LEFT_AREA, Offset(60f, 250f))
			assertTrue(selected(session).isEmpty(), "a click on nothing clears")
		}

	@Test
	fun theBoxAndSelectAllReachBothPoints() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession())
			val session = fixture.session

			dragIn(LEFT_AREA, Offset(tailPoint.x - 15f, tailPoint.y - 15f), listOf(Offset(tailPoint.x + 15f, tailPoint.y + 15f)))
			assertEquals(setOf(tail), selected(session), "a box round the tail")

			session.selectAllMeshElements()
			assertEquals(setOf(head, tail), selected(session), "Select All")
		}

	@Test
	fun aGrabOfTheTailMovesTheCageAloneAndLandsWithTheArtInPlace() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			val artBefore = heldArtAtRest(session)
			val tipBefore = atRest(session, LATTICE_RIG_TIP)
			val stepsBefore = session.historyView.value.steps.size
			val pushesBefore = fixture.service.pushedModels.size

			dragTenUnitsRight(session, MeshOperatorKind.Grab)

			assertEquals(pushesBefore, fixture.service.pushedModels.size, "a bone drag pushes no model: the art stays put")
			assertArrayNear(floatArrayOf(10f, -10f, 20f, 10f), assertNotNull(fixture.livePreview.boneWorldByDeformer?.get(LATTICE_RIG_TURN), "the cage follows the drag"), tolerance, "the tail ten units right")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertNull(session.activeMeshOperator.value, "the confirm cleared the operator")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
			assertEquals("change.bone.move", session.historyView.value.steps.last().labelKey)
			assertArrayNear(floatArrayOf(10f, -10f, 20f, 10f), atRest(session), tolerance, "the bone rests from its head to the dragged tail")
			assertArrayNear(artBefore, heldArtAtRest(session), tolerance, "the art under it rests where it rested")
			assertArrayNear(tipBefore, atRest(session, LATTICE_RIG_TIP), tolerance, "and so does the bone on it")
			assertNull(fixture.livePreview.boneWorldByDeformer, "the drag's cage is gone")

			// The strip's Move X reruns the move from the step's base and amends it.
			val record = assertNotNull(session.adjustableOperation.value)
			val row = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.MOVE_X } as OperatorParameter.FloatParameter
			session.adjustLastOperation(record.parameters.withParameter(TransformParameterKeys.MOVE_X, row.copy(value = 4f)), adjustedKey = TransformParameterKeys.MOVE_X)
			assertArrayNear(floatArrayOf(10f, -10f, 14f, 10f), atRest(session), tolerance, "the rerun lands the tail four units right instead")
			assertArrayNear(artBefore, heldArtAtRest(session), tolerance, "with the art still in place")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "amending the same step")
			assertTrue(record.parameters.none { parameter -> parameter.key == TransformParameterKeys.PROPORTIONAL }, "a bone's points take no proportional halo")

			session.undo()
			assertArrayNear(floatArrayOf(10f, -10f, 10f, 10f), atRest(session), tolerance, "undo puts the tail back")
		}

	/** Individual Origins pivots a bone's points on its head, so a Scale of the tail is the bone's length. */
	@Test
	fun aScaleOfTheTailAboutItsHeadIsTheLengthAlone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			session.setPivotMode(TransformPivotMode.IndividualOrigins)
			val tipBefore = bone(session, LATTICE_RIG_TIP)

			dragTenUnitsRight(session, MeshOperatorKind.Scale)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals("change.bone.scale", session.historyView.value.steps.last().labelKey)
			assertNotEquals(20f, bone(session).length, "the drag changed the length")
			assertEquals(0f, bone(session).baseAngle, "and turned nothing")
			assertEquals(listOf(1f, 1f), keyed(session).map { pivot -> pivot.scale }, "and no key's scale")
			assertEquals(listOf(10f, 10f), keyed(session).map { pivot -> pivot.originX }, "with the head where it was")
			assertEquals(10f, atRest(session)[2], tolerance, "the tail still straight above the head")
			assertSame(tipBefore, bone(session, LATTICE_RIG_TIP), "a longer bone is the same space, so the bone on it is not rewritten")
		}

	@Test
	fun aRotateOfBothPointsAboutIndividualOriginsTurnsTheBoneAboutItsHead() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(head, tail)))
			val session = fixture.session
			session.setPivotMode(TransformPivotMode.IndividualOrigins)
			val artBefore = heldArtAtRest(session)

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals("change.bone.rotate", session.historyView.value.steps.last().labelKey)
			assertNotEquals(0f, bone(session).baseAngle, "the drag turned the bone")
			assertEquals(10f, atRest(session)[0], tolerance, "about its head, which stays")
			assertEquals(-10f, atRest(session)[1], tolerance)
			assertEquals(20f, bone(session).length, 1e-3f, "at the length it had")
			assertArrayNear(artBefore, heldArtAtRest(session), tolerance, "and the art under it rests where it rested")
		}

	@Test
	fun aSnapAndATypedMedianLandAsEditsOfTheRest() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			session.setCursor2d(30f, 5f)

			session.requestSnap(SnapKind.SelectionToCursor, LEFT_AREA)
			waitForIdle()

			assertArrayNear(floatArrayOf(10f, -10f, 30f, 5f), atRest(session), tolerance, "the tail is on the cursor")
			assertEquals("change.bone.move", session.historyView.value.steps.last().labelKey)

			val owners = editOwnerGeometries(session.model.value, session.meshSelection.value.owners)
			val move =
				assertNotNull(coveredMedianMove(session.meshSelection.value, owners.map { geometry -> geometry.worldGeometry }, owners.associate { geometry -> geometry.owner to geometry.topology }))
			session.moveCoveredMedianAdjustable(move, MedianCoordinate.X, 18f, LEFT_AREA)

			assertEquals(18f, atRest(session)[2], tolerance, "the typed median lands the tail")
			assertEquals("change.bone.move", session.historyView.value.steps.last().labelKey)
		}

	@Test
	fun aRightClickCancelsAndPutsTheCageBack() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			val before = session.model.value
			val stepsBefore = session.historyView.value.steps.size

			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			assertNotNull(fixture.livePreview.boneWorldByDeformer)
			clickIn(LEFT_AREA, tenUnitsRight, MouseButton.Secondary)

			assertNull(session.activeMeshOperator.value)
			assertSame(before, session.model.value, "nothing committed")
			assertEquals(stepsBefore, session.historyView.value.steps.size)
			assertNull(fixture.livePreview.boneWorldByDeformer, "the cage is back on the rest")
		}

	@Test
	fun leavingEditModeMidGestureDropsIt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			val before = session.model.value

			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			session.toggleEditMode()
			waitForIdle()

			assertNull(session.activeMeshOperator.value)
			assertSame(before, session.model.value, "an abandoned drag lands nothing")
			assertNull(fixture.livePreview.boneWorldByDeformer)
		}

	/**
	 * Extrudes from the session's selected points with the pointer resting on [gestureStart], as E does over the
	 * viewport: the Grab it latches measures from there.
	 *
	 * @param EditorSession session The session.
	 */
	private fun ComposeUiTest.extrudeAtRest(session: EditorSession) {
		moveIn(LEFT_AREA, listOf(gestureStart))
		assertTrue(session.extrudeBones(LEFT_AREA), "a selected point extrudes")
		waitForIdle()
	}

	/**
	 * E on the tail, a move, a click: a new bone from the joint to where the tail was pulled, as one step, which the
	 * strip adjusts and one undo takes back.
	 */
	@Test
	fun anExtrudeGrowsABoneFromTheTailToWhereItIsPulled() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			val artBefore = heldArtAtRest(session)
			val tipBefore = atRest(session, LATTICE_RIG_TIP)
			val stepsBefore = session.historyView.value.steps.size
			val bornId = DeformerId("${LATTICE_RIG_TURN.raw}_001")

			extrudeAtRest(session)
			moveIn(LEFT_AREA, listOf(Offset((gestureStart.x + tenUnitsRight.x) / 2f, gestureStart.y), tenUnitsRight))

			assertArrayNear(floatArrayOf(10f, 10f, 20f, 10f), assertNotNull(fixture.livePreview.boneWorldByDeformer?.get(bornId), "the new bone's cage follows the drag"), tolerance, "from the joint to the pointer's travel")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertNull(session.activeMeshOperator.value, "the confirm cleared the operator")
			assertEquals(listOf("change.bone.extrude"), session.historyView.value.steps.drop(stepsBefore).map { step -> step.labelKey }, "the extrude and its move are one step")
			assertEquals(LATTICE_RIG_TURN, bone(session, bornId).parent)
			assertEquals(10f, bone(session, bornId).length, tolerance, "as long as it was pulled")
			assertArrayNear(floatArrayOf(10f, 10f, 20f, 10f), atRest(session, bornId), tolerance, "it rests from the joint to where its tail was pulled")
			assertArrayNear(floatArrayOf(10f, -10f, 10f, 10f), atRest(session), tolerance, "the bone it came from is as it was")
			assertArrayNear(artBefore, heldArtAtRest(session), tolerance, "and so is the art")
			assertArrayNear(tipBefore, atRest(session, LATTICE_RIG_TIP), tolerance, "and the bone that was on the joint already")
			assertEquals(setOf(tail), session.meshSelection.value.elementsOf(ElementOwner.Bone(bornId)), "the new tail stays selected, for the next extrude")

			// The strip is the extrude's, and a rerun of it pulls the tail out of the bone as it was born.
			val record = assertNotNull(session.adjustableOperation.value, "the landed move registers on the strip")
			assertEquals(0f, (record.baseSnapshot.model.deformerById[bornId] as Deformer.Rotation).length, "from the bone as it was born")
			session.adjustLastOperation(record.parameters)
			assertEquals(listOf("change.bone.extrude"), session.historyView.value.steps.drop(stepsBefore).map { step -> step.labelKey }, "still the one step")
			assertArrayNear(floatArrayOf(10f, 10f, 20f, 10f), atRest(session, bornId), tolerance, "a rerun with the same numbers lands where the gesture did")

			session.undo()
			assertNull(session.model.value.deformerById[bornId], "one undo takes the bone back")
		}

	/** The new bone rests where its tail was pulled whatever its parent turns and scales it by. */
	@Test
	fun anExtrudeUnderATurnedAndScaledBoneRestsWhereItIsPulled() =
		runComposeUiTest {
			val rig = latticeRigModelWithBoneChain()
			val turned =
				rig.copy(
					deformers =
						rig.deformers.map { deformer ->
							val root = (deformer as? Deformer.Rotation)?.takeIf { bone -> bone.id == LATTICE_RIG_TURN } ?: return@map deformer
							val grid = assertNotNull(root.geometryGrid)
							root.withPivotsShifted(10f, 10f).copy(baseAngle = 35f, geometryGrid = KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, RotationPivotForm(cell.form.originX + 10f, cell.form.originY + 10f, cell.form.angle, 1.5f)) }))
						},
				)
			val session = EditorSession(turned)
			session.setSelection(Selection(setOf(turn), turn))
			session.setMode(EditorMode.Edit)
			session.setMeshSelection(session.meshSelection.value.copy(elementsByOwner = mapOf(owner to setOf(tail)), activeElement = ActiveMeshElement(owner, tail)))
			mountGizmoOverlays(session)
			val joint = atRest(session).let { points -> floatArrayOf(points[2], points[3]) }
			val bornId = DeformerId("${LATTICE_RIG_TURN.raw}_001")

			extrudeAtRest(session)
			moveIn(LEFT_AREA, listOf(Offset((gestureStart.x + tenUnitsRight.x) / 2f, gestureStart.y), tenUnitsRight))
			clickIn(LEFT_AREA, tenUnitsRight)

			assertArrayNear(floatArrayOf(joint[0], joint[1], joint[0] + 10f, joint[1]), atRest(session, bornId), tolerance, "from the turned bone's tail, ten units right on screen")
			assertEquals(10f / 1.5f, bone(session, bornId).length, tolerance, "its own length is the drawn one over the scale it inherits")
		}

	/** An extrude whose move records nothing leaves no bone and no step: cancelled, or confirmed where it began. */
	@Test
	fun anExtrudeThatIsNotPulledLeavesNoBone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			val before = session.model.value
			val selectionBefore = session.meshSelection.value
			val stepsBefore = session.historyView.value.steps.size

			extrudeAtRest(session)
			moveIn(LEFT_AREA, listOf(Offset((gestureStart.x + tenUnitsRight.x) / 2f, gestureStart.y), tenUnitsRight))
			clickIn(LEFT_AREA, tenUnitsRight, MouseButton.Secondary)

			assertNull(session.activeMeshOperator.value)
			assertSame(before, session.model.value, "a cancelled extrude leaves no bone")
			assertEquals(selectionBefore, session.meshSelection.value, "and the tail it came from selected")
			assertEquals(stepsBefore, session.historyView.value.steps.size, "with no step")
			assertTrue(!session.canRedo.value, "and nothing to redo")
			assertNull(fixture.livePreview.boneWorldByDeformer, "the drag's cage is gone")

			extrudeAtRest(session)
			clickIn(LEFT_AREA, gestureStart)

			assertNull(session.activeMeshOperator.value)
			assertSame(before, session.model.value, "an extrude confirmed where it began leaves none either")
			assertEquals(stepsBefore, session.historyView.value.steps.size)
			assertTrue(!session.canRedo.value)
		}

	/** A viewport that goes away mid-extrude abandons the move, which records nothing. */
	@Test
	fun anExtrudeWhoseViewportClosesLeavesNoBone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(tail)))
			val session = fixture.session
			val before = session.model.value
			val stepsBefore = session.historyView.value.steps.size

			extrudeAtRest(session)
			moveIn(LEFT_AREA, listOf(tenUnitsRight))
			fixture.mountedAreas.value = emptySet()
			waitForIdle()

			assertNull(session.activeMeshOperator.value)
			assertSame(before, session.model.value)
			assertEquals(stepsBefore, session.historyView.value.steps.size)
		}

	/** Shift+D's duplicate on a bone selected whole, then its Grab: the copy alone moves, both points together. */
	@Test
	fun aDuplicatedBoneIsGrabbedAwayWhole() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneEditSession(listOf(head, tail)))
			val session = fixture.session
			val artBefore = heldArtAtRest(session)
			val stepsBefore = session.historyView.value.steps.size
			val copyId = DeformerId("${LATTICE_RIG_TURN.raw}_001")

			assertTrue(session.duplicateSelectedElements(), "a bone selected whole is copied")
			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals(listOf("change.object.duplicate", "change.bone.move"), session.historyView.value.steps.drop(stepsBefore).map { step -> step.labelKey })
			assertArrayNear(floatArrayOf(20f, -10f, 20f, 10f), atRest(session, copyId), tolerance, "the copy rests ten units right, as long and as upright as its source")
			assertArrayNear(floatArrayOf(10f, -10f, 10f, 10f), atRest(session), tolerance, "the original stays")
			assertArrayNear(artBefore, heldArtAtRest(session), tolerance, "with the art under it")
			assertEquals(bone(session).length, bone(session, copyId).length, tolerance)
		}
}