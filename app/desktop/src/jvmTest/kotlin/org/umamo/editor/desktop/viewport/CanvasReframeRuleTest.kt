package org.umamo.editor.desktop.viewport

import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tests [canvasChangeReframes] without a render thread. */
class CanvasReframeRuleTest {
	private fun canvas(width: Float, height: Float): PuppetModel =
		PuppetModel(
			parameters = emptyList(),
			parts = emptyList(),
			deformers = emptyList(),
			drawables = emptyList(),
			rootChildren = emptyList(),
			rootPartId = null,
			canvasWidth = width,
			canvasHeight = height,
		)

	/** Asserts the answer for a change and for the undo of it. */
	private fun assertBothWays(expected: Boolean, first: PuppetModel, second: PuppetModel, reason: String) {
		assertTrue(canvasChangeReframes(first, second) == expected, reason)
		assertTrue(canvasChangeReframes(second, first) == expected, "$reason, taken back")
	}

	@Test
	fun aConsiderableChangeOfEitherDimensionReframes() {
		assertBothWays(true, canvas(1200f, 1200f), canvas(4000f, 6000f), "both dimensions grew")
		assertBothWays(true, canvas(1200f, 1200f), canvas(2400f, 1200f), "the width alone")
		assertBothWays(true, canvas(1200f, 1200f), canvas(1200f, 2400f), "the height alone")
	}

	@Test
	fun aSmallChangeKeepsTheView() {
		assertBothWays(false, canvas(1200f, 1200f), canvas(1200f, 1200f), "nothing changed")
		assertBothWays(false, canvas(1200f, 1200f), canvas(1201f, 1190f), "a few pixels")
	}

	/** A model with no canvas has 0 for both dimensions. */
	@Test
	fun gainingACanvasReframesAndHavingNoneDoesNot() {
		assertBothWays(true, canvas(0f, 0f), canvas(1200f, 1200f), "a canvas where there was none")
		assertBothWays(false, canvas(0f, 0f), canvas(0f, 0f), "no canvas before or after")
	}

	/** The first tick has nothing to compare with, and the views a document was saved with must stand. */
	@Test
	fun openingADocumentKeepsItsViews() {
		assertFalse(canvasChangeReframes(null, canvas(4000f, 6000f)))
	}
}