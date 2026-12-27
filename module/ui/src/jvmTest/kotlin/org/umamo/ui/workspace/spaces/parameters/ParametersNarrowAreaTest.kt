package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins a parameter's row in an area too narrow for its name: the name stays on one line and is cut short, where
 * wrapping it under itself would make the row taller with every letter that no longer fits.
 *
 * Smile Shape starts at 0.5 with a default of 0, so its row shows the reset button, which leaves the name the least
 * room a row ever gives it.
 */
@OptIn(ExperimentalTestApi::class)
class ParametersNarrowAreaTest {
	/** A name too long for its row is as tall in a narrow area as it is in a wide one, and narrower. */
	@Test
	fun aNameTooLongForItsRowStaysOnOneLine() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			mountParametersPanel(harness)
			val roomy = panelBoundsOfText(PanelNames.SMILE_SHAPE)

			harness.panelSize = DpSize(NARROW_PANEL_WIDTH, PANEL_HEIGHT)
			waitForIdle()

			val squeezed = panelBoundsOfText(PanelNames.SMILE_SHAPE)
			assertTrue(squeezed.width < roomy.width, "the fixture must really leave the name less room than it needs")
			assertEquals(roomy.height, squeezed.height, 0.5f, "the name stays on one line")
		}

	private companion object {
		/** A panel too narrow for Smile Shape beside its reset button and its number field. */
		val NARROW_PANEL_WIDTH = 180.dp
	}
}