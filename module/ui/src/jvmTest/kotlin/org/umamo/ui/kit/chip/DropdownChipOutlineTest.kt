package org.umamo.ui.kit.chip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import org.umamo.ui.theme.LocalThemeMode
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.UmamoTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** The test tag on the card-colored box the chip is mounted in. */
private const val CARD_TAG = "card"

/**
 * That a chip with no outline fills its whole height at rest.
 *
 * A pixel test on purpose, because the dark theme's chip border is the color of the card behind it, so an outlined chip measures
 * the same as the field beside it and still looks 2 px shorter, which no assertion over bounds can see.
 */
class DropdownChipOutlineTest {
	/** With no outline, the first and last rows of the chip are its fill, in both themes. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun aChipWithNoOutlineIsFilledToItsEdges() {
		for (themeMode in listOf("dark", "light")) {
			val edges = chipEdges(themeMode, outlined = false)
			assertEquals(edges.fill, edges.top, "top row, $themeMode")
			assertEquals(edges.fill, edges.bottom, "bottom row, $themeMode")
		}
	}

	/** With an outline, those rows are the border. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun anOutlinedChipKeepsItsBorder() {
		for (themeMode in listOf("dark", "light")) {
			val edges = chipEdges(themeMode, outlined = true)
			assertEquals(edges.border, edges.top, "top row, $themeMode")
			assertEquals(edges.border, edges.bottom, "bottom row, $themeMode")
		}
	}

	/**
	 * The drawn colors of a chip's first and last rows, beside the theme's own.
	 *
	 * @property Color top    The color drawn at the middle of the first row.
	 * @property Color bottom The color drawn at the middle of the last row.
	 * @property Color fill   The theme's chip fill.
	 * @property Color border The theme's chip border.
	 */
	private class ChipEdges(val top: Color, val bottom: Color, val fill: Color, val border: Color)

	/**
	 * Draws one resting chevron chip on a card at density 1 and reads its edges.
	 *
	 * @param String  themeMode The theme to draw in.
	 * @param Boolean outlined  Whether the chip has its outline.
	 * @return ChipEdges The colors at the edges.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun chipEdges(themeMode: String, outlined: Boolean): ChipEdges {
		var edges: ChipEdges? = null
		runComposeUiTest {
			var fill = Color.Unspecified
			var border = Color.Unspecified
			setContent {
				CompositionLocalProvider(LocalThemeMode provides themeMode, LocalDensity provides Density(1f)) {
					UmamoTheme {
						val colors = LocalUmamoColors.current
						fill = colors.tabBackground
						border = colors.panelBorder
						Box(modifier = Modifier.testTag(CARD_TAG).background(colors.panelThirdElevation)) {
							DropdownChip(expanded = false, onExpandRequest = {}, contentDescription = "Weights", outlined = outlined) {}
						}
					}
				}
			}
			waitForIdle()
			val pixels = onNodeWithTag(CARD_TAG).captureToImage().toPixelMap()
			edges = ChipEdges(pixels[pixels.width / 2, 0], pixels[pixels.width / 2, pixels.height - 1], fill, border)
		}

		return requireNotNull(edges)
	}
}