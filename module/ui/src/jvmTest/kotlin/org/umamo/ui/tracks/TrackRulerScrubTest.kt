package org.umamo.ui.tracks

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the ruler as something to drag: it moves the playhead from the press on, stays on the axis, latches under Ctrl, and
 * reports nothing to the tracks below it.
 */
@OptIn(ExperimentalTestApi::class)
class TrackRulerScrubTest {
	private val axis = TrackAxis(-30f, 30f)

	/** The point on the ruler where [value] is drawn. */
	private fun rulerAt(value: Float, over: TrackAxis = axis): Offset = Offset(laneXOf(over, value), rulerCenterY())

	/** Presses at [from], moves through [through], and releases, all with [button]. */
	private fun ComposeUiTest.dragOnSheet(from: Offset, through: List<Offset>, button: MouseButton = MouseButton.Primary) {
		onNodeWithTag(SHEET_TAG).performMouseInput {
			moveTo(from)
			press(button)

			for (point in through) {
				moveTo(point)
			}

			release(button)
		}
		waitForIdle()
	}

	private fun assertNear(expected: Float, actual: Float) = assertTrue(abs(actual - expected) < 0.2f, "expected about $expected, got $actual")

	@Test
	fun aPressMovesThePlayheadAtOnceAndADragTakesItAlong() =
		runComposeUiTest {
			val harness = TrackSheetHarness()
			mountTrackSheet(harness, axis = axis)

			onNodeWithTag(SHEET_TAG).performMouseInput {
				moveTo(rulerAt(-15f))
				press()
			}
			waitForIdle()
			assertNear(-15f, harness.rulerScrubs.single())
			assertTrue(harness.rulerScrubEnds.isEmpty(), "not before the release")

			onNodeWithTag(SHEET_TAG).performMouseInput {
				moveTo(rulerAt(4f))
				moveTo(rulerAt(12f))
				release()
			}
			waitForIdle()
			assertNear(4f, harness.rulerScrubs[1])
			assertNear(12f, harness.rulerScrubEnds.single())
		}

	/** Marks lie under the same x on the rows, and a press on the ruler is on none of them. */
	@Test
	fun theTracksBelowHearNothing() =
		runComposeUiTest {
			val harness = TrackSheetHarness()
			mountTrackSheet(harness, axis = axis)

			dragOnSheet(rulerAt(0f), listOf(rulerAt(10f), rulerAt(20f)))

			assertEquals(1, harness.rulerScrubEnds.size, "probe: the ruler was dragged")
			assertTrue(harness.scrubs.isEmpty() && harness.scrubEnds.isEmpty() && harness.markClicks.isEmpty() && harness.markDrags.isEmpty())
		}

	/** The labels lie over the strip, and a press on one is a press on the ruler. */
	@Test
	fun aPressOnALabelScrubsToo() =
		runComposeUiTest {
			val harness = TrackSheetHarness()
			mountTrackSheet(harness, axis = axis)
			val label = onNodeWithText("20").getUnclippedBoundsInRoot()

			dragOnSheet(Offset((label.left.value + label.right.value) / 2f, (label.top.value + label.bottom.value) / 2f), emptyList())

			assertNear(20f, harness.rulerScrubEnds.single())
		}

	@Test
	fun aDragStopsAtTheEndsOfTheAxis() =
		runComposeUiTest {
			val harness = TrackSheetHarness()
			mountTrackSheet(harness, axis = axis)
			val rightEdge = Offset(SHEET_WIDTH.value - 1f, rulerCenterY())
			val overTheLabels = Offset(20f, rulerCenterY())

			dragOnSheet(rulerAt(10f), listOf(rulerAt(20f), rightEdge))
			dragOnSheet(rulerAt(-10f), listOf(rulerAt(-20f), overTheLabels))

			assertEquals(listOf(30f, -30f), harness.rulerScrubEnds)
		}

	/** The right button belongs to menus, and the middle one pans. */
	@Test
	fun onlyThePrimaryButtonScrubs() =
		runComposeUiTest {
			val harness = TrackSheetHarness()
			mountTrackSheet(harness, axis = axis)

			for (button in listOf(MouseButton.Secondary, MouseButton.Tertiary)) {
				dragOnSheet(rulerAt(-10f), listOf(rulerAt(0f), rulerAt(10f)), button)
			}

			assertTrue(harness.rulerScrubs.isEmpty() && harness.rulerScrubEnds.isEmpty(), "got ${harness.rulerScrubs}")
		}

	@Test
	fun ctrlLatchesOntoATargetAndAsksForThemOnce() =
		runComposeUiTest {
			val harness = TrackSheetHarness()
			mountTrackSheet(harness, axis = axis, rulerTargets = listOf(12f))

			dragOnSheet(rulerAt(-15f), listOf(rulerAt(5f), rulerAt(12.5f)))
			assertNear(12.5f, harness.rulerScrubEnds.single())
			assertEquals(0, harness.rulerSnapRequestCount, "no targets are wanted without Ctrl")

			onNodeWithTag(SHEET_TAG).performKeyInput { keyDown(Key.CtrlLeft) }
			dragOnSheet(rulerAt(-15f), listOf(rulerAt(5f), rulerAt(12.5f)))
			onNodeWithTag(SHEET_TAG).performKeyInput { keyUp(Key.CtrlLeft) }

			assertEquals(12f, harness.rulerScrubEnds.last())
			assertEquals(1, harness.rulerSnapRequestCount)
		}

	/** A zoom in the middle of a drag moves the ruler under the pointer, and the drag goes on from there. */
	@Test
	fun aDragCarriesOnAcrossAnAxisChange() =
		runComposeUiTest {
			val zoomed = TrackAxis(0f, 30f)
			var shown by mutableStateOf(axis)
			val released = mutableListOf<Float>()
			setContent {
				Box(modifier = Modifier.size(width = SHEET_WIDTH, height = SHEET_HEIGHT).testTag(SHEET_TAG)) {
					TrackSheet(rows = emptyList(), axis = shown, playhead = null, onRulerScrub = {}, onRulerScrubEnd = { value -> released += value })
				}
			}

			onNodeWithTag(SHEET_TAG).performMouseInput {
				moveTo(rulerAt(-15f))
				press()
				moveTo(rulerAt(-5f))
			}
			runOnIdle { shown = zoomed }
			waitForIdle()
			onNodeWithTag(SHEET_TAG).performMouseInput {
				moveTo(rulerAt(12f, over = zoomed))
				release()
			}
			waitForIdle()

			assertNear(12f, released.single())
		}
}