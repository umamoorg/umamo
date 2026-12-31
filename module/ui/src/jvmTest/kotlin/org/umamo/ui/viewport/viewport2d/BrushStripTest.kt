package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.brush.BrushParameterKeys
import org.umamo.edit.brush.RelaxMethod
import org.umamo.edit.brush.choiceKey
import org.umamo.edit.hasRelaxMethods
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.withParameter
import org.umamo.ui.viewport.BrushSettings
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.gizmo.LEFT_AREA
import org.umamo.ui.viewport.gizmo.dragIn
import org.umamo.ui.viewport.gizmo.moveIn
import org.umamo.ui.viewport.gizmo.pressIn
import org.umamo.ui.viewport.gizmo.releaseIn
import org.umamo.ui.viewport.gizmo.scrollIn
import org.umamo.ui.viewport.gizmo.withKeyHeld
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The operation strip after a stroke: each row reruns the stroke as if it had been painted that way, over every kind of
 * owner a brush works on ([EVERY_BRUSHED_OWNERS]).
 */
@OptIn(ExperimentalTestApi::class)
class BrushStripTest {
	/** Large enough to reach both owners. */
	private val painted = BrushSettings(size = 100f, strength = 1f, falloff = ProportionalFalloff.Smooth)

	private val everyBrushAndKind = BrushKind.entries.flatMap { brush -> EVERY_BRUSHED_OWNERS.map { edited -> brush to edited } }

	/** A stroke ten units down from the kind's press. */
	private fun ComposeUiTest.strokeOver(edited: BrushedOwners) {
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
		val relaxMethodChanges = (RelaxMethod.entries - painted.relaxMethod).map { method -> Triple(BrushParameterKeys.RELAX_METHOD, method.choiceKey, painted.copy(relaxMethod = method)) }

		for ((brush, edited) in everyBrushAndKind) {
			runComposeUiTest {
				val fixture = mountBrushing(edited.session(), painted, brush = brush)
				val session = fixture.session
				val before = edited.points(session)

				for ((key, value, settings) in if (brush.hasRelaxMethods) changes + relaxMethodChanges else changes) {
					val name = "$brush over ${edited.name}, $key $value"
					strokeOver(edited)
					val asPainted = edited.points(session)
					val steps = session.historyView.value.steps.size
					session.setRow(key, value)
					waitForIdle()
					val adjusted = edited.points(session)
					assertNotEquals(asPainted, adjusted, "$name: fixture: the row matters here")
					assertEquals(steps, session.historyView.value.steps.size, "$name: the same step")
					assertEquals(painted, fixture.brushSettings[brush], "$name: the brush keeps its settings")
					session.undo()
					waitForIdle()
					assertPoints(before, edited.points(session), "$name: one undo takes it all back")

					fixture.brushSettings.update(brush) { settings }
					strokeOver(edited)
					assertPoints(edited.points(session), adjusted, name)
					session.undo()
					fixture.brushSettings.update(brush) { painted }
					waitForIdle()
				}
			}
		}
	}

