package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.duplicateSelectedObjects
import org.umamo.ui.workspace.PickKind
import org.umamo.ui.workspace.spaces.parameters.PANEL_OUTLINER_HEIGHT_SCROLLING
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.clickAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins reveal-on-select behavior so a selection made elsewhere opens the row's ancestors and scrolls only as far as
 * shows the row whole, a click inside the outliner never scrolls the list, and clearing a search reveals
 * the active row again so a row picked out of the results is not stranded behind a branch that closes.
 *
 * Every case mounts the outliner short enough that the list can scroll, so a case that expects the list to
 * hold its place would fail if the reveal scrolled.
 */
@OptIn(ExperimentalTestApi::class)
class OutlinerRevealTest {
	private val bang = SelectionTarget.Drawable(OutlinerIds.bang)

	/** A selection from outside opens every ancestor of the row and brings it into view. */
	@Test
	fun aSelectionFromOutsideRevealsItsRow() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			assertFalse(outlinerShows(OutlinerNames.BANG), "the row starts under two closed branches")

			runOnIdle { harness.session.setSelection(Selection(setOf(bang), bang)) }
			waitForIdle()

			assertTrue(harness.outlinerViewState.isOpen(OutlinerRowKeys.HEAD))
			assertTrue(harness.outlinerViewState.isOpen(OutlinerRowKeys.HAIR))
			assertTrue(outlinerDisplays(OutlinerNames.BANG))
			assertFalse(outlinerDisplays(harness.text.outlinerRoot), "the list scrolled to reach the row")
			assertEquals(
				mapOf(OutlinerRowKeys.HEAD to true, OutlinerRowKeys.HAIR to true),
				harness.outlinerViewState.expanded.toMap(),
				"only the closed branches had a fold written",
			)
		}

	/**
	 * A relation pick resolved from a row changes no selection, so it leaves the reveal as it was: the
	 * next selection made elsewhere is revealed.
	 */
	@Test
	fun aSelectionFromOutsideIsRevealedAfterAResolvedPick() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			runOnIdle { harness.relationPick.arm(setOf(PickKind.Part)) {} }
			clickAt(rowBox(OutlinerNames.HEAD).center)
			assertTrue(harness.session.selection.value.isEmpty, "the pick took the click")

			runOnIdle { harness.session.setSelection(Selection(setOf(bang), bang)) }
			waitForIdle()

			assertTrue(harness.outlinerViewState.isOpen(OutlinerRowKeys.HAIR))
			assertTrue(outlinerDisplays(OutlinerNames.BANG))
		}

	/**
	 * A click on the row that is active already changes no selection either, and the next selection made
	 * elsewhere is revealed.
	 */
	@Test
	fun aSelectionFromOutsideIsRevealedAfterAClickOnTheActiveRow() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			clickAt(rowBox(OutlinerNames.HEAD).center)
			clickAt(rowBox(OutlinerNames.HEAD).center)

			runOnIdle { harness.session.setSelection(Selection(setOf(bang), bang)) }
			waitForIdle()

			assertTrue(harness.outlinerViewState.isOpen(OutlinerRowKeys.HAIR))
			assertTrue(outlinerDisplays(OutlinerNames.BANG))
		}

	/** A selection from outside whose row is on screen whole already leaves the list where it is. */
	@Test
	fun aSelectionFromOutsideOfARowOnScreenDoesNotScroll() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			openBranches(harness, OutlinerRowKeys.HEAD, OutlinerRowKeys.HAIR)
			val rootTop = rootRowTop(harness)
			val eye = SelectionTarget.Drawable(OutlinerIds.eye)

			runOnIdle { harness.session.setSelection(Selection(setOf(eye), eye)) }
			waitForIdle()

			assertTrue(outlinerDisplays(harness.text.outlinerRoot), "the list held its place")
			assertEquals(rootTop, rootRowTop(harness))
		}

	/**
	 * A reveal that opens a branch leaves the list where it is when the row it opens lands on screen: where
	 * the row sits is read once the list has laid the opened rows out.
	 */
	@Test
	fun aRevealThatOpensABranchOntoTheScreenDoesNotScroll() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			val rootTop = rootRowTop(harness)
			val eye = SelectionTarget.Drawable(OutlinerIds.eye)

			runOnIdle { harness.session.setSelection(Selection(setOf(eye), eye)) }
			waitForIdle()

			assertTrue(harness.outlinerViewState.isOpen(OutlinerRowKeys.HEAD))
			assertTrue(outlinerDisplays(OutlinerNames.EYE))
			assertTrue(outlinerDisplays(harness.text.outlinerRoot), "the list held its place")
			assertEquals(rootTop, rootRowTop(harness))
		}

	/** A selection from outside whose row the viewport cuts off scrolls only as far as shows the row whole. */
	@Test
	fun aRowTheViewportCutsOffScrollsOnlyIntoView() =
		runComposeUiTest {
			val harness = mountOutliner(height = OUTLINER_ROW_HEIGHT * 5.5f)
			// Puppet, Deformers, Head, Eye, and Hair show whole, and Loose half under the bottom edge.
			openBranches(harness, OutlinerRowKeys.HEAD)
			val rootTop = rootRowTop(harness)
			val loose = SelectionTarget.Drawable(OutlinerIds.loose)

			runOnIdle { harness.session.setSelection(Selection(setOf(loose), loose)) }
			waitForIdle()

			val halfRow = with(density) { (OUTLINER_ROW_HEIGHT / 2).toPx() }
			assertTrue(outlinerDisplays(harness.text.outlinerRoot), "the list moved by half a row, not to the row")
			assertEquals(rootTop - halfRow, rootRowTop(harness), 1f)
			assertEquals(outlinerBox().bottom, rowBox(OutlinerNames.LOOSE).bottom, 1f, "the row shows whole")
		}

	/**
	 * Adding an item from outside selects a row already on screen, and undoing it hands the selection back
	 * to a row that never left the screen: the list holds its place through both.
	 */
	@Test
	fun undoingAnAdditionDoesNotScrollToTheRestoredRow() =
		runComposeUiTest {
			val harness = mountOutliner(height = OUTLINER_ROW_HEIGHT * 6)
			// Puppet, Deformers, Root Warp, Neck, Head, and Eye show, with four rows below them.
			openBranches(harness, OutlinerRowKeys.DEFORMERS, OutlinerRowKeys.ROOT_WARP, OutlinerRowKeys.HEAD, OutlinerRowKeys.HAIR)
			clickAt(rowBox(OutlinerNames.NECK).center)
			val neck = SelectionTarget.Deformer(OutlinerIds.neck)
			assertEquals(neck, harness.session.selection.value.active)
			val rootTop = rootRowTop(harness)

			val copies = runOnIdle { harness.session.duplicateSelectedObjects() }
			waitForIdle()
			assertEquals(1, copies.size, "the fixture's Neck is duplicated")
			assertEquals(copies.single(), harness.session.selection.value.active)
			assertTrue(outlinerDisplays(harness.text.outlinerRoot), "the addition left the list where it was")
			assertEquals(rootTop, rootRowTop(harness))

			runOnIdle { harness.session.undo() }
			waitForIdle()
			assertEquals(neck, harness.session.selection.value.active)
			assertTrue(outlinerDisplays(harness.text.outlinerRoot), "the undo left the list where it was")
			assertEquals(rootTop, rootRowTop(harness))
		}

	/** A reveal of a row whose branches are all open records no fold: the root is open by default. */
	@Test
	fun aRevealRecordsNoFoldForAnOpenBranch() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			val loose = SelectionTarget.Drawable(OutlinerIds.loose)

			runOnIdle { harness.session.setSelection(Selection(setOf(loose), loose)) }
			waitForIdle()

			assertTrue(harness.outlinerViewState.expanded.isEmpty())
			assertTrue(outlinerDisplays(OutlinerNames.LOOSE))
		}

	/** A click inside the outliner selects without scrolling, so the list does not jump under the pointer. */
	@Test
	fun aClickInsideDoesNotScroll() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			runOnIdle {
				harness.outlinerViewState.expanded[OutlinerRowKeys.HEAD] = true
				harness.outlinerViewState.expanded[OutlinerRowKeys.HAIR] = true
			}
			waitForIdle()
			assertTrue(outlinerDisplays(OutlinerNames.HAIR), "the clicked row is the last one on screen")

			clickAt(rowBox(OutlinerNames.HAIR).center)

			assertTrue(SelectionTarget.Part(OutlinerIds.hair) in harness.session.selection.value.targets)
			assertTrue(outlinerDisplays(harness.text.outlinerRoot), "the list held its place")
		}

	/** Clearing the search reveals the active row, whose branches would otherwise close over it. */
	@Test
	fun clearingTheSearchRevealsTheActiveRow() =
		runComposeUiTest {
			val harness = mountOutliner(height = PANEL_OUTLINER_HEIGHT_SCROLLING)
			runOnIdle { harness.outlinerViewState.query = OutlinerNames.BANG }
			waitForIdle()
			clickAt(rowBox(OutlinerNames.BANG).center)
			assertFalse(harness.outlinerViewState.isOpen(OutlinerRowKeys.HEAD), "a search opens branches without writing folds")

			runOnIdle { harness.outlinerViewState.query = "" }
			waitForIdle()

			assertTrue(harness.outlinerViewState.isOpen(OutlinerRowKeys.HEAD))
			assertTrue(harness.outlinerViewState.isOpen(OutlinerRowKeys.HAIR))
			assertTrue(outlinerDisplays(OutlinerNames.BANG))
		}

	/**
	 * Opens branches the way a click on their chevrons would, before the case begins.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 * @param String                 keys    The node ids of the branches to open.
	 */
	private fun ComposeUiTest.openBranches(harness: ParametersPanelHarness, vararg keys: String) {
		runOnIdle { keys.forEach { key -> harness.outlinerViewState.expanded[key] = true } }
		waitForIdle()
	}

	/**
	 * Where the puppet root row's label sits, which moves exactly as far as the list scrolls.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 * @return Float The label's top, in the panel body's pixels.
	 */
	private fun ComposeUiTest.rootRowTop(harness: ParametersPanelHarness): Float = outlinerBoundsOfText(harness.text.outlinerRoot).top
}