package org.umamo.ui.workspace.spaces.outliner

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorMode
import org.umamo.edit.OperatorParameter
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.structure.BoneCreationParameterKeys
import org.umamo.edit.structure.WarpCreationParameterKeys
import org.umamo.edit.withParameter
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.PuppetModel
import org.umamo.ui.action.formatAccelerator
import org.umamo.ui.action.parseKeyChord
import org.umamo.ui.workspace.spaces.keyformsheet.anyPopupOpen
import org.umamo.ui.workspace.spaces.parameters.PANEL_OUTLINER_TAG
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Verifies outliner row context menu items and single-row versus multi-selection behavior. */
@OptIn(ExperimentalTestApi::class)
class OutlinerMenuTest {
	/** Part context menu lists its entries in declared order. */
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
					harness.text.expandHierarchy,
					harness.text.collapseHierarchy,
					harness.text.toggleVisibility,
					harness.text.toggleSelectable,
					harness.text.outlinerRename,
					harness.text.outlinerAddBone,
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

	/** Synthetic rows represent no model entity, so all their menu does is fold. */
	@Test
	fun aSyntheticRowsMenuOnlyFolds() =
		runComposeUiTest {
			val harness = mountOutliner()

			for (row in listOf(harness.text.outlinerRoot, harness.text.outlinerDeformers)) {
				secondaryClickAt(rowBox(row).center)

				assertTrue(menuEntryPickable(harness.text.expandHierarchy), row)
				assertFalse(popupShows(harness.text.selectHierarchy), row)
				assertFalse(popupShows(harness.text.outlinerDelete), row)
				clickMenuEntry(harness.text.collapseHierarchy)
				assertFalse(anyPopupOpen())
			}
		}

