package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.brush.BrushParameterKeys
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.withParameter
import org.umamo.render.eval.warpLatticeAt
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.scrollIn
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The operation strip after a Grab stroke: each row reruns the stroke as if it had been painted that way, over meshes,
 * lattices at rest, and posed lattices.
 *
 * Every case has two owners in reach of the press, the nearer one eight units away and the other twelve.
 */
@OptIn(ExperimentalTestApi::class)
class BrushStripTest {
	/** Large enough to reach both owners. */
	private val painted = BrushSettings(size = 100f, strength = 1f, falloff = ProportionalFalloff.Smooth)

	/** One kind of owner a stroke is made over. */
	private class Edited(val name: String, val press: Offset, val session: () -> EditorSession, val points: (EditorSession) -> List<Float>)

	private val everyKind =
		listOf(
			Edited(
				name = "meshes",
				press = rigScreenOf(28f, 0f),
				session = { gizmoEditSession(editing = listOf(RIG_QUAD, RIG_OTHER)) },
				points = { session -> rigPositionsOf(session, RIG_QUAD) + rigPositionsOf(session, RIG_OTHER) },
			),
			Edited("lattices at rest", rigScreenOf(48f, 0f), { warpSession(EditorMode.Edit) }, ::latticePointsOf),
			Edited("posed lattices", rigScreenOf(48f, 0f), { warpSession(EditorMode.Pose) }, ::latticePointsOf),
		)

	/** A session over the body and the guide warp's lattices, at a pose between keys in Pose mode. */
	private fun warpSession(mode: EditorMode): EditorSession {
		val targets = listOf(SelectionTarget.Deformer(LATTICE_RIG_GUIDE), SelectionTarget.Deformer(LATTICE_RIG_BODY))
		val session = latticeRigSession()
		session.setSelection(Selection(targets.toSet(), targets.last()))

		if (mode == EditorMode.Pose) {
			session.commitPose(ParameterChange.SetValue(listOf(LATTICE_RIG_PARAMETER)), session.pose.value + (LATTICE_RIG_PARAMETER to 0.5f))
		}

		session.setMode(mode)
		assertEquals(2, session.meshSelection.value.owners.size, "fixture: both lattices are edited in $mode mode")

		return session
	}

	/** Both warps' points in world space, where the session edits them. */
	private fun latticePointsOf(session: EditorSession): List<Float> =
		listOf(LATTICE_RIG_BODY, LATTICE_RIG_GUIDE).flatMap { deformerId ->
			val lattice =
				when (session.mode.value) {
					EditorMode.Pose -> warpLatticeAt(session.model.value, session.pose.value, deformerId, session.pendingDeformerForms.value)
					else -> warpLatticeAt(session.model.value, emptyMap(), deformerId)
				}
			assertNotNull(lattice).world.toList()
		}

	/** A stroke ten units down from the kind's press. */
	private fun ComposeUiTest.strokeOver(edited: Edited) {
		dragIn(LEFT_AREA, edited.press, listOf(edited.press + Offset(0f, 40f)))
	}

	/** The strip's record, which must be a brush stroke's. */
	private fun recordOf(session: EditorSession): AdjustableOperation {
		val record = assertNotNull(session.adjustableOperation.value, "the strip shows the stroke")
		assertEquals(AdjustableOperationKind.BrushStroke, record.kind)

		return record
	}

	/** Sets one row of the strip, as the strip does. */
	private fun EditorSession.setRow(key: String, value: Any) {
		val rows = recordOf(this).parameters
		val edited =
			when (val row = rows.first { row -> row.key == key }) {
				is OperatorParameter.FloatParameter -> row.copy(value = value as Float)
				is OperatorParameter.ChoiceParameter -> row.copy(value = value as String)
				is OperatorParameter.BooleanParameter -> row.copy(value = value as Boolean)
				is OperatorParameter.IntParameter -> error("no brush row is a whole number")
			}
		adjustLastOperation(rows.withParameter(key, edited), adjustedKey = key)
	}

	/** The size the strip shows. */
	private fun sizeOn(session: EditorSession): Float = (recordOf(session).parameters.first { row -> row.key == BrushParameterKeys.SIZE } as OperatorParameter.FloatParameter).value

	/** Asserts that two sets of points agree. */
	private fun assertPoints(expected: List<Float>, actual: List<Float>, message: String) {
		assertEquals(expected.size, actual.size, message)
		assertTrue(expected.indices.all { slot -> abs(expected[slot] - actual[slot]) <= 1e-3f }, "$message: $expected vs $actual")
	}

