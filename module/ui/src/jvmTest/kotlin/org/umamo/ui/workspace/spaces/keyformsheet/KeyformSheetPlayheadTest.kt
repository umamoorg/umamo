package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.parameter.setParameterRange
import org.umamo.ui.theme.umamoDarkColors
import org.umamo.ui.workspace.spaces.parameters.PANEL_SHEET_TAG
import org.umamo.ui.workspace.spaces.parameters.PanelIds
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.drag
import org.umamo.ui.workspace.spaces.parameters.panelBoundsOf
import org.umamo.ui.workspace.spaces.parameters.parameterOf
import org.umamo.ui.workspace.spaces.parameters.setCtrlHeld
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins where the playhead stands for a parameter the shown pose does not name: at its default as the model has it now,
 * so an edit of the default moves it.  That is a parameter not posed yet, and in Edit mode every one, since the sheet
 * shows the rest pose there.
 *
 * Body X runs from -10 to 10 with its default at 0, and no key of the sheet rig stands at the new default of 2.5.
 */
@OptIn(ExperimentalTestApi::class)
class KeyformSheetPlayheadTest {
	/** The line follows an edit of the default, and the undo of one. */
	@Test
	fun thePlayheadFollowsTheDefaultOfAParameterNotPosedYet() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			takeBodyXOutOfThePose(harness)
			assertPlayheadAt(harness, 0f)

			setBodyXDefault(harness, NEW_DEFAULT)
			assertPlayheadAt(harness, NEW_DEFAULT)

			runOnIdle { harness.session.undo() }
			waitForIdle()
			assertPlayheadAt(harness, 0f)
		}

	/** In Edit mode the line stands at the default whatever the rig is posed at, and returns to the pose on the way out. */
	@Test
	fun inEditModeThePlayheadFollowsTheDefaultOfAPosedParameter() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			assertPlayheadAt(harness, 2f)
			runOnIdle { harness.enterEditMode() }
			waitForIdle()
			assertPlayheadAt(harness, 0f)

			setBodyXDefault(harness, NEW_EDIT_MODE_DEFAULT)
			assertPlayheadAt(harness, NEW_EDIT_MODE_DEFAULT)

			runOnIdle { harness.leaveEditMode() }
			waitForIdle()
			assertPlayheadAt(harness, 2f)
		}

	/** A Ctrl drag of a key onto the playhead lands it on the default as it is now. */
	@Test
	fun aCtrlKeyDragLatchesOntoTheEditedDefault() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			takeBodyXOutOfThePose(harness)
			setBodyXDefault(harness, NEW_DEFAULT)
			// Two pixels off the line: well inside the snap radius, and off the value itself.
			val besidePlayhead = lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, NEW_DEFAULT).let { point -> point.copy(x = point.x + 2f) }

			setCtrlHeld(true)
			drag(
				lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, -5f),
				listOf(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, -2.5f), besidePlayhead),
			)
			setCtrlHeld(false)

			assertEquals(listOf(0f, NEW_DEFAULT, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
		}

	/**
	 * Commits a pose that does not name Body X, as the pose is for a parameter just created.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 */
	private fun ComposeUiTest.takeBodyXOutOfThePose(harness: ParametersPanelHarness) {
		runOnIdle { harness.session.commitPose(ParameterChange.SetValue(listOf(PanelIds.bodyX)), harness.session.pose.value - PanelIds.bodyX) }
		waitForIdle()
		assertNull(harness.committed(PanelIds.bodyX))
		assertNull(harness.live(PanelIds.bodyX), "the hand-off the playhead reads must not name it either")
	}

	/**
	 * Edits Body X's default and leaves its range.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 * @param Float                  default The new default.
	 */
	private fun ComposeUiTest.setBodyXDefault(harness: ParametersPanelHarness, default: Float) {
		val bodyX = parameterOf(harness, PanelIds.bodyX)
		runOnIdle { harness.session.setParameterRange(bodyX.id, bodyX.min, default, bodyX.max) }
		waitForIdle()
		assertEquals(default, parameterOf(harness, PanelIds.bodyX).default, "the edit must really have landed")
	}

	/**
	 * Asserts the geometry lane draws the playhead at [value], read off the pixels just inside the lane's top edge, where
	 * the line runs and no mark reaches.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 * @param Float                  value   The value the line should stand at.
	 */
	private fun ComposeUiTest.assertPlayheadAt(harness: ParametersPanelHarness, value: Float) {
		val sheet = panelBoundsOf(onNodeWithTag(PANEL_SHEET_TAG))
		val lane = laneBox(harness, SheetRows.GEOMETRY)
		val laneStart = (lane.left - sheet.left).roundToInt()
		val laneWidth = lane.width.roundToInt()
		val sampledRow = (lane.top - sheet.top + with(density) { 2.dp.toPx() }).roundToInt()
		val pixels = IntArray(laneWidth)
		onNodeWithTag(PANEL_SHEET_TAG).captureToImage().readPixels(pixels, startX = laneStart, startY = sampledRow, width = laneWidth, height = 1)
		val accent = umamoDarkColors.accent
		val lineColumn = pixels.indices.minBy { column -> distanceBetween(accent, Color(pixels[column])) }
		assertTrue(distanceBetween(accent, Color(pixels[lineColumn])) < LINE_COLOR_TOLERANCE, "the lane must really draw a playhead")
		val expectedColumn = lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, value).x - lane.left

		assertTrue(abs(lineColumn - expectedColumn) <= 2f, "the playhead should stand at $value, column $expectedColumn, and is at column $lineColumn of $laneWidth")
	}

	/**
	 * How far apart two colors are, summed over their channels.
	 *
	 * @param Color expected The color looked for.
	 * @param Color sampled  The color sampled.
	 * @return Float The distance, 0 for equal colors.
	 */
	private fun distanceBetween(expected: Color, sampled: Color): Float = abs(expected.red - sampled.red) + abs(expected.green - sampled.green) + abs(expected.blue - sampled.blue)

	private companion object {
		/** The default the edits give Body X, off every key of the rig and off the pose it opens on. */
		const val NEW_DEFAULT = 2.5f

		/** The default the Edit-mode case gives it, on the other side of the pose the rig holds. */
		const val NEW_EDIT_MODE_DEFAULT = -3f

		/** How far the line's best pixel may be from the accent, since its edges are blended with the lane. */
		const val LINE_COLOR_TOLERANCE = 0.3f
	}
}