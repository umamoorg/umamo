package org.umamo.ui.viewport

import androidx.compose.ui.graphics.Color
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.OverlayColor
import org.umamo.ui.graphics.parseHexColor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The selection-highlight parser: both hex widths must land on the same RGB because a hand-typed or
 * older user setting may hold #RRGGBB while the preferences HexColorField commits canonical
 * #AARRGGBB - a 6-digit-only parser would silently ignore every edit made in the window.  It also
 * pins the colors' mapping onto the renderer's mesh-overlay palette.
 */
class ViewportOverlayColorsTest {
	private val defaultComponents = parseSelectionHighlightColor(ViewportColorSettings.SELECTION_HIGHLIGHT_DEFAULT)

	@Test
	fun sixDigitHexParses() {
		val (red, green, blue) = parseSelectionHighlightColor("#00FF00")
		assertEquals(0f, red)
		assertEquals(1f, green)
		assertEquals(0f, blue)
	}

	@Test
	fun eightDigitHexParsesWithAlphaIgnored() {
		assertEquals(
			parseSelectionHighlightColor("#00FF00"),
			parseSelectionHighlightColor("#8000FF00"),
			"the alpha byte is masked off",
		)
		assertEquals(defaultComponents, parseSelectionHighlightColor("#FF338CFF"), "the canonical form of the default")
	}

	@Test
	fun leadingHashIsOptional() {
		assertEquals(parseSelectionHighlightColor("#00FF00"), parseSelectionHighlightColor("00FF00"))
	}

	@Test
	fun malformedOrAbsentValuesFallBackToTheDefault() {
		assertEquals(defaultComponents, parseSelectionHighlightColor(null))
		assertEquals(defaultComponents, parseSelectionHighlightColor(""))
		assertEquals(defaultComponents, parseSelectionHighlightColor("#12345"), "wrong digit count")
		assertEquals(defaultComponents, parseSelectionHighlightColor("#GGGGGG"), "non-hex digits")
	}

	/**
	 * The bundled defaults map onto the renderer's Classic palette exactly: both sides divide each byte by
	 * 255, and the alpha travels straight.
	 */
	@Test
	fun theDefaultColorsMapToTheClassicPalette() {
		assertEquals(MeshOverlayPalette.Classic, defaultColors().toMeshOverlayPalette())
	}

	/** The placement colors reach the palette, each in its own role, for the islands' warning and pinned outlines. */
	@Test
	fun thePaletteCarriesTheWarningAndPinnedColors() {
		val colors = defaultColors().copy(warning = Color(0.9f, 0.1f, 0.2f, 1f), pinnedPlacement = Color(0.3f, 0.4f, 0.8f, 0.5f))

		val palette = colors.toMeshOverlayPalette()

		assertEquals(OverlayColor(colors.warning.red, colors.warning.green, colors.warning.blue, 1f), palette.warning)
		assertEquals(OverlayColor(colors.pinnedPlacement.red, colors.pinnedPlacement.green, colors.pinnedPlacement.blue, colors.pinnedPlacement.alpha), palette.pinnedPlacement)
	}

	/** The zero weight color reaches the palette, alpha and all. */
	@Test
	fun thePaletteCarriesTheZeroWeightColor() {
		val colors = defaultColors().copy(weightZero = Color(0.2f, 0.7f, 0.4f, 0.6f))

		val palette = colors.toMeshOverlayPalette()

		assertEquals(OverlayColor(colors.weightZero.red, colors.weightZero.green, colors.weightZero.blue, colors.weightZero.alpha), palette.weightZero)
		assertEquals(MeshOverlayPalette.Classic, palette.copy(weightZero = MeshOverlayPalette.Classic.weightZero), "and no other color moves")
	}

	/** The lattice colors reach the palette, each in its own role, and the unkeyed and hover colors beside them. */
	@Test
	fun thePaletteCarriesTheLatticeColors() {
		val colors =
			defaultColors().copy(
				latticeIdle = Color(0.1f, 0.2f, 0.3f, 0.4f),
				latticeSelected = Color(0.5f, 0.6f, 0.7f, 1f),
				latticeActive = Color(0.8f, 0.9f, 0f, 1f),
				latticePending = Color(0.9f, 0.5f, 0.2f, 1f),
				latticeHover = Color(1f, 0f, 0.9f, 1f),
			)

		val palette = colors.toMeshOverlayPalette()

		assertEquals(OverlayColor(colors.latticeIdle.red, colors.latticeIdle.green, colors.latticeIdle.blue, colors.latticeIdle.alpha), palette.latticeIdle)
		assertEquals(OverlayColor(colors.latticeSelected.red, colors.latticeSelected.green, colors.latticeSelected.blue, 1f), palette.latticeSelected)
		assertEquals(OverlayColor(colors.latticeActive.red, colors.latticeActive.green, colors.latticeActive.blue, 1f), palette.latticeActive)
		assertEquals(OverlayColor(colors.latticePending.red, colors.latticePending.green, colors.latticePending.blue, 1f), palette.latticePending)
		assertEquals(OverlayColor(colors.latticeHover.red, colors.latticeHover.green, colors.latticeHover.blue, 1f), palette.latticeHover)
	}

