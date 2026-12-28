package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorMode
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.workspace.spaces.keyformsheet.anyPopupOpen
import org.umamo.ui.workspace.spaces.parameters.ParametersPanelHarness
import org.umamo.ui.workspace.spaces.parameters.clickAt
import org.umamo.ui.workspace.spaces.parameters.clickMenuEntry
import org.umamo.ui.workspace.spaces.parameters.menuEntryPickable
import org.umamo.ui.workspace.spaces.parameters.popupShows
import org.umamo.ui.workspace.spaces.parameters.renameFieldOpen
import org.umamo.ui.workspace.spaces.parameters.secondaryClickAt
import org.umamo.ui.workspace.spaces.parameters.shownInOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A row's context menu: which entries each kind of row offers, and that every entry acts on the row, or on everything
 * selected when the row is one of several that are.
 */
@OptIn(ExperimentalTestApi::class)
class OutlinerMenuTest {
	/**
	 * A part offers Cut, Copy, Paste, Select Hierarchy, the two toggles, Rename, Add Warp Deformer, then Delete and
	 * Delete Hierarchy, in that order.
	 */
	@Test
	fun aPartsMenuListsEveryEntryInOrder() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)

			val entries =
				listOf(
					harness.text.cut,
					harness.text.copy,
					harness.text.paste,
					harness.text.selectHierarchy,
					harness.text.toggleVisibility,
					harness.text.toggleSelectable,
					harness.text.outlinerRename,
					harness.text.outlinerAddWarp,
					harness.text.outlinerDelete,
					harness.text.deleteHierarchy,
				)
			assertEquals(entries, shownInOrder(entries))
		}

	/** A drawable offers the visibility toggle and a single Delete: it has no hierarchy to delete. */
	@Test
	fun aDrawablesMenuHasASingleDelete() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)

			assertTrue(popupShows(harness.text.toggleVisibility))
			assertTrue(popupShows(harness.text.outlinerDelete))
			assertFalse(popupShows(harness.text.deleteHierarchy))
		}

	/** A deformer offers the visibility and selectability toggles and a single Delete. */
	@Test
	fun aDeformersMenuOffersVisibilityAndASingleDelete() =
		runComposeUiTest {
			val harness = mountOutliner()
			clickAt(slotPoint(harness.text.expand, harness.text.outlinerDeformers))

			secondaryClickAt(rowBox(OutlinerNames.ROOT_WARP).center)

			assertTrue(popupShows(harness.text.toggleVisibility))
			assertTrue(popupShows(harness.text.toggleSelectable))
			assertTrue(popupShows(harness.text.outlinerDelete))
			assertFalse(popupShows(harness.text.deleteHierarchy))

			clickMenuEntry(harness.text.toggleVisibility)

			assertFalse(deformerOf(harness, OutlinerIds.rootWarp).isVisible)
			assertTrue(deformerOf(harness, OutlinerIds.neck).isVisible, "the menu entry flips the one row")
		}

	/** A synthetic row names no entity, so it opens no menu. */
	@Test
	fun aSyntheticRowOpensNoMenu() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(harness.text.outlinerRoot).center)

			assertFalse(anyPopupOpen())
		}

	/** Select Hierarchy replaces the selection with the row's whole subtree, dispatched through the registry. */
	@Test
	fun selectHierarchySelectsTheSubtree() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.selectHierarchy)

			val selection = harness.session.selection.value
			assertEquals(
				setOf(
					SelectionTarget.Part(OutlinerIds.head),
					SelectionTarget.Drawable(OutlinerIds.eye),
					SelectionTarget.Part(OutlinerIds.hair),
					SelectionTarget.Drawable(OutlinerIds.bang),
				),
				selection.targets,
			)
			assertEquals(SelectionTarget.Part(OutlinerIds.head), selection.active)
		}

	/** Delete on a part ungroups it: its contents rise into its parent, in its place, as one undo step. */
	@Test
	fun deleteOnAPartUngroupsIt() =
		runComposeUiTest {
			val harness = mountOutliner()
			val cursorBefore = harness.historyCursor

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.outlinerDelete)

			val model = harness.session.model.value
			assertTrue(model.parts.none { part -> part.id == OutlinerIds.head })
			assertEquals(
				listOf(OrgChild.Drawable(OutlinerIds.eye), OrgChild.Part(OutlinerIds.hair), OrgChild.Drawable(OutlinerIds.loose), OrgChild.Part(OutlinerIds.limbs)),
				model.rootChildren,
			)
			assertEquals(cursorBefore + 1, harness.historyCursor)
		}

	/** Delete Hierarchy on a part removes the whole subtree. */
	@Test
	fun deleteHierarchyOnAPartRemovesTheSubtree() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.deleteHierarchy)

			val model = harness.session.model.value
			assertEquals(setOf(OutlinerIds.limbs), model.parts.map { part -> part.id }.toSet())
			assertEquals(setOf(OutlinerIds.loose, OutlinerIds.chest, OutlinerIds.hand), model.drawables.map { drawable -> drawable.id }.toSet())
			assertEquals(listOf(OrgChild.Drawable(OutlinerIds.loose), OrgChild.Part(OutlinerIds.limbs)), model.rootChildren)
		}

	/** Copy takes the row the menu is opened on and not the selection, and Paste goes to the row it is picked on. */
	@Test
	fun copyAndPasteActOnTheRow() =
		runComposeUiTest {
			val harness = mountOutliner(model = withAMeshOnTheEye())
			clickAt(slotPoint(harness.text.expand, OutlinerNames.HEAD))

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			assertTrue(popupShows(harness.text.copy) && popupShows(harness.text.paste))
			assertFalse(menuEntryPickable(harness.text.copy), "a drawable with no mesh is not copied")
			assertFalse(menuEntryPickable(harness.text.paste), "nothing was copied")
			clickMenuEntry(harness.text.selectHierarchy)
			harness.session.setSelection(Selection(setOf(SelectionTarget.Part(OutlinerIds.limbs)), SelectionTarget.Part(OutlinerIds.limbs)))
			waitForIdle()

			secondaryClickAt(rowBox(OutlinerNames.EYE).center)
			clickMenuEntry(harness.text.copy)
			assertEquals(setOf(SelectionTarget.Part(OutlinerIds.limbs)), harness.session.selection.value.targets, "the selection is left alone")

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			clickMenuEntry(harness.text.paste)

			assertEquals(
				listOf(OrgChild.Part(OutlinerIds.head), OrgChild.Drawable(OutlinerIds.loose), OrgChild.Drawable(DrawableId("eye_001")), OrgChild.Part(OutlinerIds.limbs)),
				harness.session.model.value.rootChildren,
			)
		}

	/** A deformer's row offers all three, and a paste picked on it does not go under it. */
	@Test
	fun aDeformersRowCopiesAndPastes() =
		runComposeUiTest {
			val harness = mountOutliner()
			clickAt(slotPoint(harness.text.expand, harness.text.outlinerDeformers))
			secondaryClickAt(rowBox(OutlinerNames.ROOT_WARP).center)
			clickMenuEntry(harness.text.copy)

			secondaryClickAt(rowBox(OutlinerNames.ROOT_WARP).center)
			assertTrue(menuEntryPickable(harness.text.cut) && menuEntryPickable(harness.text.copy) && menuEntryPickable(harness.text.paste))
			clickMenuEntry(harness.text.paste)

			val copy = assertNotNull(harness.session.model.value.deformers.singleOrNull { deformer -> deformer.id == DeformerId("root_warp_001") })
			assertNull(copy.parent, "beside the warp it was copied from")
		}

	/**
	 * Selects the eye and the Limbs part, with the part the active one, while the Loose row stays unselected.
	 *
	 * @param ParametersPanelHarness harness The mounted harness.
	 * @return Selection The selection.
	 */
	private fun ComposeUiTest.selectTheEyeAndTheLimbs(harness: ParametersPanelHarness): Selection {
		val limbs = SelectionTarget.Part(OutlinerIds.limbs)
		val selection = Selection(setOf(SelectionTarget.Drawable(OutlinerIds.eye), limbs), limbs)
		clickAt(slotPoint(harness.text.expand, OutlinerNames.HEAD))
		harness.session.setSelection(selection)
		waitForIdle()

		return selection
	}

	/** Cut on one of several selected rows takes them all, as Ctrl+X does, and puts them back with a paste. */
	@Test
	fun cutOnASelectedRowTakesEverySelectedOne() =
		runComposeUiTest {
			val harness = mountOutliner(model = withAMeshOnTheEye())
			selectTheEyeAndTheLimbs(harness)
			val cursorBefore = harness.historyCursor

			secondaryClickAt(rowBox(OutlinerNames.EYE).center)
			clickMenuEntry(harness.text.cut)

			val model = harness.session.model.value
			assertEquals(setOf(OutlinerIds.bang, OutlinerIds.loose), model.drawables.map { drawable -> drawable.id }.toSet(), "the part's drawables go with it")
			assertEquals(setOf(OutlinerIds.head, OutlinerIds.hair), model.parts.map { part -> part.id }.toSet())
			assertEquals(cursorBefore + 1, harness.historyCursor, "one undo step")
		}

	/** Delete ungroups the part and Delete Hierarchy, offered on the drawable's row for the part's sake, does not. */
	@Test
	fun deleteOnASelectedRowTakesEverySelectedOne() {
		for (hierarchy in listOf(false, true)) {
			runComposeUiTest {
				val harness = mountOutliner()
				selectTheEyeAndTheLimbs(harness)
				val cursorBefore = harness.historyCursor

				secondaryClickAt(rowBox(OutlinerNames.EYE).center)
				clickMenuEntry(if (hierarchy) harness.text.deleteHierarchy else harness.text.outlinerDelete)

				val limbsContents = listOf(OrgChild.Drawable(OutlinerIds.chest), OrgChild.Drawable(OutlinerIds.hand))
				val model = harness.session.model.value
				assertEquals(listOf(OrgChild.Part(OutlinerIds.head), OrgChild.Drawable(OutlinerIds.loose)) + if (hierarchy) emptyList() else limbsContents, model.rootChildren)
				assertTrue(model.drawables.none { drawable -> drawable.id == OutlinerIds.eye })
				assertEquals(if (hierarchy) 2 else 4, model.drawables.size)
				assertEquals(cursorBefore + 1, harness.historyCursor, "one undo step")
				assertTrue(harness.session.selection.value.isEmpty)
			}
		}
	}

	/** The toggles leave everything selected as the row clicked ends up, and Select Hierarchy takes every subtree. */
	@Test
	fun theTogglesAndSelectHierarchyOnASelectedRowTakeEverySelectedOne() =
		runComposeUiTest {
			val harness = mountOutliner()
			val selection = selectTheEyeAndTheLimbs(harness)
			val cursorBefore = harness.historyCursor

			secondaryClickAt(rowBox(OutlinerNames.EYE).center)
			clickMenuEntry(harness.text.toggleVisibility)
			secondaryClickAt(rowBox(OutlinerNames.EYE).center)
			clickMenuEntry(harness.text.toggleSelectable)

			assertFalse(drawableOf(harness, OutlinerIds.eye).isVisible || partOf(harness, OutlinerIds.limbs).isVisible)
			assertFalse(drawableOf(harness, OutlinerIds.eye).isSelectable || partOf(harness, OutlinerIds.limbs).isSelectable)
			assertEquals(cursorBefore + 2, harness.historyCursor, "each is one undo step")
			assertEquals(selection, harness.session.selection.value)

			secondaryClickAt(rowBox(OutlinerNames.EYE).center)
			clickMenuEntry(harness.text.selectHierarchy)

			assertEquals(selection.targets + setOf(SelectionTarget.Drawable(OutlinerIds.chest), SelectionTarget.Drawable(OutlinerIds.hand)), harness.session.selection.value.targets)
		}

	/** On a row that is not selected every entry is that row's, whatever else is selected. */
	@Test
	fun anUnselectedRowsEntriesLeaveTheSelectionAlone() =
		runComposeUiTest {
			val harness = mountOutliner()
			val selection = selectTheEyeAndTheLimbs(harness)

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			assertFalse(popupShows(harness.text.deleteHierarchy), "the selected part is not what the menu acts on")
			clickMenuEntry(harness.text.toggleVisibility)
			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			clickMenuEntry(harness.text.outlinerDelete)

			assertEquals(setOf(OutlinerIds.eye, OutlinerIds.bang, OutlinerIds.chest, OutlinerIds.hand), harness.session.model.value.drawables.map { drawable -> drawable.id }.toSet())
			assertTrue(drawableOf(harness, OutlinerIds.eye).isVisible && partOf(harness, OutlinerIds.limbs).isVisible)
			assertEquals(selection, harness.session.selection.value)
		}

	/** Rename from the menu opens the same inline field a double click does. */
	@Test
	fun renameFromTheMenuOpensTheField() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.outlinerRename)

			assertTrue(renameFieldOpen())
		}

	/** The menu's toggles act on the row alone: no Shift, so nothing under it is touched. */
	@Test
	fun theMenuTogglesActOnTheRowAlone() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.toggleVisibility)

			assertFalse(partOf(harness, OutlinerIds.head).isVisible)
			assertTrue(drawableOf(harness, OutlinerIds.eye).isVisible, "the drawable under it keeps its own flag")

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.toggleSelectable)

			assertFalse(partOf(harness, OutlinerIds.head).isSelectable)
			assertTrue(drawableOf(harness, OutlinerIds.eye).isSelectable)
		}

	/**
	 * Add Warp Deformer reads the session as the menu opens, not as the row last composed: a row that a selection
	 * made elsewhere leaves alone still offers it enabled for that selection, and a row the mode switch leaves alone
	 * stops listing it outside Object mode.
	 */
	@Test
	fun createWarpReadsTheSessionAsTheMenuOpens() =
		runComposeUiTest {
			val harness = mountOutliner(model = withAMeshOnTheEye())

			// The Loose row composed with nothing selected, and selecting the eye recomposes nothing on it.
			harness.session.setSelection(Selection(setOf(SelectionTarget.Drawable(OutlinerIds.eye)), SelectionTarget.Drawable(OutlinerIds.eye)))
			waitForIdle()
			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			clickMenuEntry(harness.text.outlinerAddWarp)

			val created = assertNotNull(harness.session.model.value.deformers.firstOrNull { deformer -> deformer.name == "Warp" }, "the entry was enabled and wrapped the eye")
			assertEquals(created.id, drawableOf(harness, OutlinerIds.eye).parentDeformerId)

			harness.session.setMode(EditorMode.Edit)
			waitForIdle()
			assertEquals(EditorMode.Edit, harness.session.mode.value)
			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)

			assertTrue(popupShows(harness.text.outlinerRename), "the menu is open")
			assertFalse(popupShows(harness.text.outlinerAddWarp), "Edit mode does not list it")
		}

	/**
	 * The fixture model with a triangle mesh on the eye, so a warp can wrap it.
	 *
	 * @return PuppetModel The model.
	 */
	private fun withAMeshOnTheEye(): PuppetModel {
		val base = outlinerFixtureModel()
		val triangle = floatArrayOf(100f, 100f, 140f, 100f, 140f, 140f)

		return base.copy(
			drawables = base.drawables.map { drawable -> if (drawable.id == OutlinerIds.eye) drawable.copy(mesh = DrawableMesh(triangle, triangle, FloatArray(triangle.size), intArrayOf(0, 1, 2))) else drawable },
		)
	}
}