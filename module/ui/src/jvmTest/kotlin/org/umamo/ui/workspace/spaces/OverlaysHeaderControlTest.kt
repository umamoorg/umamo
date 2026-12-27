package org.umamo.ui.workspace.spaces

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.render.ZeroWeights
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.overlay_back_facing_opacity
import org.umamo.ui.resources.overlay_row_dim_back_facing
import org.umamo.ui.resources.overlay_row_weights
import org.umamo.ui.resources.overlay_section_lattice
import org.umamo.ui.resources.overlay_section_weight
import org.umamo.ui.resources.overlay_zero_weights
import org.umamo.ui.resources.overlay_zero_weights_active
import org.umamo.ui.resources.overlay_zero_weights_all
import org.umamo.ui.resources.overlay_zero_weights_none
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.OverlayOpacity
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.OverlayZeroWeights
import org.umamo.ui.workspace.AreaScope
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.area.HEADER_TEST_AREA_ID
import org.umamo.ui.workspace.area.emptyHeaderPuppet
import org.umamo.ui.workspace.area.setAreaHeader
import org.umamo.ui.workspace.spaces.parameters.clickDescribed
import org.umamo.ui.workspace.spaces.parameters.clickMenuEntry
import org.umamo.ui.workspace.spaces.parameters.countOfDescription
import org.umamo.ui.workspace.spaces.parameters.popupShows
import org.umamo.ui.workspace.spaces.uv.UV_EDITOR_VIEW_STATE_KEY
import org.umamo.ui.workspace.spaces.uv.UvEditorViewState
import org.umamo.ui.workspace.spaces.viewport2d.VIEWPORT_VIEW_STATE_KEY
import org.umamo.ui.workspace.spaces.viewport2d.Viewport2DViewState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The overlays control on the two work-surface headers, driven through the REAL header strips: the Show
 * Overlays button flips the area's master, a popover row flips the flag it stands for, each header writes its
 * own area's state, the control follows its host header's no-document convention, and every heading, row,
 * and field explains itself on hover.
 */