	/** Each row gives what a stroke painted with that setting gives, in the same step, and the brush keeps its settings. */
	@Test
	fun eachRowGivesWhatAStrokePaintedThatWayGives() {
		val changes =
			listOf(
				Triple(BrushParameterKeys.SIZE, 70f, painted.copy(size = 70f)),
				// Reaches the nearer owner alone, so the other one goes back to where it was.
				Triple(BrushParameterKeys.SIZE, 40f, painted.copy(size = 40f)),
				Triple(BrushParameterKeys.STRENGTH, 0.5f, painted.copy(strength = 0.5f)),
				Triple(BrushParameterKeys.FALLOFF, ProportionalFalloff.Sharp.choiceKey, painted.copy(falloff = ProportionalFalloff.Sharp)),
				Triple(BrushParameterKeys.CONNECTED_ONLY, true, painted.copy(connectedOnly = true)),
			)

		for (edited in everyKind) {
			runComposeUiTest {
				val fixture = mountBrushing(edited.session(), painted)
				val session = fixture.session
				val before = edited.points(session)

				for ((key, value, settings) in changes) {
					val name = "${edited.name}, $key $value"
					strokeOver(edited)
					val asPainted = edited.points(session)
					val steps = session.historyView.value.steps.size
					session.setRow(key, value)
					waitForIdle()
					val adjusted = edited.points(session)
					assertNotEquals(asPainted, adjusted, "$name: fixture: the row matters here")
					assertEquals(steps, session.historyView.value.steps.size, "$name: the same step")
					assertEquals(painted, fixture.brushSettings[BrushKind.Grab], "$name: the brush keeps its settings")
					session.undo()
					waitForIdle()
					assertPoints(before, edited.points(session), "$name: one undo takes it all back")

					fixture.brushSettings.update(BrushKind.Grab) { settings }
					strokeOver(edited)
					assertPoints(edited.points(session), adjusted, name)
					session.undo()
					fixture.brushSettings.update(BrushKind.Grab) { painted }
					waitForIdle()
				}
			}
		}
	}

	/** A stroke made too small to reach anything, or given no strength, leaves what was there before it, and comes back whole. */
	@Test
	fun aStrokeAdjustedToNothingComesBack() {
		for (edited in everyKind) {
			runComposeUiTest {
				val fixture = mountBrushing(edited.session(), painted)
				val session = fixture.session
				strokeOver(edited)
				val before = edited.points(session)
				val pendingBefore = session.pendingDeformerForms.value
				strokeOver(edited)
				val after = edited.points(session)
				assertNotEquals(before, after, "${edited.name}: fixture: the second stroke moves them on")
				val steps = session.historyView.value.steps.size

				for ((key, nothing, asPainted) in listOf(Triple(BrushParameterKeys.SIZE, 5f, 100f), Triple(BrushParameterKeys.STRENGTH, 0f, 1f))) {
					val name = "${edited.name}, $key"
					session.setRow(key, nothing)
					waitForIdle()
					assertPoints(before, edited.points(session), "$name: only the first stroke is left")
					assertEquals(pendingBefore, session.pendingDeformerForms.value, name)
					session.setRow(key, asPainted)
					waitForIdle()
					assertPoints(after, edited.points(session), "$name: the second is back")
					assertEquals(steps, session.historyView.value.steps.size, name)
				}
			}
		}
	}

	/** The Size row counts pixels at the zoom the stroke was painted at, whatever the view shows now. */
	@Test
	fun aZoomAfterwardChangesNothingAboutTheSize() =
		runComposeUiTest {
			val edited = everyKind.first()
			val fixture = mountBrushing(edited.session(), painted)
			val session = fixture.session
			strokeOver(edited)
			session.setRow(BrushParameterKeys.SIZE, 70f)
			val adjusted = edited.points(session)
			session.setRow(BrushParameterKeys.SIZE, 100f)
			fixture.camera.value = RIG_CAMERA.copy(zoom = RIG_CAMERA.zoom * 2f)
			waitForIdle()

			assertEquals(100f, sizeOn(session))
			session.setRow(BrushParameterKeys.SIZE, 70f)
			assertPoints(adjusted, edited.points(session), "70 pixels reach as far as before the zoom")
		}

	/** A size changed during the stroke is the one the strip shows, in the area the stroke was made in. */
	@Test
	fun theStripShowsTheSizeTheStrokeEndedWith() =
		runComposeUiTest {
			val edited = everyKind.first()
			val session = mountBrushing(edited.session(), painted).session
			pressIn(LEFT_AREA, edited.press)
			moveIn(LEFT_AREA, listOf(edited.press + Offset(0f, 40f)))
			scrollIn(LEFT_AREA, 2f)
			releaseIn(LEFT_AREA)

			assertEquals(100f - 2 * ViewportSettings.BRUSH_SIZE_STEP, sizeOn(session))
			assertEquals(LEFT_AREA, recordOf(session).areaId)
		}

	/** A stroke with no step puts nothing on the strip, and leaves what is there adjustable. */
	@Test
	fun aStrokeWithNoStepLeavesTheStripAlone() =
		runComposeUiTest {
			val edited = everyKind.first()
			val session = mountBrushing(edited.session(), painted.copy(size = 40f)).session
			dragIn(LEFT_AREA, Offset(330f, 270f), listOf(Offset(300f, 250f)))
			assertNull(session.adjustableOperation.value)

			strokeOver(edited)
			val record = recordOf(session)
			dragIn(LEFT_AREA, edited.press, listOf(edited.press + Offset(0f, 40f), edited.press))
			assertSame(record, session.adjustableOperation.value)
		}
}