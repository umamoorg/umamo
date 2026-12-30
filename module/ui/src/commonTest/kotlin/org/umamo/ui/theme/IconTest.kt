package org.umamo.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that bundled icons parse and that two-tone icons keep one muted layer and one highlight layer.
 */
class IconTest {
	/** Every bundled icon parses to at least one non-empty layer. */
	@Test
	fun bundledIconSetParses() {
		val icons = LocalUmamoIcons

		// Accessing LocalUmamoIcons above already parses the full icon set.
		for (icon in listOf(icons.reset, icons.search, icons.editorModeObject, icons.uvSelectFace, icons.overlays)) {
			assertTrue(icon.layers.isNotEmpty())
			assertTrue(icon.layers.all { layer -> !layer.path.isEmpty })
		}
	}

	/** Two-tone icons carry one muted layer and one full-strength highlight layer. */
	@Test
	fun compositeIconsAreTwoTone() {
		val icons = LocalUmamoIcons
		val compositeIcons =
			mapOf(
				"editorModeObject" to icons.editorModeObject,
				"editorModeEdit" to icons.editorModeEdit,
				"meshSelectVertex" to icons.meshSelectVertex,
				"meshSelectEdge" to icons.meshSelectEdge,
				"meshSelectFace" to icons.meshSelectFace,
				"uvSelectVertex" to icons.uvSelectVertex,
				"uvSelectEdge" to icons.uvSelectEdge,
				"uvSelectFace" to icons.uvSelectFace,
			)

		for ((name, icon) in compositeIcons) {
			assertEquals(2, icon.layers.size, "$name has two layers")
			assertTrue(icon.layers.all { layer -> !layer.path.isEmpty }, "$name layers are non-empty")
			assertTrue(icon.layers.all { layer -> layer.style == IconStyle.Filled }, "$name layers are filled")
			assertEquals(1, icon.layers.count { layer -> layer.opacity == 1f }, "$name has one highlight layer")
			assertEquals(1, icon.layers.count { layer -> layer.opacity < 1f }, "$name has one muted layer")
		}
	}
}