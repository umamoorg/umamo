package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.TrackKeyRef
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.tracks.TrackAxis
import org.umamo.ui.tracks.TrackWindow
import org.umamo.ui.workspace.spaces.parameters.PANEL_FIXTURE_POSE
import org.umamo.ui.workspace.spaces.parameters.PanelIds
import org.umamo.ui.workspace.spaces.parameters.PanelNames
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.clickAt
import org.umamo.ui.workspace.spaces.parameters.drag
import org.umamo.ui.workspace.spaces.parameters.pressAndMove
import org.umamo.ui.workspace.spaces.parameters.releasePress
import org.umamo.ui.workspace.spaces.parameters.setCtrlHeld
import org.umamo.ui.workspace.spaces.parameters.showsText
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the ruler of every section, with tracks under it or none: it is always there, dragging it poses the parameter, and
 * it leaves the selected keys alone.
 *
 * Body X runs from -10 to 10 and has keys.  Breath runs from 0 to 1 and has none, so its ruler reads 0, 0.2, 0.4, and on.
 */
@OptIn(ExperimentalTestApi::class)
class KeyformSheetRulerTest {
	private fun assertAbout(expected: Float, actual: Float?, tolerance: Float = 0.1f) = assertTrue(actual != null && abs(actual - expected) <= tolerance, "expected about $expected, got $actual")

	/** Where the pointer lands on Breath's ruler. */
	private fun ComposeUiTest.breathAt(harness: ParametersPanelHarness, value: Float): Offset = rulerPoint(harness, PanelIds.breath, value, tickLabel = "0.4")

	/** Where the pointer lands on Body X's ruler. */
	private fun ComposeUiTest.bodyXAt(harness: ParametersPanelHarness, value: Float): Offset = rulerPoint(harness, PanelIds.bodyX, value, tickLabel = "-5")

	// With nothing keyed.

