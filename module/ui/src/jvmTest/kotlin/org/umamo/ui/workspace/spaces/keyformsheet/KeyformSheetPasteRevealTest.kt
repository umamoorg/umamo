package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.change.ParameterChange
import org.umamo.edit.clipboard.KeyPasteParameterKeys
import org.umamo.edit.clipboard.KeyPastePosition
import org.umamo.edit.withParameter
import org.umamo.runtime.model.ParameterId
import org.umamo.ui.tracks.TRACK_ROW_GAP
import org.umamo.ui.tracks.TRACK_ROW_HEIGHT
import org.umamo.ui.tracks.TrackWindow
import org.umamo.ui.workspace.spaces.parameters.PANEL_SHEET_TAG
import org.umamo.ui.workspace.spaces.parameters.PANEL_SHEET_WIDTH
import org.umamo.ui.workspace.spaces.parameters.PanelIds
import org.umamo.ui.workspace.spaces.parameters.PanelNames
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.panelBoundsOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies how keyform paste scrolls, expands, and pans the sheet to reveal pasted keys without unnecessary movement.
 */
@OptIn(ExperimentalTestApi::class)
class KeyformSheetPasteRevealTest {
	private val partOpacity = TrackKeyRef(PanelIds.bodyX, SheetRows.PART_OPACITY, 0)
	private val geometry = TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 0)
	private val opacity = TrackKeyRef(PanelIds.bodyX, SheetRows.OPACITY, 0)

	/** One opacity key from Head and one from a at matching values so both land on the playhead. */
	private val bothOpacities = arrayOf(TrackKeyRef(PanelIds.bodyX, SheetRows.PART_OPACITY, 1), TrackKeyRef(PanelIds.bodyX, SheetRows.OPACITY, 2))

	/** Mounts the sheet at [height], with [keys] copied and the playhead of every target at [playhead]. */
	private fun ComposeUiTest.mountWithCopied(vararg keys: TrackKeyRef, playhead: Float = 3f, height: Dp = 320.dp, targets: List<ParameterId> = listOf(PanelIds.bodyX)): ParametersPanelHarness {
		val harness = mountSheet(targets)
		runOnIdle {
			harness.sheetSize = DpSize(PANEL_SHEET_WIDTH, height)
			harness.session.setKeySelection(keys.toSet())
			harness.registry.invoke("edit.copy")
			harness.session.commitPose(ParameterChange.SetValue(targets), harness.session.pose.value + targets.associateWith { playhead })
		}
		waitForIdle()

		return harness
	}

	private fun ComposeUiTest.paste(harness: ParametersPanelHarness) {
		assertTrue(runOnIdle { harness.registry.invoke("edit.paste") })
		waitForIdle()
	}

	/** Scrolls the sheet wheel downward (clamped at the end of the rows). */
	private fun ComposeUiTest.scrollDown(amount: Float) {
		onNodeWithTag(PANEL_SHEET_TAG).performMouseInput {
			moveTo(center)
			scroll(amount)
		}
		waitForIdle()
	}

	/** Whether the entire height of [rowKey] is visible inside the sheet. */
	private fun ComposeUiTest.showsAllOf(harness: ParametersPanelHarness, rowKey: String): Boolean =
		abs(laneBox(harness, rowKey).let { lane -> lane.bottom - lane.top } - with(density) { TRACK_ROW_HEIGHT.toPx() }) < 0.5f

	/** Top y of the Body X section header. */
	private fun ComposeUiTest.bodyXTop(): Float = sheetBoundsOfText(PanelNames.BODY_X).top

	// Up and down.

	@Test
	fun aPasteScrollsJustFarEnoughToShowItsTracksUnderTheirObjectsName() =
		runComposeUiTest {
			val harness = mountWithCopied(opacity, height = 140.dp)
			assertFalse(showsAllOf(harness, SheetRows.OPACITY), "probe: the track is out of view")
			val cursorBefore = harness.historyCursor

			paste(harness)

			assertTrue(listOf(SheetRows.DRAWABLE, SheetRows.GEOMETRY, SheetRows.OPACITY).all { rowKey -> showsAllOf(harness, rowKey) })
			val sheet = panelBoundsOf(onNodeWithTag(PANEL_SHEET_TAG))
			assertEquals(with(density) { TRACK_ROW_GAP.toPx() }, sheet.bottom - laneBox(harness, SheetRows.OPACITY).bottom, 1f, "and no further")
			assertEquals(cursorBefore + 1, harness.historyCursor, "the scroll is not a step of its own")
		}

	@Test
	fun aPasteAboveTheViewScrollsBackUpToTheName() =
		runComposeUiTest {
			val harness = mountWithCopied(partOpacity, height = 100.dp)
			scrollDown(50f)
			assertFalse(showsAllOf(harness, SheetRows.PART_OPACITY), "probe: the track is out of view")

			paste(harness)

			assertTrue(showsAllOf(harness, SheetRows.PART) && showsAllOf(harness, SheetRows.PART_OPACITY))
			assertEquals(panelBoundsOf(onNodeWithTag(PANEL_SHEET_TAG)).top, laneBox(harness, SheetRows.PART).top, 1f, "and no further")
		}

	@Test
	fun tracksThatAreInViewStayWhereTheyAre() =
		runComposeUiTest {
			val harness = mountWithCopied(geometry, height = 180.dp)
			scrollDown(0.1f)
			assertTrue(showsAllOf(harness, SheetRows.DRAWABLE) && showsAllOf(harness, SheetRows.GEOMETRY), "probe: the track is in view")
			val before = bodyXTop()

			paste(harness)

			assertEquals(before, bodyXTop())
		}

	/** Four rows from Head's Opacity to a's Opacity fit in 140 dp only when Head's header scrolls out. */
	@Test
	fun theNameGivesWayWhenTheTracksNeedTheRoom() =
		runComposeUiTest {
			val harness = mountWithCopied(*bothOpacities, height = 140.dp)

			paste(harness)

			assertTrue(showsAllOf(harness, SheetRows.PART_OPACITY) && showsAllOf(harness, SheetRows.OPACITY))
			assertFalse(showsAllOf(harness, SheetRows.PART))
		}

	@Test
	fun tracksThatDoNotAllFitShowFromTheFirstWhicheverWayTheyLie() {
		for (scrolledDown in listOf(false, true)) {
			runComposeUiTest {
				val harness = mountWithCopied(*bothOpacities, height = 100.dp)

				if (scrolledDown) {
					scrollDown(50f)
				}

				paste(harness)

				assertTrue(showsAllOf(harness, SheetRows.PART_OPACITY))
				assertFalse(showsAllOf(harness, SheetRows.OPACITY))
				assertEquals(panelBoundsOf(onNodeWithTag(PANEL_SHEET_TAG)).top, laneBox(harness, SheetRows.PART_OPACITY).top, 1f, "with as many under it as fit, scrolled down first: $scrolledDown")
			}
		}
	}

	// Folded away.

	@Test
	fun aFoldedGroupThatGotKeysOpensAndNoOther() =
		runComposeUiTest {
			val harness = mountWithCopied(opacity, height = 100.dp)
			runOnIdle { harness.sheetViewState.expandedKeys = emptySet() }
			waitForIdle()

			paste(harness)

			assertEquals(setOf(SheetRows.DRAWABLE), harness.sheetViewState.expandedKeys)
			assertTrue(showsAllOf(harness, SheetRows.OPACITY), "a row that was not there to scroll to")
		}

	/** Objects with no prior keys on the parameter expand on paste. */
	@Test
	fun anObjectThatGotItsFirstKeysIsOpen() =
		runComposeUiTest {
			val harness = mountWithCopied(geometry, height = 100.dp)
			runOnIdle { harness.session.setSelection(Selection(setOf(SelectionTarget.Drawable(SheetIds.padDrawable)), SelectionTarget.Drawable(SheetIds.padDrawable))) }

			paste(harness)

			assertTrue(showsAllOf(harness, SheetRows.PAD_GEOMETRY))
		}

	@Test
	fun theFoldedSectionsThatGotKeysOpenAndTheFirstIsScrolledTo() =
		runComposeUiTest {
			val targets = listOf(PanelIds.bodyX, PanelIds.angleX, PanelIds.angleY)
			val harness =
				mountWithCopied(
					TrackKeyRef(PanelIds.angleX, SheetRows.PAD_GEOMETRY, 0),
					TrackKeyRef(PanelIds.angleY, SheetRows.PAD_OPACITY, 0),
					height = 90.dp,
					targets = targets,
				)
			runOnIdle { harness.sheetViewState.collapsedParameters = targets.toSet() }
			waitForIdle()

			paste(harness)

			assertEquals(setOf(PanelIds.bodyX), harness.sheetViewState.collapsedParameters)
			val firstShown = harness.session.model.value.parameters.first { parameter -> parameter.id == PanelIds.angleX || parameter.id == PanelIds.angleY }.id
			assertTrue(showsAllOf(harness, if (firstShown == PanelIds.angleX) SheetRows.PAD_GEOMETRY else SheetRows.PAD_OPACITY))
		}

	// Sideways.

	/** Body X runs from -10 to 10, so 3 is at 0.65. */
	@Test
	fun aZoomedSheetPansToTheKeysAndKeepsItsZoom() =
		runComposeUiTest {
			val harness = mountWithCopied(opacity)
			runOnIdle { harness.sheetViewState.window = TrackWindow(0.1f, 0.3f) }

			paste(harness)

			val window = harness.sheetViewState.window
			assertEquals(0.65f, window.end, 1e-4f)
			assertEquals(0.2f, window.span, 1e-4f)
		}

	@Test
	fun aZoomedSheetThatShowsTheKeysStaysWhereItIs() =
		runComposeUiTest {
			val harness = mountWithCopied(opacity)
			val zoomed = TrackWindow(0.5f, 0.8f)
			runOnIdle { harness.sheetViewState.window = zoomed }

			paste(harness)

			assertEquals(zoomed, harness.sheetViewState.window)
		}

	/** The key was copied from 0, which is at 0.5. */
	@Test
	fun aRowChangedOnTheStripShowsTheKeysWhereItPutsThem() =
		runComposeUiTest {
			val harness = mountWithCopied(opacity)
			runOnIdle { harness.sheetViewState.window = TrackWindow(0.6f, 0.7f) }
			paste(harness)
			assertEquals(TrackWindow(0.6f, 0.7f), harness.sheetViewState.window, "probe: the paste itself is in view")

			runOnIdle {
				val rows = assertNotNull(harness.session.adjustableOperation.value).parameters
				val position = rows.filterIsInstance<OperatorParameter.ChoiceParameter>().single { row -> row.key == KeyPasteParameterKeys.POSITION }
				harness.session.adjustLastOperation(rows.withParameter(position.key, position.copy(value = KeyPastePosition.OriginalValues.choiceKey)))
			}
			waitForIdle()

			assertEquals(0.5f, harness.sheetViewState.window.start, 1e-4f)
		}

	/** During a search the pasted keys are shown already open, and the folds under it stay as they were. */
	@Test
	fun aPasteDuringASearchShowsTheKeysAndLeavesTheFolds() =
		runComposeUiTest {
			val harness = mountWithCopied(opacity, height = 100.dp)
			runOnIdle {
				harness.sheetViewState.expandedKeys = emptySet()
				// In the names of the drawable and the part alike, so every track is listed.
				harness.sheetViewState.query = "a"
			}
			waitForIdle()
			assertFalse(showsAllOf(harness, SheetRows.OPACITY), "probe: the track is out of view")

			paste(harness)

			assertTrue(showsAllOf(harness, SheetRows.OPACITY))
			assertEquals(emptySet(), harness.sheetViewState.expandedKeys)
		}

	// With nothing to show.

	/** Pasted keys hidden by active filters do not scroll, expand, or pan the sheet. */
	@Test
	fun keysTheFiltersHideMoveNothing() =
		runComposeUiTest {
			val harness = mountWithCopied(opacity, height = 100.dp)
			val zoomed = TrackWindow(0.1f, 0.3f)
			runOnIdle {
				harness.sheetViewState.window = zoomed
				harness.sheetViewState.expandedKeys = emptySet()
				harness.sheetViewState.showChannels = false
			}
			waitForIdle()
			val before = bodyXTop()

			paste(harness)
			assertTrue(3f in opacityKeysOf(harness, PanelIds.drawable, PanelIds.bodyX), "probe: the keys were pasted")
			runOnIdle { harness.sheetViewState.showChannels = true }
			waitForIdle()

			assertEquals(before, bodyXTop())
			assertEquals(zoomed, harness.sheetViewState.window)
			assertEquals(emptySet(), harness.sheetViewState.expandedKeys)
		}
}