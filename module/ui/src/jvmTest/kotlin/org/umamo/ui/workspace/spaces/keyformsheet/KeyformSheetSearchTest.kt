package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.ParameterSelection
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.keyform.previewChannelEdit
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyableTarget
import org.umamo.runtime.model.KeyformOwner
import org.umamo.ui.workspace.spaces.parameters.PanelIds
import org.umamo.ui.workspace.spaces.parameters.PanelNames
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.clickAt
import org.umamo.ui.workspace.spaces.parameters.drag
import org.umamo.ui.workspace.spaces.parameters.showsText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies what the keyform sheet lists during a search, and that the folds under it come back as they were. */
@OptIn(ExperimentalTestApi::class)
class KeyformSheetSearchTest {
	/** Sets the sheet's search text, as the header's field does. */
	private fun ComposeUiTest.search(harness: ParametersPanelHarness, query: String) {
		runOnIdle { harness.sheetViewState.query = query }
		waitForIdle()
	}

	/** A match inside a folded group is shown, a chevron click then folds nothing, and the fold is back afterward. */
	@Test
	fun aSearchShowsGroupsOpenAndLeavesTheirFolds() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			assertEquals(0, sheetCountOfText(harness.text.trackGeometry))

			search(harness, harness.text.trackGeometry)
			assertEquals(1, sheetCountOfText(harness.text.trackGeometry))
			assertEquals(0, sheetCountOfText("Head"), "the part has no such track")

			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			assertEquals(1, sheetCountOfText(harness.text.trackGeometry))

			search(harness, "")
			assertEquals(setOf(SheetRows.PART), harness.sheetViewState.expandedKeys)
			assertEquals(0, sheetCountOfText(harness.text.trackGeometry))
			assertEquals(1, sheetCountOfText("Head"))
		}

	/** A folded section opens for a search, a click on its header then folds nothing, and it is folded again afterward. */
	@Test
	fun aSearchShowsSectionsOpenAndLeavesTheirFolds() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(sheetBoundsOfText(PanelNames.BODY_X).center)
			assertEquals(0, sheetCountOfText("Head"))

			search(harness, "head")
			assertEquals(1, sheetCountOfText("Head"))
			assertEquals(0, sheetCountOfText(harness.text.trackGeometry))

			clickAt(sheetBoundsOfText(PanelNames.BODY_X).center)
			assertEquals(1, sheetCountOfText("Head"))

			search(harness, "")
			assertEquals(setOf(PanelIds.bodyX), harness.sheetViewState.collapsedParameters)
			assertEquals(0, sheetCountOfText("Head"))
		}

	/** A band over the whole sheet selects the keys the search shows and no others, inside a folded group too. */
	@Test
	fun boxSelectTakesOnlyTheKeysTheSearchShows() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			search(harness, harness.text.trackGeometry)
			runOnIdle { harness.registry.invoke("mesh.boxSelect") }
			waitForIdle()

			val group = laneBox(harness, SheetRows.DRAWABLE)
			val track = laneBox(harness, SheetRows.GEOMETRY)
			drag(Offset(group.left + 2f, group.top + 2f), listOf(group.center, Offset(track.right - 2f, track.bottom - 2f)))

			assertEquals((0..2).map { keyIndex -> TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, keyIndex) }.toSet(), harness.session.keySelection.value)
		}

	/** A section with no match says so, and says a filter is why when the filters leave nothing to search. */
	@Test
	fun aSectionWithNoMatchSaysSo() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			search(harness, "nothing is called this")
			assertTrue(showsText(harness.text.sheetNoMatches))
			assertFalse(showsText(harness.text.sheetNoTracks) || showsText(harness.text.sheetAllFiltered))

			runOnIdle {
				harness.sheetViewState.showGeometry = false
				harness.sheetViewState.showChannels = false
			}
			waitForIdle()
			assertTrue(showsText(harness.text.sheetAllFiltered))
			assertFalse(showsText(harness.text.sheetNoMatches))
		}

	/** A sheet first given a parameter during a search opens every group once the search is over. */
	@Test
	fun aSheetFirstFilledDuringASearchStillOpensEveryGroup() =
		runComposeUiTest {
			val harness = mountSheet(emptyList())
			search(harness, "head")
			runOnIdle { harness.session.setParameterSelection(ParameterSelection(setOf(PanelIds.bodyX), PanelIds.bodyX)) }
			waitForIdle()
			assertEquals(1, sheetCountOfText("Head"))
			assertFalse(harness.sheetViewState.seeded, "the groups it hides are not known yet")

			search(harness, "")
			assertEquals(setOf(SheetRows.PART, SheetRows.DRAWABLE), harness.sheetViewState.expandedKeys)
		}

	/** A group folded while it holds an edit stays folded when a search that hid it is cleared. */
	@Test
	fun aFoldedGroupHoldingAnEditStaysFoldedAfterASearch() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			runOnIdle { harness.session.previewChannelEdit(KeyableTarget(KeyformOwner.Drawable(PanelIds.drawable), FormChannel.OPACITY), ChannelValue.Scalar(0.5f)) }
			waitForIdle()
			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			assertEquals(setOf(SheetRows.PART), harness.sheetViewState.expandedKeys)

			search(harness, "head")
			search(harness, "")

			assertEquals(setOf(SheetRows.PART), harness.sheetViewState.expandedKeys)
		}
}