	/** Expand Hierarchy opens the row and every branch under it, and Collapse Hierarchy closes them all again. */
	@Test
	fun expandAndCollapseHierarchyFoldEverythingUnderTheRow() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.expandHierarchy)

			assertTrue(outlinerShows(OutlinerNames.BANG), "a branch inside the row opens too")
			assertFalse(outlinerShows(OutlinerNames.CHEST), "a row beside it is left alone")

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.collapseHierarchy)
			assertFalse(outlinerShows(OutlinerNames.EYE))
			clickAt(slotPoint(harness.text.expand, OutlinerNames.HEAD))
			assertTrue(outlinerShows(OutlinerNames.HAIR))
			assertFalse(outlinerShows(OutlinerNames.BANG), "the branch inside it was closed as well")

			secondaryClickAt(rowBox(harness.text.outlinerDeformers).center)
			clickMenuEntry(harness.text.expandHierarchy)
			assertTrue(outlinerShows(OutlinerNames.NECK))
		}

	/** Collapsing the root closes every branch and leaves the root itself open. */
	@Test
	fun collapsingTheRootKeepsItOpen() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(harness.text.outlinerRoot).center)
			clickMenuEntry(harness.text.expandHierarchy)
			assertTrue(listOf(OutlinerNames.NECK, OutlinerNames.BANG, OutlinerNames.HAND).all { name -> outlinerShows(name) })

			secondaryClickAt(rowBox(harness.text.outlinerRoot).center)
			clickMenuEntry(harness.text.collapseHierarchy)

			assertTrue(listOf(harness.text.outlinerDeformers, OutlinerNames.HEAD, OutlinerNames.LIMBS).all { name -> outlinerShows(name) })
			assertFalse(listOf(OutlinerNames.ROOT_WARP, OutlinerNames.EYE, OutlinerNames.HAND).any { name -> outlinerShows(name) })
		}

	/** On a selected row the fold entries take every selected one; with no argument the commands do the same. */
	@Test
	fun theFoldsTakeEverySelectedRow() =
		runComposeUiTest {
			val harness = mountOutliner()
			val limbs = SelectionTarget.Part(OutlinerIds.limbs)
			harness.session.setSelection(Selection(setOf(SelectionTarget.Part(OutlinerIds.head), limbs), limbs))
			waitForIdle()

			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			clickMenuEntry(harness.text.expandHierarchy)
			assertTrue(outlinerShows(OutlinerNames.BANG) && outlinerShows(OutlinerNames.HAND))

			harness.registry.invoke("outliner.collapseHierarchy")
			waitForIdle()
			assertFalse(outlinerShows(OutlinerNames.EYE) || outlinerShows(OutlinerNames.HAND))

			harness.session.setSelection(Selection())
			harness.registry.invoke("outliner.expandHierarchy")
			waitForIdle()
			assertTrue(outlinerShows(OutlinerNames.NECK) && outlinerShows(OutlinerNames.HAND), "with nothing selected they take the whole tree")
		}

	/** A row with nothing under it has nothing to fold, and a search shows every branch open. */
	@Test
	fun theFoldsAreGrayedWithNothingToFold() =
		runComposeUiTest {
			val harness = mountOutliner()

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			assertTrue(popupShows(harness.text.expandHierarchy))
			assertFalse(menuEntryPickable(harness.text.expandHierarchy) || menuEntryPickable(harness.text.collapseHierarchy))
			clickMenuEntry(harness.text.toggleSelectable)

			harness.outlinerViewState.query = "a"
			waitForIdle()
			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			assertTrue(popupShows(harness.text.expandHierarchy))
			assertFalse(menuEntryPickable(harness.text.expandHierarchy) || menuEntryPickable(harness.text.collapseHierarchy))
			assertTrue(harness.outlinerViewState.expanded.isEmpty(), "nothing was folded")
		}

	/** The clipboard and Delete show their shortcuts on every row, whatever is selected. */
	@Test
	fun theShortcutsShowOnEveryRow() =
		runComposeUiTest {
			val harness = mountOutliner(chords = mapOf("primary+KeyC" to "edit.copy", "KeyX" to "object.delete"))
			val copyChord = formatAccelerator(parseKeyChord("primary+KeyC")!!)
			val deleteChord = formatAccelerator(parseKeyChord("KeyX")!!)
			val loose = SelectionTarget.Drawable(OutlinerIds.loose)
			val head = SelectionTarget.Part(OutlinerIds.head)
			val shortcutsOn = { rowName: String ->
				secondaryClickAt(rowBox(rowName).center)
				assertTrue(popupShows(harness.text.copy) && popupShows(harness.text.outlinerDelete))
				val shown = listOf(copyChord, deleteChord).filter { chord -> popupShows(chord) }
				clickMenuEntry(harness.text.toggleSelectable)

				shown
			}

			for (selection in listOf(Selection(), Selection(setOf(loose), loose), Selection(setOf(head), head), Selection(setOf(loose, head), head))) {
				harness.session.setSelection(selection)
				waitForIdle()

				assertEquals(listOf(copyChord, deleteChord), shortcutsOn(OutlinerNames.LOOSE), "a drawable's row with $selection")
				assertEquals(listOf(copyChord, deleteChord), shortcutsOn(OutlinerNames.HEAD), "a part's row with $selection")
			}
		}

	/** Delete works on a row in Edit mode, where the chord deletes no object. */
	@Test
	fun deleteDeletesTheRowInEditMode() =
		runComposeUiTest {
			val harness = mountOutliner(model = withAMeshOnTheEye(), chords = mapOf("KeyX" to "object.delete"))
			val eye = SelectionTarget.Drawable(OutlinerIds.eye)
			harness.session.setSelection(Selection(setOf(eye), eye))
			harness.session.setMode(EditorMode.Edit)
			waitForIdle()
			assertEquals(EditorMode.Edit, harness.session.mode.value)
			assertFalse(assertNotNull(harness.registry["object.delete"]).isAvailable())

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			assertTrue(popupShows(formatAccelerator(parseKeyChord("KeyX")!!)))
			clickMenuEntry(harness.text.outlinerDelete)

			assertTrue(harness.session.model.value.drawables.none { drawable -> drawable.id == OutlinerIds.loose })
		}

	/** Delete on a selected row deletes it, as one step. */
	@Test
	fun deleteOnTheSelectedRowDeletesIt() =
		runComposeUiTest {
			val harness = mountOutliner()
			val loose = SelectionTarget.Drawable(OutlinerIds.loose)
			harness.session.setSelection(Selection(setOf(loose), loose))
			waitForIdle()
			val cursorBefore = harness.historyCursor

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			clickMenuEntry(harness.text.outlinerDelete)

			assertTrue(harness.session.model.value.drawables.none { drawable -> drawable.id == OutlinerIds.loose })
			assertEquals(cursorBefore + 1, harness.historyCursor)
		}

	/** A row outside the selection is outlined, not filled, while its menu is open, and only then. */
	@Test
	fun theRowAMenuIsOpenOnIsOutlined() =
		runComposeUiTest {
			val harness = mountOutliner()
			val limbs = SelectionTarget.Part(OutlinerIds.limbs)
			harness.session.setSelection(Selection(setOf(limbs), limbs))
			waitForIdle()
			val outlineOfASelectedRow = rowColorAt(OutlinerNames.LIMBS, insetPixels = 0)
			val fillOfASelectedRow = rowColorAt(OutlinerNames.LIMBS, insetPixels = 3)
			assertNotEquals(outlineOfASelectedRow, rowColorAt(OutlinerNames.LOOSE, insetPixels = 0))

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			assertEquals(outlineOfASelectedRow, rowColorAt(OutlinerNames.LOOSE, insetPixels = 0))
			assertNotEquals(fillOfASelectedRow, rowColorAt(OutlinerNames.LOOSE, insetPixels = 3))

			clickMenuEntry(harness.text.toggleSelectable)
			assertNotEquals(outlineOfASelectedRow, rowColorAt(OutlinerNames.LOOSE, insetPixels = 0))
		}

	/**
	 * The color drawn at mid-height of the row labelled [name], in from the left edge of its band.
	 *
	 * @param String name        The row's label.
	 * @param Int    insetPixels How far in from the band's edge, 0 for the outline itself.
	 * @return Int The color, as ARGB.
	 */
	private fun ComposeUiTest.rowColorAt(name: String, insetPixels: Int): Int {
		val outliner = outlinerBox()
		val x = with(density) { OUTLINER_ROW_BAND_INSET.toPx() }.toInt() + insetPixels
		val y = (rowBox(name).center.y - outliner.top).toInt()

		return onNodeWithTag(PANEL_OUTLINER_TAG).captureToImage().toPixelMap()[x, y].toArgb()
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

	/** Delete ungroups a part, hoisting its children into its parent as one undo step. */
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

	/** Copy acts on the clicked row without modifying selection; Paste inserts at the clicked row. */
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

	/** Deformers offer Cut, Copy, and Paste; pasting on a deformer inserts as a sibling. */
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

	/** Cut on a selected row removes all selected rows as one undo step. */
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

	/** Delete ungroups selected parts while Delete Hierarchy removes their subtrees. */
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

	/** Visibility, selectability, and Select Hierarchy act on all selected rows when invoked on a selected row. */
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

	/** Context menu actions on an unselected row leave the current selection unchanged. */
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

	/** Context menu toggles affect only the target row without cascading to descendants. */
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

	/** Add Warp Deformer and Add Bone go over the row the menu is open on, through every rerun of their strip. */
	@Test
	fun addingADeformerGoesOverTheRow() {
		for (addsBone in listOf(false, true)) {
			runComposeUiTest {
				val harness = mountOutliner(model = withAMeshOnTheEye())
				clickAt(slotPoint(harness.text.expand, OutlinerNames.HEAD))
				harness.session.setSelection(Selection(setOf(SelectionTarget.Deformer(OutlinerIds.neck)), SelectionTarget.Deformer(OutlinerIds.neck)))
				waitForIdle()

				secondaryClickAt(rowBox(OutlinerNames.EYE).center)
				clickMenuEntry(if (addsBone) harness.text.outlinerAddBone else harness.text.outlinerAddWarp)

				val createdName = if (addsBone) "Bone" else "Warp"
				val created = assertNotNull(harness.session.model.value.deformers.firstOrNull { deformer -> deformer.name == createdName })
				assertEquals(created.id, drawableOf(harness, OutlinerIds.eye).parentDeformerId)
				assertEquals(OutlinerIds.rootWarp, deformerOf(harness, OutlinerIds.neck).parent, "the selected bone stays where it was")

				val record = assertNotNull(harness.session.adjustableOperation.value)
				val adjusted = record.parameters.first { parameter -> parameter.key == if (addsBone) BoneCreationParameterKeys.ADD_PARAMETER else WarpCreationParameterKeys.QUAD } as OperatorParameter.BooleanParameter
				harness.session.adjustLastOperation(record.parameters.withParameter(adjusted.key, adjusted.copy(value = !adjusted.value)), adjustedKey = adjusted.key)

				assertEquals(created.id, drawableOf(harness, OutlinerIds.eye).parentDeformerId, "the rerun wraps the row again")
				assertEquals(OutlinerIds.rootWarp, deformerOf(harness, OutlinerIds.neck).parent)
			}
		}
	}

	/** Add Warp Deformer is offered for what the clicked row holds, and mode is read as the menu opens. */
	@Test
	fun addWarpFollowsTheRowAndTheMode() =
		runComposeUiTest {
			val harness = mountOutliner(model = withAMeshOnTheEye())
			harness.session.setSelection(Selection(setOf(SelectionTarget.Drawable(OutlinerIds.eye)), SelectionTarget.Drawable(OutlinerIds.eye)))
			waitForIdle()

			secondaryClickAt(rowBox(OutlinerNames.LOOSE).center)
			assertTrue(popupShows(harness.text.outlinerAddWarp))
			assertFalse(menuEntryPickable(harness.text.outlinerAddWarp), "the row has no mesh to wrap, though the selection does")
			clickMenuEntry(harness.text.toggleSelectable)
			secondaryClickAt(rowBox(OutlinerNames.HEAD).center)
			assertTrue(menuEntryPickable(harness.text.outlinerAddWarp), "the part holds one")
			clickMenuEntry(harness.text.toggleSelectable)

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