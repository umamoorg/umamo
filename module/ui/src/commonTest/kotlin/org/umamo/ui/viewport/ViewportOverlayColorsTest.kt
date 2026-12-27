package org.umamo.ui.viewport

import androidx.compose.ui.graphics.Color
import org.umamo.render.puppet.MeshOverlayPalette
import org.umamo.render.puppet.OverlayColor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * How a stored over-art color is read - both hex widths land on the same color, because a hand-typed or older user
 * setting may hold #RRGGBB while the preferences HexColorField commits canonical #AARRGGBB, and an unreadable one falls
 * back - and the colors' mapping onto the renderer's mesh overlay palette.
 */
class ViewportOverlayColorsTest {
	@Test
	fun bothHexWidthsAreRead() {
		val setting = ViewportColorSetting.SelectionHighlight

		assertEquals(Color(0f, 1f, 0f, 1f), setting.colorOf("#00FF00"), "six digits are an opaque color")
		assertEquals(setting.colorOf("#00FF00"), setting.colorOf("#FF00FF00"))
		assertEquals(setting.colorOf("#00FF00"), setting.colorOf("00FF00"), "the hash is optional")
	}

	/** An absent or unreadable value reads as the setting's own default, never as another setting's. */
	@Test
	fun malformedOrAbsentValuesFallBackToTheSettingsOwnDefault() {
		for (setting in ViewportColorSetting.entries) {
			for (stored in listOf(null, "", "#12345", "#GGGGGG")) {
				assertEquals(setting.default, setting.colorOf(stored), "$setting stored as $stored")
			}
		}

		assertEquals("#FF338CFF", ViewportColorSetting.SelectionHighlight.defaultHex)
		assertEquals("#FF7DE400", ViewportColorSetting.ActiveSelectionHighlight.defaultHex, "the active highlight has a default of its own")
	}

	/**
	 * The bundled defaults map onto the renderer's Classic palette exactly: both sides divide each byte by
	 * 255, and the alpha travels straight.
	 */
	@Test
	fun theDefaultColorsMapToTheClassicPalette() {
		assertEquals(MeshOverlayPalette.Classic, meshOverlayPaletteOf { setting -> setting.default })
	}

	/**
	 * Each color reaches its own role of the palette, alpha and all.  The mapping is written by hand, and so is the list
	 * here; the two selection highlights are the only colors it may leave out, since they reach the renderer on their own.
	 */
	@Test
	fun eachColorReachesItsOwnRoleOfThePalette() {
		val roleOf: Map<ViewportColorSetting, (MeshOverlayPalette) -> OverlayColor> =
			mapOf(
				ViewportColorSetting.VertexIdle to { palette -> palette.vertexIdle },
				ViewportColorSetting.VertexSelected to { palette -> palette.vertexSelected },
				ViewportColorSetting.VertexActive to { palette -> palette.vertexActive },
				ViewportColorSetting.EdgeIdle to { palette -> palette.edgeIdle },
				ViewportColorSetting.EdgeSelected to { palette -> palette.edgeSelected },
				ViewportColorSetting.EdgeActive to { palette -> palette.edgeActive },
				ViewportColorSetting.FaceIdle to { palette -> palette.faceIdle },
				ViewportColorSetting.FaceSelected to { palette -> palette.faceSelected },
				ViewportColorSetting.FaceActive to { palette -> palette.faceActive },
				ViewportColorSetting.WeightZero to { palette -> palette.weightZero },
				ViewportColorSetting.Warning to { palette -> palette.warning },
				ViewportColorSetting.PinnedPlacement to { palette -> palette.pinnedPlacement },
				ViewportColorSetting.LatticeIdle to { palette -> palette.latticeIdle },
				ViewportColorSetting.LatticeSelected to { palette -> palette.latticeSelected },
				ViewportColorSetting.LatticeActive to { palette -> palette.latticeActive },
				ViewportColorSetting.LatticePending to { palette -> palette.latticePending },
				ViewportColorSetting.LatticeHover to { palette -> palette.latticeHover },
				ViewportColorSetting.BoneIdle to { palette -> palette.boneIdle },
				ViewportColorSetting.BoneSelected to { palette -> palette.boneSelected },
				ViewportColorSetting.BoneActive to { palette -> palette.boneActive },
				ViewportColorSetting.BonePending to { palette -> palette.bonePending },
				ViewportColorSetting.BoneHover to { palette -> palette.boneHover },
				ViewportColorSetting.BoneEnvelope to { palette -> palette.boneEnvelope },
			)
		assertEquals(
			setOf(ViewportColorSetting.SelectionHighlight, ViewportColorSetting.ActiveSelectionHighlight),
			ViewportColorSetting.entries.toSet() - roleOf.keys,
			"every color of the palette is listed",
		)
		// A color of its own for each setting, so no two roles can trade places unseen.
		val palette = meshOverlayPaletteOf { setting -> distinctColorOf(setting) }

		for ((setting, role) in roleOf) {
			val expected = distinctColorOf(setting)
			assertEquals(OverlayColor(expected.red, expected.green, expected.blue, expected.alpha), role(palette), "$setting")
		}
	}

	/**
	 * A color no other setting has.
	 *
	 * @param ViewportColorSetting setting The setting.
	 * @return Color The color, with an alpha of its own too.
	 */
	private fun distinctColorOf(setting: ViewportColorSetting): Color =
		Color(red = setting.ordinal + 1, green = 100 + setting.ordinal, blue = 200 - setting.ordinal, alpha = 50 + setting.ordinal)
}