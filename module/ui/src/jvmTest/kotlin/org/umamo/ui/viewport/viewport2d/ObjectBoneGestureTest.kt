package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TransformAxisConstraint
import org.umamo.edit.TransformPivotMode
import org.umamo.edit.structure.duplicateSelectedObjects
import org.umamo.edit.transform.MeshBounds
import org.umamo.edit.transform.TransformParameterKeys
import org.umamo.edit.transform.TransformRowSpace
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.edit.transform.meshBounds
import org.umamo.edit.transform.transformGestureParametersOf
import org.umamo.edit.withParameter
import org.umamo.render.eval.BonePose
import org.umamo.render.eval.bonePoseAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.clickIn
import org.umamo.ui.viewport.gizmo.moveIn
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pins G / R / S over whole bones in Object mode, driven through the real Object overlay: a bone drag shows through
 * the renderer's pivot preview and pushes no model; the confirm lands one "Move Objects" step in the document, every
 * key moved, with the art and the bone on it following; a turn lands on the base angle and a scale on every key; a
 * Scale locked to an axis keeps the bone, and the art and the warp selected beside it, in proportion; a selected child
 * moves once, with its bone; art and a bone move in one step; a gesture that ends where it began records nothing; and
 * the strip and a cancel behave as they do for a warp.
 *
 * The rig's bone chain: a root bone of length 20 with its head on the world origin, pointing up, a bone of length 10
 * on its tail, and a quad of art under the root bone.
 */
@OptIn(ExperimentalTestApi::class)
class ObjectBoneGestureTest {
	private val turn = SelectionTarget.Deformer(LATTICE_RIG_TURN)
	private val tip = SelectionTarget.Deformer(LATTICE_RIG_TIP)
	private val secondId = DeformerId("second")
	private val second = SelectionTarget.Deformer(secondId)

	/** Where the pointer rests before a gesture latches: the gesture measures from here. */
	private val gestureStart = LATTICE_RIG_GESTURE_START

	/** Forty pixels right of [gestureStart]: ten world units at the rig's zoom. */
	private val tenUnitsRight = LATTICE_RIG_TEN_UNITS_RIGHT

