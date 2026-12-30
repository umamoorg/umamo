package org.umamo.ui.workspace.spaces.keyformsheet

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.TrackKeyRef
import org.umamo.edit.change.ParameterChange
import org.umamo.ui.action.formatAccelerator
import org.umamo.ui.action.parseKeyChord
import org.umamo.ui.model.clipboard.ClipboardContent
import org.umamo.ui.workspace.spaces.parameters.PanelIds
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.clickAt
import org.umamo.ui.workspace.spaces.parameters.clickMenuEntry
import org.umamo.ui.workspace.spaces.parameters.menuEntryPickable
import org.umamo.ui.workspace.spaces.parameters.popupShows
import org.umamo.ui.workspace.spaces.parameters.secondaryClickAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Verifies keyform sheet lane and group-label context menus. */
@OptIn(ExperimentalTestApi::class)
class KeyformSheetMenuTest {
	/** On empty track the lane's menu offers Insert, which adds a key where the menu was opened, as one step. */
	@Test
	fun theLaneMenuInsertsAKeyWhereItWasOpened() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			val cursorBefore = harness.historyCursor

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 2.5f))
			assertFalse(popupShows(harness.text.keyformDelete), "empty track has no key to delete")
			clickMenuEntry(harness.text.keyformInsert)

			assertKeysNear(listOf(-5f, 0f, 2.5f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX), "a key at the spot")
			assertEquals(cursorBefore + 1, harness.historyCursor)
		}

	/** Deleting a mark removes it and renumbers remaining selected keys. */
	@Test
	fun theLaneMenuDeletesTheKeyUnderThePointer() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 5f))
			val cursorBefore = harness.historyCursor

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))
			assertFalse(popupShows(harness.text.keyformInsert), "a key's own spot is taken")
			clickMenuEntry(harness.text.keyformDelete)

			assertEquals(listOf(-5f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 1)), harness.session.keySelection.value, "still the key at 5")
			assertEquals(cursorBefore + 1, harness.historyCursor)
		}

	/** A summary mark's Delete removes every key it stands for, and renumbers the selection around them. */
	@Test
	fun aSummaryMenuDeletesEveryKeyItStandsFor() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			clickAt(lanePoint(harness, SheetRows.DRAWABLE, PanelIds.bodyX, 5f))
			val cursorBefore = harness.historyCursor

			secondaryClickAt(lanePoint(harness, SheetRows.DRAWABLE, PanelIds.bodyX, 0f))
			assertFalse(popupShows(harness.text.keyformInsert), "a folded group cannot say which track a new key goes on")
			clickMenuEntry(harness.text.keyformDelete)

			assertEquals(listOf(-5f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(listOf(5f, 8f), opacityKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(
				setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 1), TrackKeyRef(PanelIds.bodyX, SheetRows.OPACITY, 0)),
				harness.session.keySelection.value,
				"the keys at 5 stay selected under their new ordinals",
			)
			assertEquals(cursorBefore + 1, harness.historyCursor)
		}

	/** A selected mark's Copy, Cut, and Delete take every selected key, on whichever track it is, as one step. */
	@Test
	fun aSelectedMarksMenuTakesEverySelectedKey() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			val modelBefore = harness.session.model.value
			val selected = setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 1), TrackKeyRef(PanelIds.bodyX, SheetRows.OPACITY, 1))
			runOnIdle { harness.session.setKeySelection(selected) }

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))
			clickMenuEntry(harness.text.copy)
			assertEquals(mapOf(SheetRows.GEOMETRY to listOf(0f), SheetRows.OPACITY to listOf(5f)), copiedValuesByRow(harness))
			assertEquals(selected, harness.session.keySelection.value)

			for (label in listOf(harness.text.cut, harness.text.keyformDelete)) {
				val cursorBefore = harness.historyCursor
				secondaryClickAt(lanePoint(harness, SheetRows.OPACITY, PanelIds.bodyX, 5f))
				clickMenuEntry(label)

				assertEquals(listOf(-5f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX), label)
				assertEquals(listOf(0f, 8f), opacityKeysOf(harness, PanelIds.drawable, PanelIds.bodyX), label)
				assertEquals(emptySet(), harness.session.keySelection.value, label)
				assertEquals(cursorBefore + 1, harness.historyCursor, label)

				runOnIdle { harness.session.undo() }
				waitForIdle()
				assertSame(modelBefore, harness.session.model.value)
				assertEquals(selected, harness.session.keySelection.value)
			}
		}

	/** A summary mark with only some of its keys selected is not selected, so its menu takes its own keys. */
	@Test
	fun aPartlySelectedSummarysMenuTakesItsOwnKeys() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			val selected = setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 0), TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 1), TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 2))
			runOnIdle { harness.session.setKeySelection(selected) }

			secondaryClickAt(lanePoint(harness, SheetRows.DRAWABLE, PanelIds.bodyX, 5f))
			assertTrue(popupShows(harness.text.keyformDelete))
			clickMenuEntry(harness.text.copy)

			assertEquals(mapOf(SheetRows.GEOMETRY to listOf(5f), SheetRows.OPACITY to listOf(5f)), copiedValuesByRow(harness))

			runOnIdle { harness.session.setKeySelection(selected + TrackKeyRef(PanelIds.bodyX, SheetRows.OPACITY, 1)) }
			secondaryClickAt(lanePoint(harness, SheetRows.DRAWABLE, PanelIds.bodyX, 5f))
			clickMenuEntry(harness.text.copy)

			assertEquals(mapOf(SheetRows.GEOMETRY to listOf(-5f, 0f, 5f), SheetRows.OPACITY to listOf(5f)), copiedValuesByRow(harness), "wholly selected, it takes the selection")
		}

	/** Clipboard actions on an unselected mark operate on that key alone; Paste lands at the playhead. */
	@Test
	fun anUnselectedMarksClipboardRowsActOnTheClickedKeyAlone() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 5f))
			val selected = harness.session.keySelection.value

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))
			assertFalse(menuEntryPickable(harness.text.paste), "nothing was copied")
			clickMenuEntry(harness.text.copy)
			assertEquals(listOf(0f), copiedValues(harness))
			assertEquals(selected, harness.session.keySelection.value)

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, -5f))
			clickMenuEntry(harness.text.cut)
			assertEquals(listOf(-5f), copiedValues(harness))
			assertEquals(listOf(0f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 1)), harness.session.keySelection.value, "the key at 5 stays selected under its new ordinal")

			runOnIdle { harness.session.commitPose(ParameterChange.SetValue(listOf(PanelIds.bodyX)), harness.session.pose.value + (PanelIds.bodyX to 8f)) }
			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))
			clickMenuEntry(harness.text.paste)
			assertEquals(listOf(0f, 5f, 8f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 2)), harness.session.keySelection.value)
		}

	/** The clipboard rows show their shortcuts on every mark, selected or not. */
	@Test
	fun theClipboardShortcutsShowOnEveryMark() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX), chords = mapOf("primary+KeyC" to "edit.copy"))
			val copyChord = formatAccelerator(parseKeyChord("primary+KeyC")!!)
			runOnIdle { harness.session.setKeySelection(setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 1), TrackKeyRef(PanelIds.bodyX, SheetRows.OPACITY, 1))) }

			for (value in listOf(0f, -5f)) {
				secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, value))
				assertTrue(popupShows(copyChord), "the key at $value")
				clickMenuEntry(harness.text.copy)
			}

			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			secondaryClickAt(lanePoint(harness, SheetRows.DRAWABLE, PanelIds.bodyX, 5f))
			assertTrue(popupShows(copyChord), "a summary mark")
		}

	/** A folded group's summary mark copies every key it stands for. */
	@Test
	fun aSummaryMarksCopyTakesEveryKeyItStandsFor() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))

			secondaryClickAt(lanePoint(harness, SheetRows.DRAWABLE, PanelIds.bodyX, 5f))
			clickMenuEntry(harness.text.copy)

			val copied = assertIs<ClipboardContent.Keys>(harness.clipboard.content).keys.keys
			assertEquals(listOf(SheetRows.GEOMETRY, SheetRows.OPACITY), copied.map { keys -> sheetRowKeyOf(keys.track) })
			assertEquals(listOf(listOf(5f), listOf(5f)), copied.map { keys -> keys.values })
		}

	/** Empty track offers only Paste, placing keys at the playhead. */
	@Test
	fun emptyTrackOffersPasteAlone() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, -5f))
			runOnIdle { harness.registry.invoke("edit.copy") }
			runOnIdle { harness.session.commitPose(ParameterChange.SetValue(listOf(PanelIds.bodyX)), harness.session.pose.value + (PanelIds.bodyX to 8f)) }

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 2.5f))
			assertFalse(popupShows(harness.text.cut) || popupShows(harness.text.copy))
			clickMenuEntry(harness.text.paste)

			assertEquals(listOf(-5f, 0f, 5f, 8f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
		}

	/** In Edit mode, clipboard rows are shown but disabled. */
	@Test
	fun inEditModeTheClipboardRowsAreGrayed() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))
			runOnIdle { harness.registry.invoke("edit.copy") }
			runOnIdle { harness.enterEditMode() }
			waitForIdle()

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))

			for (label in listOf(harness.text.cut, harness.text.copy, harness.text.paste)) {
				assertTrue(popupShows(label) && !menuEntryPickable(label), label)
			}
		}

	/** Selected-mark menu rows are also disabled in Edit mode. */
	@Test
	fun inEditModeASelectedMarksRowsAreGrayed() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			runOnIdle { harness.session.setKeySelection(setOf(TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 0), TrackKeyRef(PanelIds.bodyX, SheetRows.GEOMETRY, 1))) }
			runOnIdle { harness.enterEditMode() }
			waitForIdle()

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))

			for (label in listOf(harness.text.cut, harness.text.copy, harness.text.keyformDelete)) {
				assertTrue(popupShows(label) && !menuEntryPickable(label), label)
			}
		}

	/** In Edit mode, Insert is shown disabled and makes no change. */
	@Test
	fun inEditModeTheLaneMenusInsertAddsNoKey() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			runOnIdle { harness.enterEditMode() }
			waitForIdle()
			val cursorBefore = harness.historyCursor

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 2.5f))
			assertTrue(popupShows(harness.text.keyformInsert), "the entry is still offered")
			clickMenuEntry(harness.text.keyformInsert)

			assertEquals(listOf(-5f, 0f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(cursorBefore, harness.historyCursor)
		}

	/** In Edit mode, Delete is shown disabled and makes no change. */
	@Test
	fun inEditModeTheLaneMenusDeleteRemovesNoKey() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			runOnIdle { harness.enterEditMode() }
			waitForIdle()
			val cursorBefore = harness.historyCursor

			secondaryClickAt(lanePoint(harness, SheetRows.GEOMETRY, PanelIds.bodyX, 0f))
			assertTrue(popupShows(harness.text.keyformDelete), "the entry is still offered")
			clickMenuEntry(harness.text.keyformDelete)

			assertEquals(listOf(-5f, 0f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(cursorBefore, harness.historyCursor)
		}

	/** In Edit mode, summary mark Delete is disabled because it calls the session directly without command gating. */
	@Test
	fun inEditModeASummaryMenusDeleteRemovesNoKey() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))
			clickAt(chevronPoint(harness, SheetRows.DRAWABLE))
			runOnIdle { harness.enterEditMode() }
			waitForIdle()
			val cursorBefore = harness.historyCursor

			secondaryClickAt(lanePoint(harness, SheetRows.DRAWABLE, PanelIds.bodyX, 0f))
			assertTrue(popupShows(harness.text.keyformDelete), "the entry is still offered")
			clickMenuEntry(harness.text.keyformDelete)

			assertEquals(listOf(-5f, 0f, 5f), geometryKeysOf(harness, PanelIds.drawable, PanelIds.bodyX))
			assertEquals(cursorBefore, harness.historyCursor)
		}

	/** A group row's label offers to select what it names: a drawable. */
	@Test
	fun aDrawableGroupsLabelSelectsTheDrawable() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))

			secondaryClickAt(labelPoint(harness, SheetRows.DRAWABLE))
			clickMenuEntry(harness.text.selectDrawable)

			val target = SelectionTarget.Drawable(PanelIds.drawable)
			assertEquals(Selection(setOf(target), target), harness.session.selection.value)
		}

	/** A group row's label offers to select what it names: a part. */
	@Test
	fun aPartGroupsLabelSelectsThePart() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))

			secondaryClickAt(labelPoint(harness, SheetRows.PART))
			assertTrue(popupShows(harness.text.selectPart), "the entry names the owner's kind")
			clickMenuEntry(harness.text.selectPart)

			val target = SelectionTarget.Part(SheetIds.part)
			assertEquals(Selection(setOf(target), target), harness.session.selection.value)
		}

	/** Track rows represent properties rather than rig entities and open no label menu. */
	@Test
	fun aTracksLabelOpensNoMenu() =
		runComposeUiTest {
			val harness = mountSheet(listOf(PanelIds.bodyX))

			secondaryClickAt(labelPoint(harness, SheetRows.GEOMETRY))

			assertFalse(anyPopupOpen())
		}

	/**
	 * Where the one copied track's keys are.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 * @return List<Float> The values.
	 */
	private fun copiedValues(harness: ParametersPanelHarness): List<Float> = copiedValuesByRow(harness).values.single()

	/**
	 * Where the copied keys are on each track.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 * @return Map<String, List<Float>> The values, by the track's row.
	 */
	private fun copiedValuesByRow(harness: ParametersPanelHarness): Map<String, List<Float>> =
		assertIs<ClipboardContent.Keys>(harness.clipboard.content).keys.keys.associate { keys -> sheetRowKeyOf(keys.track) to keys.values }
}