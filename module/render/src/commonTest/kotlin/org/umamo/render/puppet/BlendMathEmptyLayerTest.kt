package org.umamo.render.puppet

import org.umamo.runtime.model.AlphaBlendMode
import org.umamo.runtime.model.BlendMode
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Verifies that an offscreen composite with zero source alpha leaves the destination untouched for
 * every blend and alpha mode.  An empty Out layer must not blank the viewport when its mesh is hidden.
 */
class BlendMathEmptyLayerTest {
	private val destinations =
		listOf(
			floatArrayOf(0.4f, 0.2f, 0.7f, 1.0f), // opaque backdrop (the grid / an opaque character pixel)
			floatArrayOf(0.1f, 0.1f, 0.1f, 0.5f), // semi-transparent
			floatArrayOf(0.0f, 0.0f, 0.0f, 0.0f), // fully transparent
		)

	@Test
	fun anEmptyLayerPreservesTheDestinationForEveryAlphaMode() {
		val emptySource = floatArrayOf(0f, 0f, 0f, 0f)

		for (alphaMode in AlphaBlendMode.entries) {
			for (colorMode in listOf(BlendMode.Normal, BlendMode.Multiply, BlendMode.Overlay, BlendMode.Color)) {
				for (destination in destinations) {
					val result = compositeReference(emptySource, destination, colorMode, alphaMode)

					for (channel in 0 until 4) {
						assertTrue(
							kotlin.math.abs(result[channel] - destination[channel]) < 1e-6f,
							"empty layer under $colorMode / $alphaMode must preserve the destination " +
								"(channel $channel: got ${result[channel]}, expected ${destination[channel]})",
						)
					}
				}
			}
		}
	}
}