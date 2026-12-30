package org.umamo.ui.kit.field

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Verifies that [KeyedFieldState] visually tints an enabled [NumberField].
 * Uses pixel comparison so the tint cannot be accidentally dropped on the enabled branch or hidden
 * beneath the control's own fills.
 */
class NumberFieldKeyStateTest {
	/** The keyed tint changes the enabled resting face's pixels; None leaves them untouched. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun theKeyedTintRendersOnTheEnabledRestingFace() {
		val none = renderedPixels(KeyedFieldState.None)
		val onKey = renderedPixels(KeyedFieldState.OnKey)
		val modified = renderedPixels(KeyedFieldState.ModifiedUnkeyed)

		assertTrue(differing(none, onKey) > 0, "the OnKey tint must change the enabled face")
		assertTrue(differing(none, modified) > 0, "the ModifiedUnkeyed warning tint must change the enabled face")
	}

	/**
	 * Verifies that the tint fills the field above the magnitude fill and resting background, so it stays
	 * visible across the whole value range.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun theTintCoversTheFieldRatherThanItsEdge() {
		val none = renderedPixels(KeyedFieldState.None)
		val onKey = renderedPixels(KeyedFieldState.OnKey)

		// A 1px outline on a 150x30 field is under 10% of it; a fill is nearly all of it.
		assertTrue(differing(none, onKey) > none.size / 2, "the tint must fill the field, not outline it")
	}

	/** The type-in face carries the same tint, so clicking a keyed field to type does not flash it away. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun thePlainTypeInFaceIsTintedToo() {
		val none = renderedPixels(KeyedFieldState.None, plain = true)
		val onKey = renderedPixels(KeyedFieldState.OnKey, plain = true)

		assertTrue(differing(none, onKey) > 0, "the type-in face must carry the keyed tint as well")
	}

	/** Renders one enabled number field with [keyState] and returns its pixels. */
	@OptIn(ExperimentalTestApi::class)
	private fun renderedPixels(keyState: KeyedFieldState, plain: Boolean = false): IntArray {
		var pixels: IntArray? = null
		runComposeUiTest {
			setContent {
				Box(modifier = Modifier.size(width = 160.dp, height = 40.dp).testTag("field")) {
					NumberField(
						value = 0.5f,
						onValueChange = {},
						range = 0f..1f,
						modifier = Modifier.size(width = 150.dp, height = 30.dp),
						keyState = keyState,
						plain = plain,
					)
				}
			}
			val image = onNodeWithTag("field").captureToImage()
			val captured = IntArray(image.width * image.height)
			image.readPixels(captured)
			pixels = captured
		}

		return requireNotNull(pixels)
	}

	/** The number of pixels two same-size renders differ in. */
	private fun differing(left: IntArray, right: IntArray): Int =
		left.indices.count { pixelIndex -> left[pixelIndex] != right[pixelIndex] }
}