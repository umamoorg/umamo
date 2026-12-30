package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies a parameter's name truncates on one line in a narrow area.
 * Smile Shape starts off-default (0.5 vs. 0) so its reset button is shown, leaving minimal name width.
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