	@Test
	fun aParameterWithNothingKeyedHasItsRulerOverTheNotice() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.breath))

			assertEquals(1, sheetCountOfText(PanelNames.BREATH), "its name heads the section")
			assertTrue(listOf("0", "0.2", "0.4", "0.6", "0.8", "1").all { label -> sheetCountOfText(label) == 1 }, "the ruler reads its own range")
			val notice = sheetBoundsOfText(harness.text.sheetNoTracks)
			assertTrue(sheetBoundsOfText("0.4").bottom <= notice.top && breathAt(harness, 0f).x <= notice.left, "and the notice is under it, clear of the label column")
		}

	/** As a drag on a track does: the pose follows live, and the release is one undo step. */
	@Test
	fun draggingItPosesTheParameterAsOneStep() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.breath))
			val cursorBefore = harness.historyCursor

			pressAndMove(breathAt(harness, 0.3f), listOf(breathAt(harness, 0.5f), breathAt(harness, 0.8f)))
			assertAbout(0.8f, harness.live(PanelIds.breath), tolerance = 0.01f)
			assertEquals(0.25f, harness.committed(PanelIds.breath), "nothing is recorded yet")
			releasePress()

			assertAbout(0.8f, harness.committed(PanelIds.breath), tolerance = 0.01f)
			assertEquals(cursorBefore + 1, harness.historyCursor)

			runOnIdle { harness.session.undo() }
			waitForIdle()
			assertEquals(PANEL_FIXTURE_POSE, harness.session.pose.value)
		}

	/** A paste in the middle of a drag would land where the playhead was, not where it is shown. */
	@Test
	fun draggingItHoldsTheClipboardOff() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.breath))

			pressAndMove(breathAt(harness, 0.3f), listOf(breathAt(harness, 0.8f)))
			assertTrue(harness.keyformSheetViews.pointerHeld())
			releasePress()

			assertFalse(harness.keyformSheetViews.pointerHeld())
		}

	/** The case the ruler is always there for: with its last track cut, the parameter still says where a paste will land. */
	@Test
	fun theLastKeysCutCanBePastedWhereTheRulerPuts() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.angleX))
			clickAt(lanePoint(harness, SheetRows.PAD_GEOMETRY, PanelIds.angleX, -15f))
			shiftClickAt(lanePoint(harness, SheetRows.PAD_GEOMETRY, PanelIds.angleX, 15f))
			runOnIdle { harness.registry.invoke("edit.cut") }
			waitForIdle()
			assertTrue(showsText(harness.text.sheetNoTracks), "probe: that was the only track")

			drag(rulerPoint(harness, PanelIds.angleX, 0f, tickLabel = "-20"), listOf(rulerPoint(harness, PanelIds.angleX, -10f, tickLabel = "-20"), rulerPoint(harness, PanelIds.angleX, -25f, tickLabel = "-20")))
			val playhead = assertNotNull(harness.committed(PanelIds.angleX))
			assertAbout(-25f, playhead, tolerance = 0.3f)
			runOnIdle { harness.registry.invoke("edit.paste") }
			waitForIdle()

			val keys = geometryKeysOf(harness, SheetIds.padDrawable, PanelIds.angleX)
			assertTrue(keys.containsAll(listOf(playhead, playhead + 30f)), "the first key is at the playhead and the other 30 on: $keys")
			assertFalse(showsText(harness.text.sheetNoTracks))
		}

	/** A parameter whose two ends meet has one value, wherever the ruler is pressed. */
	@Test
	fun aParameterWithNoRangeStaysWhereItIs() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.fixed))
			val cursorBefore = harness.historyCursor

			clickAt(rulerPoint(harness, PanelIds.fixed, 0f, tickLabel = "0") + Offset(80f, 0f))

			assertEquals(0f, harness.committed(PanelIds.fixed))
			assertEquals(cursorBefore, harness.historyCursor)
		}

	// With no parameter targeted.

	@Test
	fun withNoParameterTargetedTheRulerReadsMinusOneToOneAndPosesNothing() =
		runComposeUiTest {
			val harness = mountSheet(emptyList<ParameterId>())
			val cursorBefore = harness.historyCursor
			val rulerAt = { value: Float -> rulerPoint(harness, TrackAxis(-1f, 1f), value, tickLabel = "-1") }

			assertTrue(listOf("-1", "0", "1").all { label -> sheetCountOfText(label) == 1 })
			assertEquals(0, sheetCountOfText("0.5"), "and nothing between")
			assertFalse(showsText(harness.text.sheetNoTracks), "no parameter is meant, so none has nothing keyed")

			drag(rulerAt(-0.5f), listOf(rulerAt(0f), rulerAt(0.8f)))

			assertEquals(PANEL_FIXTURE_POSE, harness.session.pose.value)
			assertEquals(cursorBefore, harness.historyCursor)
		}

	/** It zooms with the rest of the sheet, and Frame All brings the whole of it back. */
	@Test
	fun frameAllReachesASheetWithNothingKeyed() =
		runComposeUiTest {
			val harness = mountSheet(emptyList<ParameterId>())
			runOnIdle { harness.sheetViewState.window = TrackWindow(0.5f, 1f) }
			waitForIdle()
			assertEquals(0, sheetCountOfText("-1"), "probe: zoomed onto the upper half")

			runOnIdle { harness.registry.invoke("keyform.frameAll") }
			waitForIdle()

			assertEquals(1, sheetCountOfText("-1"))
		}

	// With tracks.

	/** A press on empty track drops the selected keys.  The ruler does not, so they can be looked at from another pose. */
	@Test
	fun draggingItKeepsTheSelectedKeys() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 5f))
			val selected = setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 2))
			assertEquals(selected, harness.session.keySelection.value)
			val cursorBefore = harness.historyCursor

			drag(bodyXAt(harness, 2f), listOf(bodyXAt(harness, 0f), bodyXAt(harness, -7f)))

			assertAbout(-7f, harness.committed(PanelIds.bodyX))
			assertEquals(selected, harness.session.keySelection.value)
			assertEquals(cursorBefore + 1, harness.historyCursor)
		}

	@Test
	fun withCtrlItLatchesOntoAKey() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			val besideTheKey = bodyXAt(harness, 8f) - Offset(3f, 0f)

			drag(bodyXAt(harness, 2f), listOf(bodyXAt(harness, 6f), besideTheKey))
			assertTrue(harness.committed(PanelIds.bodyX) != 8f, "probe: without Ctrl it lands beside the key")

			setCtrlHeld(true)
			drag(bodyXAt(harness, 2f), listOf(bodyXAt(harness, 6f), besideTheKey))
			setCtrlHeld(false)

			assertEquals(8f, harness.committed(PanelIds.bodyX))
		}

	/** Edit mode shows the rig at rest, and nothing in the sheet may pose it. */
	@Test
	fun inEditModeItPosesNothing() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			runOnIdle { harness.enterEditMode() }
			waitForIdle()
			val cursorBefore = harness.historyCursor

			drag(bodyXAt(harness, 2f), listOf(bodyXAt(harness, 6f), bodyXAt(harness, 9f)))

			assertEquals(PANEL_FIXTURE_POSE, harness.session.pose.value)
			assertNull(harness.live(PanelIds.bodyX))
			assertEquals(cursorBefore, harness.historyCursor)
		}
}