@OptIn(ExperimentalTestApi::class)
class OverlaysHeaderControlTest {
	/** Both halves of the control are on the 2D viewport's strip with a document open. */
	@Test
	fun theViewportHeaderShowsBothPartsOfTheControl() =
		runComposeUiTest {
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()))
			assertTrue(countOfDescription(SHOW_OVERLAYS) > 0, "the toggle button")
			assertTrue(countOfDescription(VIEWPORT_OVERLAYS) > 0, "the popover chevron")
		}

	/** The Show Overlays button flips the area's master and leaves every row's own flag alone. */
	@Test
	fun theMasterButtonFlipsTheAreasMasterOnly() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			assertTrue(overlays.showOverlays)

			clickDescribed(SHOW_OVERLAYS)

			assertFalse(overlays.showOverlays)
			assertTrue(overlays[OverlayToggle.Cursor] && overlays[OverlayToggle.Info], "the rows keep their own flags")
			clickDescribed(SHOW_OVERLAYS)
			assertTrue(overlays.showOverlays)
		}

	/** A popover row flips the flag it stands for, under its section heading, and the popover stays open for the next. */
	@Test
	fun aRowFlipsTheAreasRow() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays

			clickDescribed(VIEWPORT_OVERLAYS)
			assertTrue(popupShows(GUIDES) && popupShows(TEXT) && popupShows(OBJECTS) && popupShows(GEOMETRY), "the sections head their rows")
			assertTrue(popupShows(GRID_ROW) && popupShows(AXES_ROW) && popupShows(SELECTION_TINT_ROW) && popupShows(WIREFRAME_ROW), "a 2D viewport offers the grid, the axes, the tint, and the wireframe")
			clickMenuEntry(CURSOR_ROW)

			assertFalse(overlays[OverlayToggle.Cursor])
			assertTrue(overlays[OverlayToggle.Info] && overlays.showOverlays, "the other row and the master are untouched")
			clickMenuEntry(INFO_ROW)
			assertFalse(overlays[OverlayToggle.Info])
			clickMenuEntry(GRID_ROW)
			assertFalse(overlays[OverlayToggle.Grid])
			clickMenuEntry(AXES_ROW)
			assertFalse(overlays[OverlayToggle.Axes])
			clickMenuEntry(WIREFRAME_ROW)
			assertTrue(overlays[OverlayToggle.Wireframe], "the wireframe row starts off and switches on")
			clickMenuEntry(SELECTION_TINT_ROW)
			assertFalse(overlays[OverlayToggle.SelectionTint], "the selection tint row starts on and switches off")
			clickMenuEntry(CULL_HIDDEN_ROW)
			assertFalse(overlays[OverlayToggle.CullHidden], "the cull hidden row starts on and switches off")
			clickMenuEntry(getString(Res.string.overlay_row_dim_back_facing))
			assertFalse(overlays[OverlayToggle.DimBackFacing], "the dim back-facing row starts on and switches off")
			clickMenuEntry(getString(Res.string.overlay_row_weights))
			assertTrue(overlays[OverlayToggle.Weights], "the vertex group weights row starts off and switches on")
		}

	/**
	 * The UV editor's popover offers the grid row and the Opacity field that fades its islands, but no axis, wireframe,
	 * selection tint, or weights row, since its surface has none of them.
	 */
	@Test
	fun theUvHeaderOffersGridButNoAxisAndNoWireframe() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.UvEditor, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(UV_EDITOR_VIEW_STATE_KEY) { UvEditorViewState() }.overlays

			clickDescribed(VIEWPORT_OVERLAYS)

			assertTrue(popupShows(GRID_ROW), "the grid row is offered")
			assertFalse(popupShows(AXES_ROW), "the axis row is not")
			assertFalse(popupShows(OBJECTS) || popupShows(SELECTION_TINT_ROW), "nor the Objects section with its tint row")
			assertFalse(popupShows(WIREFRAME_ROW) || popupShows(CULL_HIDDEN_ROW), "nor the wireframe row and its culling")
			assertFalse(popupShows(getString(Res.string.overlay_section_weight)) || popupShows(getString(Res.string.overlay_row_weights)), "nor the Weight section with its weights row")
			assertTrue(popupShows(GEOMETRY) && popupShows(OPACITY_FIELD), "the Geometry section stays for the Opacity field, which fades the islands")
			assertTrue(popupShows(SCALE_FIELD) && popupShows(SUBDIVISIONS_FIELD), "the grid fields are both: the scale is read in texels")
			assertTrue(popupShows(UV_SCALE_SHOWN) && popupShows(UV_SUBDIVISIONS_SHOWN), "following the application, the fields show the UV grid's own defaults")
			assertFalse(popupShows(SCALE_SHOWN), "not the 2D viewport's")
			clickMenuEntry(GRID_ROW)
			assertFalse(overlays[OverlayToggle.Grid])
		}

	/** On a UV editor the Scale field is read in texels: typing one gives the area a grid of its own, and the reset beside it takes it back. */
	@Test
	fun theUvScaleFieldGivesTheAreaItsOwnGridAndTheResetTakesItBack() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.UvEditor, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(UV_EDITOR_VIEW_STATE_KEY) { UvEditorViewState() }.overlays

			clickDescribed(VIEWPORT_OVERLAYS)
			assertEquals(0, countOfDescription(FOLLOW_APPLICATION), "following the application, there is nothing to reset")

			onNode(hasText(UV_SCALE_SHOWN) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performClick()
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("512")
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertEquals(GridConfig(512f, 8), overlays.gridGeometry, "the edit gives the UV area its own grid, the scale in texels over the UV subdivisions")
			assertEquals(1, countOfDescription(FOLLOW_APPLICATION), "which shows the one reset, beside Scale")
			clickDescribed(FOLLOW_APPLICATION)
			assertNull(overlays.gridGeometry, "the reset returns the area to following")
			assertEquals(0, countOfDescription(FOLLOW_APPLICATION))
		}

	/** Typing a scale into the popover's field gives the area a grid of its own, and the reset beside it takes it back. */
	@Test
	fun theScaleFieldGivesTheAreaItsOwnGridAndTheResetTakesItBack() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays

			clickDescribed(VIEWPORT_OVERLAYS)
			assertTrue(popupShows(SCALE_FIELD) && popupShows(SUBDIVISIONS_FIELD), "a 2D viewport offers both grid fields")
			assertEquals(0, countOfDescription(FOLLOW_APPLICATION), "following the application, there is nothing to reset")

			onNode(hasText(SCALE_SHOWN) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performClick()
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("50")
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertEquals(GridConfig(50f, 10), overlays.gridGeometry, "the edit gives the area its own grid")
			assertEquals(1, countOfDescription(FOLLOW_APPLICATION), "which shows the reset")
			clickDescribed(FOLLOW_APPLICATION)
			assertNull(overlays.gridGeometry, "the reset returns the area to the application's grid")
			assertEquals(0, countOfDescription(FOLLOW_APPLICATION), "and goes away")
		}

	/** An area that opens with a grid of its own shows the reset at once; the reset alone takes the grid back. */
	@Test
	fun anOwnGridShowsTheResetWhichTakesItBack() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			overlays.gridGeometry = GridConfig(50f, 4)

			clickDescribed(VIEWPORT_OVERLAYS)
			assertEquals(1, countOfDescription(FOLLOW_APPLICATION))

			clickDescribed(FOLLOW_APPLICATION)

			assertNull(overlays.gridGeometry)
			assertEquals(0, countOfDescription(FOLLOW_APPLICATION))
		}

	/** The UV editor's header drives its own view state's overlays. */
	@Test
	fun theUvHeaderDrivesTheUvStatesOverlays() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.UvEditor, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(UV_EDITOR_VIEW_STATE_KEY) { UvEditorViewState() }.overlays

			clickDescribed(SHOW_OVERLAYS)
			assertFalse(overlays.showOverlays)

			clickDescribed(VIEWPORT_OVERLAYS)
			clickMenuEntry(INFO_ROW)
			assertFalse(overlays[OverlayToggle.Info])
			assertTrue(overlays[OverlayToggle.Cursor])
		}

	/** With no document the 2D viewport's control is on the strip but disabled, like the header's other chips. */
	@Test
	fun withNoDocumentTheViewportControlIsDisabled() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, scope = scope)
			assertTrue(countOfDescription(SHOW_OVERLAYS) > 0)

			clickDescribed(SHOW_OVERLAYS)

			assertTrue(scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays.showOverlays, "a disabled button flips nothing")
		}

	/** With no document the UV editor's control is absent, like the header's other items. */
	@Test
	fun withNoDocumentTheUvControlIsAbsent() =
		runComposeUiTest {
			setAreaHeader(kind = SpaceKind.UvEditor, headerWidth = 900.dp)
			assertEquals(0, countOfDescription(SHOW_OVERLAYS))
			assertEquals(0, countOfDescription(VIEWPORT_OVERLAYS))
		}

	/** Squeezed into the overflow panel, the control still works: the dots chip opens it and the button flips the master. */
	@Test
	fun theControlStillWorksFromTheOverflowPanel() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 48.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays

			clickDescribed(MORE)
			clickDescribed(SHOW_OVERLAYS)

			assertFalse(overlays.showOverlays)
		}

	/**
	 * Escape in a field inside the popover discards the typed value and keeps the popover open, and a field
	 * left with the value it already showed commits no edit: neither gives the area a grid of its own.
	 */
	@Test
	fun escapeDiscardsAFieldEditAndAnUntouchedFieldCommitsNothing() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			clickDescribed(VIEWPORT_OVERLAYS)

			// Click in and leave with Escape, typing nothing.
			onNode(hasText(SCALE_SHOWN) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performClick()
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Escape) }
			waitForIdle()
			assertNull(overlays.gridGeometry, "an untouched field left with Escape is no edit")
			assertTrue(popupShows(SCALE_FIELD), "and the popover stays open")

			onNode(hasText(SCALE_SHOWN) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performClick()
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("50")
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Escape) }
			waitForIdle()

			assertNull(overlays.gridGeometry, "Escape discards the typed value")
			assertTrue(popupShows(SCALE_FIELD), "and the popover stays open for a second Escape")
			assertEquals(0, countOfDescription(FOLLOW_APPLICATION))

			onNode(hasText(SCALE_SHOWN) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performClick()
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertNull(overlays.gridGeometry, "leaving the field with the value it showed is no edit")
			assertEquals(0, countOfDescription(FOLLOW_APPLICATION))
		}

	/**
	 * A scale carrying more places than the field shows (a file's, a setting's) is not an edit when the field
	 * hands back the rounding it showed: the area keeps the grid it had, to the last place.
	 */
	@Test
	fun aScaleWithMorePlacesThanTheFieldShowsSurvivesAnUntouchedField() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			val precise = GridConfig(33.333f, 10)
			overlays.gridGeometry = precise
			clickDescribed(VIEWPORT_OVERLAYS)

			onNode(hasText("33.33") and hasAnyAncestor(isPopup()), useUnmergedTree = true).performClick()
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertEquals(precise, overlays.gridGeometry, "the field showed the rounding and hands it back; the grid keeps its places")

			onNode(hasText("33.33") and hasAnyAncestor(isPopup()), useUnmergedTree = true).performClick()
			waitForIdle()
			onNode(hasSetTextAction() and isFocused()).performTextReplacement("33.34")
			onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
			waitForIdle()

			assertEquals(GridConfig(33.34f, 10), overlays.gridGeometry, "a scale that shows differently is an edit")
		}

	/**
	 * Typing a percent into the wireframe's Opacity field writes the area's wireframe opacity, zero included; a field
	 * left with the percent it already showed commits nothing.  On a 2D viewport it is the second Opacity field, the
	 * Geometry section's, after the deformers' in the Objects section.
	 */
	@Test
	fun theOpacityFieldWritesTheAreasOpacityAndAnUntouchedFieldCommitsNothing() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			clickDescribed(VIEWPORT_OVERLAYS)
			assertTrue(popupShows(OPACITY_FIELD) && popupShows(OPACITY_SHOWN), "the field shows the whole opacity as a percent")

			commitPopupField(OPACITY_SHOWN, WIREFRAME_OPACITY_INDEX, typed = null)
			assertEquals(1f, overlays[OverlayOpacity.Wireframe], "leaving the field with the percent it showed is no edit")
			assertTrue(overlays.isAtDefaults, "and the area is still at its defaults")

			commitPopupField(OPACITY_SHOWN, WIREFRAME_OPACITY_INDEX, typed = "30")
			assertEquals(0.3f, overlays[OverlayOpacity.Wireframe], "the typed percent is the area's opacity")
			assertEquals(1f, overlays[OverlayOpacity.Deformers], "and the deformers' opacity is left alone")
			assertTrue(popupShows("30"), "and the field shows it")

			commitPopupField("30", 0, typed = "0")
			assertEquals(0f, overlays[OverlayOpacity.Wireframe], "zero is allowed: the wireframe vanishes while its row stays as set")
		}

	/** The Objects section has one row for the warps and one for the bones; each starts off and flips its own flag alone. */
	@Test
	fun theWarpsAndBonesRowsEachFlipTheirOwnFlag() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			clickDescribed(VIEWPORT_OVERLAYS)

			assertTrue(popupShows(WARPS_ROW) && popupShows(BONES_ROW), "one row for each kind of deformer")
			assertTrue(popupTextTops(WARPS_ROW).single() < popupTextTops(BONES_ROW).single(), "the warps' above the bones'")
			clickMenuEntry(BONES_ROW)
			assertTrue(overlays[OverlayToggle.Bones], "the bones row starts off and switches on")
			assertFalse(overlays[OverlayToggle.Warps], "and leaves the warps' row alone")
			clickMenuEntry(WARPS_ROW)
			assertTrue(overlays[OverlayToggle.Warps] && overlays[OverlayToggle.Bones], "the warps row switches on beside it")
			clickMenuEntry(BONES_ROW)
			assertFalse(overlays[OverlayToggle.Bones])
			assertTrue(overlays[OverlayToggle.Warps], "and each switches off alone")
		}

	/**
	 * A 2D viewport's deformers have an Opacity field of their own, under the Warp Deformers and Bones rows and above
	 * the Geometry heading: a typed percent writes the area's deformer opacity, zero included, and leaves the
	 * wireframe's alone.
	 */
	@Test
	fun theDeformerOpacityFieldSitsUnderTheDeformerRowsAndWritesItsOwnOpacity() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			clickDescribed(VIEWPORT_OVERLAYS)

			val opacityTops = popupTextTops(OPACITY_FIELD)
			assertEquals(3, opacityTops.size, "a 2D viewport has three Opacity fields")
			assertTrue(popupTextTops(BONES_ROW).single() < opacityTops[DEFORMER_OPACITY_INDEX], "the deformers' sits under the Warp Deformers and Bones rows")
			assertTrue(opacityTops[DEFORMER_OPACITY_INDEX] < popupTextTops(GEOMETRY).single(), "and above the Geometry heading")

			commitPopupField(OPACITY_SHOWN, DEFORMER_OPACITY_INDEX, typed = "40")
			assertEquals(0.4f, overlays[OverlayOpacity.Deformers], "the typed percent is the area's deformer opacity")
			assertEquals(1f, overlays[OverlayOpacity.Wireframe], "and the wireframe's is left alone")

			commitPopupField("40", 0, typed = "0")
			assertEquals(0f, overlays[OverlayOpacity.Deformers], "zero is allowed: the lattices and bones vanish while their rows stay as set")
		}

	/**
	 * A 2D viewport's Lattice section, last in the popover, holds the Dim Back-Facing row with the Back-Facing Opacity
	 * field under it: the field shows the area's opacity as a percent, and a typed one writes it, zero included.
	 */
	@Test
	fun theBackFacingOpacityFieldSitsUnderDimBackFacingAndWritesTheAreasOpacity() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			clickDescribed(VIEWPORT_OVERLAYS)

			val latticeTop = popupTextTops(getString(Res.string.overlay_section_lattice)).single()
			val rowTop = popupTextTops(getString(Res.string.overlay_row_dim_back_facing)).single()
			val fieldTop = popupTextTops(getString(Res.string.overlay_back_facing_opacity)).single()
			assertTrue(popupTextTops(GEOMETRY).single() < latticeTop, "the Lattice heading comes after Geometry")
			assertTrue(latticeTop < rowTop && rowTop < fieldTop, "with the row under it, and the field under the row")

			commitPopupField(BACK_FACING_OPACITY_SHOWN, 0, typed = "55")
			assertEquals(0.55f, overlays[OverlayOpacity.BackFacing], "the typed percent is the area's back-facing opacity")
			assertEquals(1f, overlays[OverlayOpacity.Deformers], "and the deformers' is left alone")

			commitPopupField("55", 0, typed = "0")
			assertEquals(0f, overlays[OverlayOpacity.BackFacing], "zero is allowed: the back vanishes while the row stays as set")
			assertTrue(overlays[OverlayToggle.DimBackFacing])
		}

	/**
	 * A 2D viewport's Weight section, between Geometry and Lattice, holds the Vertex Group Weights row with its Opacity
	 * and Zero Weights under it: a typed percent writes the weights' opacity alone, and a choice picked from the Zero
	 * Weights list lands with the popover still open.
	 */
	@Test
	fun theWeightsFieldsSitUnderTheirRowAndWriteTheAreasState() =
		runComposeUiTest {
			val scope = AreaScope(HEADER_TEST_AREA_ID)
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()), scope = scope)
			val overlays = scope.spaceState(VIEWPORT_VIEW_STATE_KEY) { Viewport2DViewState() }.overlays
			val zeroWeights = getString(Res.string.overlay_zero_weights)
			val active = getString(Res.string.overlay_zero_weights_active)
			val all = getString(Res.string.overlay_zero_weights_all)
			clickDescribed(VIEWPORT_OVERLAYS)

			val tops =
				listOf(
					popupTextTops(GEOMETRY).single(),
					popupTextTops(getString(Res.string.overlay_section_weight)).single(),
					popupTextTops(getString(Res.string.overlay_row_weights)).single(),
					popupTextTops(OPACITY_FIELD)[WEIGHT_OPACITY_INDEX],
					popupTextTops(zeroWeights).single(),
					popupTextTops(getString(Res.string.overlay_section_lattice)).single(),
				)
			assertEquals(tops.sorted(), tops, "the heading, the row, and its two fields run in order between Geometry and Lattice")
			assertEquals(tops.size, tops.toSet().size)

			commitPopupField(WEIGHT_OPACITY_SHOWN, 0, typed = "40")
			assertEquals(0.4f, overlays[OverlayOpacity.Weights], "the typed percent is the weights' opacity")
			assertEquals(1f, overlays[OverlayOpacity.Wireframe], "and the wireframe's is left alone")
			assertEquals(1f, overlays[OverlayOpacity.Deformers], "and so is the deformers'")

			clickMenuEntry(active)
			assertTrue(popupShows(all) && popupShows(getString(Res.string.overlay_zero_weights_none)), "the field opens its three choices")
			clickMenuEntry(all)
			assertEquals(ZeroWeights.All, overlays[OverlayZeroWeights])
			assertTrue(popupShows(zeroWeights) && popupShows(all), "the popover stays open and shows the choice")
			assertFalse(popupShows(active), "with the list closed")
		}

	/**
	 * Clicks the [index]th popover field showing [shown] in layout order, types [typed] into it when given, and commits
	 * with Enter.
	 *
	 * @param String  shown The text the field shows.
	 * @param Int     index Which of the fields showing it, in layout order.
	 * @param String? typed What to type, or null to commit what it shows.
	 */
	private fun ComposeUiTest.commitPopupField(shown: String, index: Int, typed: String?) {
		onAllNodes(hasText(shown) and hasAnyAncestor(isPopup()), useUnmergedTree = true)[index].performClick()
		waitForIdle()

		if (typed != null) {
			onNode(hasSetTextAction() and isFocused()).performTextReplacement(typed)
		}

		onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
		waitForIdle()
	}

	/**
	 * The top of every popover text reading [label], in layout order.
	 *
	 * @param String label The text.
	 * @return List<Float> Each match's top in root pixels.
	 */
	private fun ComposeUiTest.popupTextTops(label: String): List<Float> =
		onAllNodes(hasText(label) and hasAnyAncestor(isPopup()), useUnmergedTree = true).fetchSemanticsNodes().map { node -> node.boundsInRoot.top }

	/**
	 * A toggle row, a grid field, and a section heading each show their description once the pointer has
	 * rested on them.  The tooltip is a popup of its own, so the open popover's matcher finds it.
	 */
	@Test
	fun aRowAFieldAndASectionShowTheirDescriptionsOnHover() =
		runComposeUiTest {
			setAreaHeader(kind = SpaceKind.Viewport2D, headerWidth = 900.dp, puppet = mutableStateOf(emptyHeaderPuppet()))
			clickDescribed(VIEWPORT_OVERLAYS)

			hoverPopupText(GRID_ROW)
			assertTrue(popupShows(GRID_DESCRIPTION), "the Grid row's description")

			hoverPopupText(SCALE_FIELD)
			assertTrue(popupShows(SCALE_DESCRIPTION), "the Scale field's description")

			hoverPopupText(GUIDES)
			assertTrue(popupShows(GUIDES_DESCRIPTION), "the Guides heading's description")
		}

	/**
	 * Rests the pointer on the popover text labelled [label] and lets the tooltip's dwell run out.
	 *
	 * @param String label The text.
	 */
	private fun ComposeUiTest.hoverPopupText(label: String) {
		onNode(hasText(label) and hasAnyAncestor(isPopup()), useUnmergedTree = true).performMouseInput {
			moveTo(center)
		}
		mainClock.advanceTimeBy(TOOLTIP_WAIT_MILLIS)
		waitForIdle()
	}

	private companion object {
		/** The toggle button's English name; it doubles as its accessible label. */
		const val SHOW_OVERLAYS = "Show Overlays"

		/** The popover chevron's English name; it doubles as its accessible label. */
		const val VIEWPORT_OVERLAYS = "Viewport Overlays"

		/** The three section headings and the rows, in English. */
		const val GUIDES = "Guides"
		const val TEXT = "Text"
		const val GEOMETRY = "Geometry"
		const val GRID_ROW = "Grid"
		const val AXES_ROW = "X/Z Axis"
		const val CURSOR_ROW = "2D Cursor"
		const val INFO_ROW = "General Information"
		const val OBJECTS = "Objects"
		const val SELECTION_TINT_ROW = "Selection Tint"
		const val WARPS_ROW = "Warp Deformers"
		const val BONES_ROW = "Bones"
		const val WIREFRAME_ROW = "Wireframe"
		const val CULL_HIDDEN_ROW = "Cull Hidden"

		/** The grid fields' labels, the scale the default 2D grid shows, what the UV editor's default grid shows, and the reset icon's English name. */
		const val SCALE_FIELD = "Scale"
		const val SUBDIVISIONS_FIELD = "Subdivisions"
		const val SCALE_SHOWN = "100.00"
		const val UV_SCALE_SHOWN = "256.00"
		const val UV_SUBDIVISIONS_SHOWN = "8"
		const val FOLLOW_APPLICATION = "Follow Application Grid"

		/** The Opacity fields' label and what the whole opacity shows in them; exact matches, apart from the Scale field's "100.00". */
		const val OPACITY_FIELD = "Opacity"
		const val OPACITY_SHOWN = "100"

		/** What the Back-Facing Opacity field shows at the area's default. */
		const val BACK_FACING_OPACITY_SHOWN = "30"

		/** What the weights' Opacity field shows at the area's default. */
		const val WEIGHT_OPACITY_SHOWN = "75"

		/** On a 2D viewport, the Opacity fields in layout order: the deformers' (Objects), the wireframe's (Geometry), then the weights' (Weight). */
		const val DEFORMER_OPACITY_INDEX = 0
		const val WIREFRAME_OPACITY_INDEX = 1
		const val WEIGHT_OPACITY_INDEX = 2

		/** The overflow chip's English name. */
		const val MORE = "More"

		/** The English descriptions the hover case looks for: a heading's, a row's, and a field's. */
		const val GUIDES_DESCRIPTION = "The visual helpers for placement and alignment."
		const val GRID_DESCRIPTION = "The divided grid behind the scene that is used for snapping and visual alignment."
		const val SCALE_DESCRIPTION = "The spacing of the major grid lines, in world units; in the UV Editor area, in texels."

		/** Comfortably past the tooltip's dwell delay. */
		const val TOOLTIP_WAIT_MILLIS = 1_000L
	}
}