	/** The bone colors reach the palette, each in its own role, and the hover color beside them. */
	@Test
	fun thePaletteCarriesTheBoneColors() {
		val colors =
			defaultColors().copy(
				boneIdle = Color(0.1f, 0.3f, 0.2f, 0.6f),
				boneSelected = Color(0.6f, 0.5f, 0.7f, 1f),
				boneActive = Color(0.9f, 0.8f, 0f, 1f),
				bonePending = Color(0.8f, 0.4f, 0.1f, 1f),
				boneHover = Color(0f, 1f, 0.9f, 0.7f),
			)

		val palette = colors.toMeshOverlayPalette()

		assertEquals(OverlayColor(colors.boneIdle.red, colors.boneIdle.green, colors.boneIdle.blue, colors.boneIdle.alpha), palette.boneIdle)
		assertEquals(OverlayColor(colors.boneSelected.red, colors.boneSelected.green, colors.boneSelected.blue, 1f), palette.boneSelected)
		assertEquals(OverlayColor(colors.boneActive.red, colors.boneActive.green, colors.boneActive.blue, 1f), palette.boneActive)
		assertEquals(OverlayColor(colors.bonePending.red, colors.bonePending.green, colors.bonePending.blue, 1f), palette.bonePending)
		assertEquals(OverlayColor(colors.boneHover.red, colors.boneHover.green, colors.boneHover.blue, colors.boneHover.alpha), palette.boneHover)
		assertEquals(defaultColors().toMeshOverlayPalette().latticeIdle, palette.latticeIdle, "and the lattice colors are left as they were")
	}

	/**
	 * The bundled default colors.
	 *
	 * @return ViewportOverlayColors The colors.
	 */
	private fun defaultColors(): ViewportOverlayColors =
		ViewportOverlayColors(
			vertexIdle = parseHexColor(ViewportColorSettings.VERTEX_IDLE_DEFAULT)!!,
			vertexSelected = parseHexColor(ViewportColorSettings.VERTEX_SELECTED_DEFAULT)!!,
			vertexActive = parseHexColor(ViewportColorSettings.VERTEX_ACTIVE_DEFAULT)!!,
			edgeIdle = parseHexColor(ViewportColorSettings.EDGE_IDLE_DEFAULT)!!,
			edgeSelected = parseHexColor(ViewportColorSettings.EDGE_SELECTED_DEFAULT)!!,
			edgeActive = parseHexColor(ViewportColorSettings.EDGE_ACTIVE_DEFAULT)!!,
			faceIdle = parseHexColor(ViewportColorSettings.FACE_IDLE_DEFAULT)!!,
			faceSelected = parseHexColor(ViewportColorSettings.FACE_SELECTED_DEFAULT)!!,
			faceActive = parseHexColor(ViewportColorSettings.FACE_ACTIVE_DEFAULT)!!,
			weightZero = parseHexColor(ViewportColorSettings.WEIGHT_ZERO_DEFAULT)!!,
			warning = parseHexColor(ViewportColorSettings.WARNING_COLOR_DEFAULT)!!,
			pinnedPlacement = parseHexColor(ViewportColorSettings.PINNED_PLACEMENT_COLOR_DEFAULT)!!,
			selectionHighlight = parseHexColor(ViewportColorSettings.SELECTION_HIGHLIGHT_DEFAULT)!!,
			activeSelectionHighlight = parseHexColor(ViewportColorSettings.ACTIVE_SELECTION_HIGHLIGHT_DEFAULT)!!,
			latticeIdle = parseHexColor(ViewportColorSettings.LATTICE_IDLE_DEFAULT)!!,
			latticeSelected = parseHexColor(ViewportColorSettings.LATTICE_SELECTED_DEFAULT)!!,
			latticeActive = parseHexColor(ViewportColorSettings.LATTICE_ACTIVE_DEFAULT)!!,
			latticePending = parseHexColor(ViewportColorSettings.LATTICE_PENDING_DEFAULT)!!,
			latticeHover = parseHexColor(ViewportColorSettings.LATTICE_HOVER_DEFAULT)!!,
			boneIdle = parseHexColor(ViewportColorSettings.BONE_IDLE_DEFAULT)!!,
			boneSelected = parseHexColor(ViewportColorSettings.BONE_SELECTED_DEFAULT)!!,
			boneActive = parseHexColor(ViewportColorSettings.BONE_ACTIVE_DEFAULT)!!,
			bonePending = parseHexColor(ViewportColorSettings.BONE_PENDING_DEFAULT)!!,
			boneHover = parseHexColor(ViewportColorSettings.BONE_HOVER_DEFAULT)!!,
		)
}