package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import org.umamo.edit.ParameterSelection
import org.umamo.runtime.model.ParameterLink
import org.umamo.runtime.model.RuntimeTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins the document edits a row offers besides its name: the range editor's three fields and its Repeat
 * checkbox, and the link that folds two sliders into one pad.
 */
@OptIn(ExperimentalTestApi::class)
class ParametersRangeAndLinkTest {
	/** Each field of the range editor commits on its own, as one step. */
	@Test
	fun eachRangeFieldIsOneStep() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)
			clickAt(panelBoundsOfText(PanelNames.BODY_X).center)
			val cursorBefore = harness.historyCursor

			typeIntoNumberField("10.00", "20")
			assertEquals(20f, parameterOf(harness, PanelIds.bodyX).max)
			assertEquals(cursorBefore + 1, harness.historyCursor)

			typeIntoNumberField("-10.00", "-5")
			assertEquals(-5f, parameterOf(harness, PanelIds.bodyX).min)
			assertEquals(cursorBefore + 2, harness.historyCursor)

			typeIntoNumberField("0.00", "1")
			assertEquals(1f, parameterOf(harness, PanelIds.bodyX).default)
			assertEquals(cursorBefore + 3, harness.historyCursor)
		}

	/** A range field takes a value the row's own field would refuse: the range is what is being changed. */
	@Test
	fun aRangeFieldIsNotHeldToTheRangeItEdits() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)
			clickAt(panelBoundsOfText(PanelNames.BODY_X).center)

			typeIntoNumberField("10.00", "500")

			assertEquals(500f, parameterOf(harness, PanelIds.bodyX).max)
		}

	/** A max typed onto the min keeps what was typed, and the min steps one below it rather than the range going flat. */
	@Test
	fun aRangeEditNeverHidesTheParameter() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)
			clickAt(panelBoundsOfText(PanelNames.BODY_X).center)
			val cursorBefore = harness.historyCursor

			typeIntoNumberField("10.00", "-10")

			assertEquals(-11f, parameterOf(harness, PanelIds.bodyX).min)
			assertEquals(-10f, parameterOf(harness, PanelIds.bodyX).max)
			assertEquals(cursorBefore + 1, harness.historyCursor, "one step")
			assertTrue(showsText(PanelNames.BODY_X), "the row is still there")
		}

	/** A parameter with no range has a row of its own, so its range can be widened. */
	@Test
	fun aFlatParameterHasARow() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)
			assertFalse(showsText(PanelNames.FIXED), "the fixture keeps it in the closed Body group")

			clickAt(panelBoundsOfText(PanelNames.BODY).center)
			// Body's last child, below Arm: past the rows the fixture opens on.
			onNode(hasScrollToIndexAction()).performScrollToIndex(PanelRows.BODY + 2)

			assertTrue(showsText(PanelNames.FIXED))
		}

	/** A range that shrinks under the pose pulls the pose in with it, in the same step. */
	@Test
	fun aShrunkRangeClampsThePose() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)
			clickAt(panelBoundsOfText(PanelNames.BODY_X).center)
			val cursorBefore = harness.historyCursor

			typeIntoNumberField("10.00", "1")

			assertEquals(1f, harness.committed(PanelIds.bodyX), "the pose sat on 2, outside the new range")
			assertEquals(cursorBefore + 1, harness.historyCursor)
			assertTrue(showsText("1.00"))
		}

	/** The Repeat checkbox turns the flag on and off, a step each, and a click on it leaves the keyform target alone. */
	@Test
	fun theRepeatCheckboxIsOneStepEachWay() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)
			// The dial a repeating Body X shows is taller than its slider; folding the group above keeps its editor in the panel.
			clickAt(panelBoundsOfText(PanelNames.FACE).center)
			clickAt(panelBoundsOfText(PanelNames.BODY_X).center)
			val cursorBefore = harness.historyCursor
			val targetBefore = harness.session.parameterSelection.value

			clickAt(panelBoundsOfText(harness.text.repeat).center)

			assertTrue(parameterOf(harness, PanelIds.bodyX).repeat)
			assertEquals(cursorBefore + 1, harness.historyCursor)
			assertEquals(targetBefore, harness.session.parameterSelection.value, "a click on the checkbox must not reach the island")

			clickAt(panelBoundsOfText(harness.text.repeat).center)

			assertFalse(parameterOf(harness, PanelIds.bodyX).repeat)
			assertEquals(cursorBefore + 2, harness.historyCursor)
		}

	/** A pad's editor holds a Repeat per axis, and each sets its own axis. */
	@Test
	fun aPadsRepeatCheckboxesSetTheirOwnAxis() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			harness.panelSize = DpSize(PANEL_WIDTH, PANEL_HEIGHT_WITH_SPACE)
			mountParametersPanel(harness)
			// Folding the group above lifts the pad, so the editor under it sits well inside the panel.
			clickAt(panelBoundsOfText(PanelNames.FACE).center)
			clickAt(panelBoundsOfText(PanelNames.ANGLE_X).center)
			val checkboxes = onAllNodesWithText(harness.text.repeat, useUnmergedTree = true)
			assertEquals(2, checkboxes.fetchSemanticsNodes().size)

			clickAt(panelBoundsOf(checkboxes[1]).center)

			assertTrue(parameterOf(harness, PanelIds.angleY).repeat)
			assertFalse(parameterOf(harness, PanelIds.angleX).repeat)
		}

	/** The oldest runtime target still shows the Repeat checkbox, since no target restricts repeat. */
	@Test
	fun theOldestRuntimeShowsTheCheckbox() =
		runComposeUiTest {
			val harness = ParametersPanelHarness(runtimeTarget = RuntimeTarget.Cubism30)
			mountParametersPanel(harness)
			// The dial a repeating Body X shows is taller than its slider; folding the group above keeps its editor in the panel.
			clickAt(panelBoundsOfText(PanelNames.FACE).center)
			clickAt(panelBoundsOfText(PanelNames.BODY_X).center)

			clickAt(panelBoundsOfText(harness.text.repeat).center)

			assertTrue(parameterOf(harness, PanelIds.bodyX).repeat)
		}

	/** A link folds a slider and the one below it into a pad; an unlink splits them again. */
	@Test
	fun aLinkFoldsTwoSlidersAndAnUnlinkSplitsThem() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			harness.panelSize = DpSize(PANEL_WIDTH, PANEL_HEIGHT_WITH_SPACE)
			mountParametersPanel(harness)
			val cursorBefore = harness.historyCursor

			// In list order the link glyphs belong to Eye Open, Smile Shape, and Body X.
			clickDescribed(harness.text.link, index = 2)
			assertTrue(ParameterLink(PanelIds.bodyX, PanelIds.breath) in harness.session.model.value.parameterLinks)
			assertEquals(cursorBefore + 1, harness.historyCursor)
			assertEquals(2, countOfDescription(harness.text.unlink), "the two sliders became a second pad")
			assertEquals(2, countOfDescription(harness.text.link), "and Body X no longer offers a link of its own")

			clickDescribed(harness.text.unlink, index = 1)
			assertFalse(ParameterLink(PanelIds.bodyX, PanelIds.breath) in harness.session.model.value.parameterLinks)
			assertEquals(cursorBefore + 2, harness.historyCursor)
			assertEquals(1, countOfDescription(harness.text.unlink))
			assertEquals(3, countOfDescription(harness.text.link))
		}

	/** Linking a targeted slider targets the whole pad it joins, so the sheet and an insert see both axes. */
	@Test
	fun aLinkTargetsBothAxesOfThePad() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			harness.panelSize = DpSize(PANEL_WIDTH, PANEL_HEIGHT_WITH_SPACE)
			mountParametersPanel(harness)
			harness.session.setParameterSelection(ParameterSelection.of(PanelIds.breath))
			waitForIdle()

			clickDescribed(harness.text.link, index = 2)

			assertEquals(ParameterSelection(setOf(PanelIds.bodyX, PanelIds.breath), PanelIds.breath), harness.session.parameterSelection.value)
		}

	/** A link keeps both values: the pad opens on the pose the two sliders were showing. */
	@Test
	fun aLinkKeepsThePose() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			harness.panelSize = DpSize(PANEL_WIDTH, PANEL_HEIGHT_WITH_SPACE)
			mountParametersPanel(harness)

			clickDescribed(harness.text.link, index = 2)

			assertEquals(2f, harness.committed(PanelIds.bodyX))
			assertEquals(0.25f, harness.committed(PanelIds.breath))
			assertTrue(showsText(PanelValues.BODY_X))
			assertTrue(showsText(PanelValues.BREATH))
		}

	/** An open range editor stays open across a link and an unlink, keyed on the upper parameter. */
	@Test
	fun anOpenRangeEditorSurvivesLinkAndUnlink() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			harness.panelSize = DpSize(PANEL_WIDTH, PANEL_HEIGHT_WITH_SPACE)
			mountParametersPanel(harness)
			clickAt(panelBoundsOfText(PanelNames.BODY_X).center)
			assertEquals(1, onAllNodesWithText(harness.text.rangeMinimum, useUnmergedTree = true).fetchSemanticsNodes().size)

			clickDescribed(harness.text.link, index = 2)
			assertEquals(
				2,
				onAllNodesWithText(harness.text.rangeMinimum, useUnmergedTree = true).fetchSemanticsNodes().size,
				"the pad's editor holds a range per axis",
			)

			clickDescribed(harness.text.unlink, index = 1)
			assertEquals(1, onAllNodesWithText(harness.text.rangeMinimum, useUnmergedTree = true).fetchSemanticsNodes().size)
			assertEquals(true, harness.viewState.openRangeEditors[PanelIds.bodyX])
		}

	/** A link is offered only where the row below can take one. */
	@Test
	fun aLinkIsOfferedOnlyWhereItCanBeMade() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)

			// Eye Open and Smile Shape each have a slider below them in their group, and Body X has Breath.
			// Smile is the last of its group, Breath the last before the Body group, and the pad's axes are
			// linked already.
			assertEquals(3, countOfDescription(harness.text.link))
			assertEquals(1, countOfDescription(harness.text.unlink))
		}
}