	/** Adjusting a stroke to zero reach or zero strength reverts it, and restoring the values reapplies it in place. */
	@Test
	fun aStrokeAdjustedToNothingComesBack() {
		for ((brush, edited) in everyBrushAndKind) {
			runComposeUiTest {
				val fixture = mountBrushing(edited.session(), painted, brush = brush)
				val session = fixture.session
				strokeOver(edited)
				val before = edited.points(session)
				val pendingBefore = session.pendingDeformerForms.value
				strokeOver(edited)
				val after = edited.points(session)
				assertNotEquals(before, after, "$brush over ${edited.name}: fixture: the second stroke moves them on")
				val steps = session.historyView.value.steps.size

				for ((key, nothing, asPainted) in listOf(Triple(BrushParameterKeys.SIZE, 5f, 100f), Triple(BrushParameterKeys.STRENGTH, 0f, 1f))) {
					val name = "$brush over ${edited.name}, $key"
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

	/** The Size row stays in pixels at the stroke's capture zoom regardless of later camera zoom changes. */
	@Test
	fun aZoomAfterwardChangesNothingAboutTheSize() {
		for (brush in BrushKind.entries) {
			runComposeUiTest {
				val edited = EVERY_BRUSHED_OWNERS.first()
				val fixture = mountBrushing(edited.session(), painted, brush = brush)
				val session = fixture.session
				strokeOver(edited)
				session.setRow(BrushParameterKeys.SIZE, 70f)
				val adjusted = edited.points(session)
				session.setRow(BrushParameterKeys.SIZE, 100f)
				fixture.camera.value = RIG_CAMERA.copy(zoom = RIG_CAMERA.zoom * 2f)
				waitForIdle()

				assertEquals(100f, sizeOn(session), "$brush")
				session.setRow(BrushParameterKeys.SIZE, 70f)
				assertPoints(adjusted, edited.points(session), "$brush: 70 pixels reach as far as before the zoom")
			}
		}
	}

	/**
	 * After a size changed during the stroke, the strip shows the one it ended with for Grab, which measures its reach
	 * once, and the one at the press for the brushes that build up.  Either way an edit that puts the shown size back changes nothing.
	 */
	@Test
	fun theStripShowsTheSizeTheBrushGoesBy() {
		val shown = BrushKind.entries.associateWith { brush -> if (brush == BrushKind.Grab) 100f - 2 * ViewportSettings.BRUSH_SIZE_STEP else 100f }

		for ((brush, size) in shown) {
			runComposeUiTest {
				val edited = EVERY_BRUSHED_OWNERS.first()
				val session = mountBrushing(edited.session(), painted, brush = brush).session
				pressIn(LEFT_AREA, edited.press)
				moveIn(LEFT_AREA, listOf(edited.press + Offset(0f, 20f)))
				scrollIn(LEFT_AREA, 2f)
				moveIn(LEFT_AREA, listOf(edited.press + Offset(0f, 40f)))
				releaseIn(LEFT_AREA)
				val asPainted = edited.points(session)

				assertEquals(size, sizeOn(session), "$brush")
				assertEquals(LEFT_AREA, recordOf(session).areaId)
				session.setRow(BrushParameterKeys.SIZE, 60f)
				assertNotEquals(asPainted, edited.points(session), "$brush: fixture: the size matters")
				session.setRow(BrushParameterKeys.SIZE, size)
				assertEquals(asPainted, edited.points(session), "$brush")
			}
		}
	}

	/** Lock Borders on the strip takes back what the stroke did to the outline, and off again it is as it was painted. */
	@Test
	fun lockBordersCanBeSetAfterward() {
		for (edited in EVERY_BRUSHED_OWNERS) {
			runComposeUiTest {
				// Too small to reach the point in the middle of either lattice.
				val session = mountBrushing(edited.session(), painted.copy(size = 70f), brush = BrushKind.Relax).session
				val before = edited.points(session)
				strokeOver(edited)
				val asPainted = edited.points(session)
				assertNotEquals(before, asPainted, "${edited.name}: fixture: the stroke moves something")

				session.setRow(BrushParameterKeys.LOCK_BORDERS, true)
				waitForIdle()
				assertPoints(before, edited.points(session), "${edited.name}: nothing is left of it")
				session.setRow(BrushParameterKeys.LOCK_BORDERS, false)
				waitForIdle()
				assertPoints(asPainted, edited.points(session), edited.name)
			}
		}
	}

	/** A changed row runs an inverted Pinch again as the inverted stroke it was. */
	@Test
	fun anInvertedPinchStaysInvertedOnTheStrip() {
		for (edited in EVERY_BRUSHED_OWNERS) {
			runComposeUiTest {
				val fixture = mountBrushing(edited.session(), painted, brush = BrushKind.Pinch)
				val session = fixture.session
				withKeyHeld(LEFT_AREA, primaryKey) { strokeOver(edited) }
				session.setRow(BrushParameterKeys.STRENGTH, 0.5f)
				waitForIdle()
				val adjusted = edited.points(session)
				session.undo()
				waitForIdle()

				fixture.brushSettings.update(BrushKind.Pinch) { painted.copy(strength = 0.5f) }
				strokeOver(edited)
				assertNotEquals(edited.points(session), adjusted, "${edited.name}: fixture: the other way round it is another shape")
				session.undo()
				withKeyHeld(LEFT_AREA, primaryKey) { strokeOver(edited) }
				assertPoints(edited.points(session), adjusted, edited.name)
			}
		}
	}

	/** A no-op stroke leaves the adjustable-operation strip unchanged. */
	@Test
	fun aStrokeWithNoStepLeavesTheStripAlone() =
		runComposeUiTest {
			val edited = EVERY_BRUSHED_OWNERS.first()
			val session = mountBrushing(edited.session(), painted.copy(size = 40f)).session
			dragIn(LEFT_AREA, Offset(330f, 270f), listOf(Offset(300f, 250f)))
			assertNull(session.adjustableOperation.value)

			strokeOver(edited)
			val record = recordOf(session)
			dragIn(LEFT_AREA, edited.press, listOf(edited.press + Offset(0f, 40f), edited.press))
			assertSame(record, session.adjustableOperation.value)
		}
}