	/**
	 * A session over the lattice rig's bone chain ([latticeRigModelWithBoneChain]) in Object mode, the given targets
	 * selected, the last active.
	 *
	 * @param List<SelectionTarget> selected The targets to select.
	 * @return EditorSession The session.
	 */
	private fun boneRigSession(selected: List<SelectionTarget>): EditorSession {
		val session = EditorSession(latticeRigModelWithBoneChain())
		session.setSelection(Selection(selected.toSet(), selected.lastOrNull()))
		assertEquals(EditorMode.Object, session.mode.value)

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

	/**
	 * A session like [boneRigSession] with a second root bone, forty units right of the first and under no other: two
	 * bones neither of which follows the other.
	 *
	 * @param List<SelectionTarget> selected The targets to select.
	 * @return EditorSession The session.
	 */
	private fun twoRootBonesSession(selected: List<SelectionTarget>): EditorSession {
		val rig = latticeRigModelWithBoneChain()
		val first = rig.deformerById.getValue(LATTICE_RIG_TURN) as Deformer.Rotation
		val firstGrid = assertNotNull(first.geometryGrid)
		val second = first.copy(id = secondId, name = "second", geometryGrid = KeyformGrid(firstGrid.axes, firstGrid.cells.map { cell -> KeyformCell(cell.coordinate, RotationPivotForm(40f, 0f, 0f, 1f)) }))
		val session = EditorSession(rig.copy(deformers = rig.deformers + second))
		session.setSelection(Selection(selected.toSet(), selected.lastOrNull()))

		return session
	}

	private fun bone(session: EditorSession, boneId: DeformerId): Deformer.Rotation = session.model.value.deformerById.getValue(boneId) as Deformer.Rotation

	private fun keyed(session: EditorSession, boneId: DeformerId): List<RotationPivotForm> = assertNotNull(bone(session, boneId).geometryGrid).cells.map { cell -> cell.form }

	private fun atRest(session: EditorSession, boneId: DeformerId): BonePose = assertNotNull(bonePoseAt(session.model.value, emptyMap(), boneId), "$boneId is drawn at rest")

	private fun heldArtAtRest(session: EditorSession): FloatArray = captureDrawableWorlds(session.model.value, emptyMap(), listOf(LATTICE_RIG_HELD_ART)).single().world

	private fun artAtRest(session: EditorSession): FloatArray = captureDrawableWorlds(session.model.value, emptyMap(), listOf(LATTICE_RIG_ART)).single().world

	@Test
	fun aBoneDragPreviewsItsPivotAndLandsInEveryKeyWithItsArt() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(turn)))
			val session = fixture.session
			val artBefore = heldArtAtRest(session)
			val tipBefore = atRest(session, LATTICE_RIG_TIP)
			val stepsBefore = session.historyView.value.steps.size
			val pushesBefore = fixture.service.pushedModels.size

			dragTenUnitsRight(session, MeshOperatorKind.Grab)

			assertEquals(pushesBefore, fixture.service.pushedModels.size, "a bone drag pushes no model")
			val preview = assertNotNull(fixture.service.pushedPosePreviews.lastOrNull()?.pivots?.get(LATTICE_RIG_TURN), "it previews the pivot")
			assertEquals(10f, preview.originX, 1e-3f, "ten units right, in the bone's parent space")
			assertEquals(0f, preview.angle, 1e-3f, "a grab turns nothing")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertNull(session.activeObjectOperator.value, "the confirm cleared the operator")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
			assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)
			assertTrue(session.pendingDeformerForms.value.isEmpty, "the move is in the document, not held as a pose")
			assertEquals(listOf(10f, 10f), keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.originX }, "every key moved")
			assertEquals(artBefore[0] + 10f, heldArtAtRest(session)[0], 1e-3f, "the art under the bone followed")
			assertEquals(tipBefore.headWorldX + 10f, atRest(session, LATTICE_RIG_TIP).headWorldX, 1e-3f, "and so did the bone on its tail")
			assertSame(session.model.value, fixture.service.pushedModels.last(), "the teardown resynced the renderer")
			assertTrue(fixture.service.pushedPosePreviews.last().isEmpty, "and then cleared the preview")

			// The strip's Move X reruns the move from the step's base and amends it.
			val record = assertNotNull(session.adjustableOperation.value)
			assertEquals(LEFT_AREA, record.areaId)
			val row = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.MOVE_X } as OperatorParameter.FloatParameter
			session.adjustLastOperation(record.parameters.withParameter(TransformParameterKeys.MOVE_X, row.copy(value = 4f)), adjustedKey = TransformParameterKeys.MOVE_X)
			assertEquals(listOf(4f, 4f), keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.originX }, "the rerun lands four units right instead")
			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "amending the same step")

			session.undo()
			assertEquals(listOf(0f, 0f), keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.originX }, "undo puts the bone back")
		}

	/**
	 * Shift+D's duplicate, then its Grab: the copy alone is pulled away, and the original, the bone on its tail, and the
	 * art under it stay where they rest.
	 */
	@Test
	fun aDuplicatedBoneIsGrabbedAwayFromItsOriginal() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(turn)))
			val session = fixture.session
			val headBefore = atRest(session, LATTICE_RIG_TURN).headWorldX
			val tipBefore = atRest(session, LATTICE_RIG_TIP).headWorldX
			val artBefore = heldArtAtRest(session)
			val copyId = DeformerId("${LATTICE_RIG_TURN.raw}_001")

			assertEquals(listOf<SelectionTarget>(SelectionTarget.Deformer(copyId)), session.duplicateSelectedObjects())
			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals(headBefore + 10f, atRest(session, copyId).headWorldX, 1e-3f, "the copy moved")
			assertEquals(headBefore, atRest(session, LATTICE_RIG_TURN).headWorldX, 1e-3f, "the original stayed")
			assertEquals(tipBefore, atRest(session, LATTICE_RIG_TIP).headWorldX, 1e-3f, "with the bone on its tail")
			assertEquals(artBefore[0], heldArtAtRest(session)[0], 1e-3f, "and the art under it")
			assertEquals(listOf("change.object.duplicate", "change.object.move"), session.historyView.value.steps.takeLast(2).map { step -> step.labelKey }, "a duplicate, then its move")
		}

	@Test
	fun aRotateLandsOnTheBaseAngleAndTurnsTheBoneAboutItsHead() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(turn)))
			val session = fixture.session
			val before = atRest(session, LATTICE_RIG_TURN)

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)

			val preview = assertNotNull(fixture.service.pushedPosePreviews.lastOrNull())
			val previewBaseAngle = assertNotNull(preview.baseAngles[LATTICE_RIG_TURN], "the preview carries the bone's base angle beside its pivot")
			assertNotEquals(0f, previewBaseAngle, "turned by the drag")
			assertEquals(0f, assertNotNull(preview.pivots[LATTICE_RIG_TURN]).angle, "while the pivot keeps the keyed angle")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals("change.object.rotate", session.historyView.value.steps.last().labelKey)
			assertEquals(previewBaseAngle, bone(session, LATTICE_RIG_TURN).baseAngle, 1e-3f, "the confirm lands what the preview showed")

			// Set the strip's Angle to a turn worth seeing, and hold the bone to what that turn does to its tail.
			val record = assertNotNull(session.adjustableOperation.value)
			val row = record.parameters.first { parameter -> parameter.key == TransformParameterKeys.ANGLE } as OperatorParameter.FloatParameter
			val adjusted = record.parameters.withParameter(TransformParameterKeys.ANGLE, row.copy(value = 30f))
			session.adjustLastOperation(adjusted, adjustedKey = TransformParameterKeys.ANGLE)
			val radians = transformGestureParametersOf(MeshOperatorKind.Rotate, TransformRowSpace.World, adjusted).rotationRadians
			val after = atRest(session, LATTICE_RIG_TURN)
			val offsetX = before.tailWorldX - before.headWorldX
			val offsetZ = before.tailWorldZ - before.headWorldZ

			assertNotEquals(0f, radians, "the row turns the bone")
			assertEquals(30f, abs(bone(session, LATTICE_RIG_TURN).baseAngle), 1e-3f, "the base angle moves by the turn")
			assertEquals(listOf(0f, 0f), keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.angle }, "and no key's angle is rewritten")
			assertEquals(before.headWorldX, after.headWorldX, 1e-3f, "the head stays")
			assertEquals(before.headWorldZ, after.headWorldZ, 1e-3f)
			assertEquals(before.headWorldX + offsetX * cos(radians) - offsetZ * sin(radians), after.tailWorldX, 1e-2f, "the tail swings by the turn")
			assertEquals(before.headWorldZ + offsetX * sin(radians) + offsetZ * cos(radians), after.tailWorldZ, 1e-2f)
		}

	@Test
	fun aScaleMultipliesEveryKey() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(turn)))
			val session = fixture.session

			dragTenUnitsRight(session, MeshOperatorKind.Scale)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals("change.object.scale", session.historyView.value.steps.last().labelKey)
			val scales = keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.scale }
			assertNotEquals(1f, scales[0], "the drag scaled it")
			assertEquals(scales[0], scales[1], "every key alike")
			assertEquals(listOf(0f, 0f), keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.originX }, "about its own head")
			assertEquals(0f, bone(session, LATTICE_RIG_TURN).baseAngle)
		}

	/**
	 * A Scale about the 2D cursor, locked to an axis, over a bone with art and a warp selected beside it: everything
	 * scales by the gesture's one factor and keeps its proportions, each item going out from the cursor along the locked
	 * axis alone.  The strip shows that factor as the locked axis's row alone, and its rerun does the same.
	 */
	@Test
	fun aScaleLockedToAnAxisKeepsTheBoneAndWhatIsSelectedBesideItInProportion() =
		runComposeUiTest {
			val art = SelectionTarget.Drawable(LATTICE_RIG_ART)
			val guide = SelectionTarget.Deformer(LATTICE_RIG_GUIDE)
			val fixture = mountGizmoOverlays(boneRigSession(listOf(art, guide, turn)))
			val session = fixture.session
			// Off both axes of every item, so an unlocked Scale would move each along both.
			val pivot = -10f to 10f
			session.setPivotMode(TransformPivotMode.Cursor)
			session.setCursor2d(pivot.first, pivot.second)
			val artBefore = meshBounds(artAtRest(session))
			val guideBefore = meshBounds(latticeRigRestWorld(session, LATTICE_RIG_GUIDE))
			val headBefore = atRest(session, LATTICE_RIG_TURN).let { bone -> MeshBounds(bone.headWorldX, bone.headWorldZ, 0f, 0f) }
			assertEquals(20f, artBefore.width, 1e-3f, "precondition: the art is a square of 20")
			assertEquals(20f, guideBefore.height, 1e-3f, "precondition: and so is the warp")

			for ((axis, rowKey) in listOf(TransformAxisConstraint.AxisX to TransformParameterKeys.SCALE_X, TransformAxisConstraint.AxisZ to TransformParameterKeys.SCALE_Z)) {
				moveIn(LEFT_AREA, listOf(gestureStart))
				session.beginObjectOperator(MeshOperatorKind.Scale, LEFT_AREA)
				waitForIdle()
				session.toggleAxisConstraint(axis)
				assertEquals(axis, session.axisConstraint.value, "a Scale that moves a bone takes the lock")
				moveIn(LEFT_AREA, listOf(tenUnitsRight))
				clickIn(LEFT_AREA, tenUnitsRight)

				assertEquals("change.object.scale", session.historyView.value.steps.last().labelKey)
				val record = assertNotNull(session.adjustableOperation.value)
				val row = record.parameters.single() as OperatorParameter.FloatParameter
				assertEquals(rowKey, row.key, "the strip shows the locked axis's factor alone")
				assertNotEquals(1f, row.value, "the drag scaled it")

				for (factor in listOf(row.value, 2f)) {
					// The second pass is the strip's one row scaling everything again from where the gesture found it.
					session.adjustLastOperation(record.parameters.withParameter(rowKey, row.copy(value = factor)), adjustedKey = rowKey)
					val label = "$axis by $factor"

					assertEquals(listOf(factor, factor), keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.scale }, "$label: every key of the bone")
					assertScaledOutFrom(pivot, axis, factor, headBefore, atRest(session, LATTICE_RIG_TURN).let { bone -> MeshBounds(bone.headWorldX, bone.headWorldZ, 0f, 0f) }, "$label: the bone's head")
					assertScaledOutFrom(pivot, axis, factor, artBefore, meshBounds(artAtRest(session)), "$label: the art")
					assertScaledOutFrom(pivot, axis, factor, guideBefore, meshBounds(latticeRigRestWorld(session, LATTICE_RIG_GUIDE)), "$label: the warp")
				}

				session.undo()
				assertEquals(artBefore.width, meshBounds(artAtRest(session)).width, 1e-3f, "undo puts the art back")
			}
		}

	/**
	 * Asserts an item went from [before] to [after] as a Scale by one number locked to [axis] takes it: [factor] times
	 * as wide and as tall, its center out from [pivot] by that factor along the axis and where it was across it.
	 *
	 * @param Pair<Float, Float>      pivot  The pivot's world x and z.
	 * @param TransformAxisConstraint axis   The locked axis.
	 * @param Float                   factor The Scale's factor.
	 * @param MeshBounds              before The item's world bounds before.
	 * @param MeshBounds              after  Its world bounds after.
	 * @param String                  label  What is being checked.
	 */
	private fun assertScaledOutFrom(
		pivot: Pair<Float, Float>,
		axis: TransformAxisConstraint,
		factor: Float,
		before: MeshBounds,
		after: MeshBounds,
		label: String,
	) {
		val centerX = if (axis == TransformAxisConstraint.AxisX) pivot.first + (before.centerX - pivot.first) * factor else before.centerX
		val centerZ = if (axis == TransformAxisConstraint.AxisZ) pivot.second + (before.centerY - pivot.second) * factor else before.centerY

		assertEquals(centerX, after.centerX, 1e-2f, "$label: the center's x")
		assertEquals(centerZ, after.centerY, 1e-2f, "$label: the center's z")
		assertEquals(before.width * factor, after.width, 1e-2f, "$label: the width")
		assertEquals(before.height * factor, after.height, 1e-2f, "$label: the height")
	}

	@Test
	fun aBoneOnASelectedBoneMovesOnceAndArtMovesBesideThem() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART), SelectionTarget.Drawable(LATTICE_RIG_HELD_ART), tip, turn)))
			val session = fixture.session
			val tipBefore = bone(session, LATTICE_RIG_TIP)
			val heldBefore = session.model.value.drawables.single { drawable -> drawable.id == LATTICE_RIG_HELD_ART }
			val stepsBefore = session.historyView.value.steps.size
			val pushesBefore = fixture.service.pushedModels.size

			dragTenUnitsRight(session, MeshOperatorKind.Grab)

			assertTrue(fixture.service.pushedModels.size > pushesBefore, "the art at the root previews through its positions")
			assertEquals(setOf(LATTICE_RIG_TURN), fixture.service.pushedPosePreviews.last().pivots.keys, "and the outer bone alone through its pivot")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step for all of it")
			assertEquals("change.object.move", session.historyView.value.steps.last().labelKey)
			assertEquals(10f, session.model.value.drawables.single { drawable -> drawable.id == LATTICE_RIG_ART }.mesh!!.positions[0], 1e-3f, "the art at the root moved")
			assertEquals(listOf(10f, 10f), keyed(session, LATTICE_RIG_TURN).map { pivot -> pivot.originX }, "and so did the outer bone")
			assertSame(tipBefore, bone(session, LATTICE_RIG_TIP), "the bone on its tail follows it, not moved a second time")
			assertSame(heldBefore.mesh, session.model.value.drawables.single { drawable -> drawable.id == LATTICE_RIG_HELD_ART }.mesh, "and neither is the art under it")
		}

	/** A Grab locked to X and dragged along Z alone goes nowhere: it rewrites no key and records no step. */
	@Test
	fun aGestureThatEndsWhereItBeganRecordsNothing() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(turn)))
			val session = fixture.session
			val before = session.model.value
			val stepsBefore = session.historyView.value.steps.size
			val straightDown = Offset(gestureStart.x, gestureStart.y + 40f)

			moveIn(LEFT_AREA, listOf(gestureStart))
			session.beginObjectOperator(MeshOperatorKind.Grab, LEFT_AREA)
			waitForIdle()
			session.toggleAxisConstraint(TransformAxisConstraint.AxisX)
			moveIn(LEFT_AREA, listOf(straightDown))
			clickIn(LEFT_AREA, straightDown)

			assertNull(session.activeObjectOperator.value, "the confirm cleared the operator")
			assertSame(before, session.model.value, "nothing moved, so the document is as it was")
			assertEquals(stepsBefore, session.historyView.value.steps.size)
			assertNull(session.adjustableOperation.value, "with no step for the strip to rerun")
		}

	@Test
	fun aRightClickCancelsAndClearsThePreview() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(turn)))
			val session = fixture.session
			val before = session.model.value
			val stepsBefore = session.historyView.value.steps.size

			dragTenUnitsRight(session, MeshOperatorKind.Grab)
			assertTrue(fixture.service.pushedPosePreviews.last().pivots.isNotEmpty())
			clickIn(LEFT_AREA, tenUnitsRight, MouseButton.Secondary)

			assertNull(session.activeObjectOperator.value)
			assertSame(before, session.model.value, "nothing committed")
			assertEquals(stepsBefore, session.historyView.value.steps.size)
			assertTrue(fixture.service.pushedPosePreviews.last().isEmpty, "the preview is gone")
		}

	@Test
	fun twoBonesSwingAboutTheMiddleOfTheirHeads() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(twoRootBonesSession(listOf(turn, second)))
			val session = fixture.session

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)

			val first = atRest(session, LATTICE_RIG_TURN)
			val other = atRest(session, secondId)
			assertNotEquals(0f, bone(session, LATTICE_RIG_TURN).baseAngle, "the drag turned them")
			assertEquals(bone(session, LATTICE_RIG_TURN).baseAngle, bone(session, secondId).baseAngle, 1e-3f, "by the same angle")
			assertEquals(20f, (first.headWorldX + other.headWorldX) / 2f, 1e-3f, "the middle of their heads stays where it was")
			assertEquals(0f, (first.headWorldZ + other.headWorldZ) / 2f, 1e-3f)
			assertNotEquals(0f, first.headWorldZ, "and each head swings round it")
		}

	@Test
	fun aboutIndividualOriginsEachBoneTurnsAboutItsOwnHead() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(twoRootBonesSession(listOf(turn, second)))
			val session = fixture.session
			session.setPivotMode(TransformPivotMode.IndividualOrigins)

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertNotEquals(0f, bone(session, LATTICE_RIG_TURN).baseAngle, "the drag turned them")
			assertEquals(bone(session, LATTICE_RIG_TURN).baseAngle, bone(session, secondId).baseAngle, 1e-3f, "by the same angle")
			assertEquals(0f, atRest(session, LATTICE_RIG_TURN).headWorldX, 1e-3f, "and neither head moved")
			assertEquals(40f, atRest(session, secondId).headWorldX, 1e-3f)
			assertEquals(0f, atRest(session, secondId).headWorldZ, 1e-3f)
		}

	@Test
	fun aSelectedChainCurlsAboutIndividualOrigins() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(tip, turn)))
			val session = fixture.session
			session.setPivotMode(TransformPivotMode.IndividualOrigins)
			val stepsBefore = session.historyView.value.steps.size

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)

			assertEquals(setOf(LATTICE_RIG_TURN, LATTICE_RIG_TIP), fixture.service.pushedPosePreviews.last().pivots.keys, "both bones preview their own turn")

			clickIn(LEFT_AREA, tenUnitsRight)

			assertEquals(stepsBefore + 1, session.historyView.value.steps.size, "one undo step")
			assertNotEquals(0f, bone(session, LATTICE_RIG_TURN).baseAngle, "the outer bone turned about its head")
			assertEquals(bone(session, LATTICE_RIG_TURN).baseAngle, bone(session, LATTICE_RIG_TIP).baseAngle, 1e-3f, "and the bone on its tail turned as far again about its own")
			assertEquals(listOf(-20f, -20f), keyed(session, LATTICE_RIG_TIP).map { pivot -> pivot.originY }, "staying on the tail")
			assertEquals(listOf(0f, 0f), keyed(session, LATTICE_RIG_TIP).map { pivot -> pivot.originX })
		}

	@Test
	fun theActiveBonesHeadIsThePivotEvenWhenItFollowsASelectedBone() =
		runComposeUiTest {
			val fixture = mountGizmoOverlays(boneRigSession(listOf(turn, tip)))
			val session = fixture.session
			session.setPivotMode(TransformPivotMode.ActiveElement)
			val tipBefore = atRest(session, LATTICE_RIG_TIP)

			dragTenUnitsRight(session, MeshOperatorKind.Rotate)
			clickIn(LEFT_AREA, tenUnitsRight)

			assertNotEquals(0f, bone(session, LATTICE_RIG_TURN).baseAngle, "the outer bone turned")
			assertEquals(tipBefore.headWorldX, atRest(session, LATTICE_RIG_TIP).headWorldX, 1e-3f, "about the active bone's head, which stays where it was")
			assertEquals(tipBefore.headWorldZ, atRest(session, LATTICE_RIG_TIP).headWorldZ, 1e-3f)
			assertNotEquals(0f, atRest(session, LATTICE_RIG_TURN).headWorldX, "so the outer bone's head swings round it")
		}
}