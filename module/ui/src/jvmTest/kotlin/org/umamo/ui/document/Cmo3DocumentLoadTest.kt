package org.umamo.ui.document

import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * End-to-end test loading a real `.cmo3` through [loadDocument] into [buildCmo3Document].
 *
 * Verifies embedded atlas pages decode and bind to drawables and tiles.  Reads `-Dcmo3.sample` and skips
 * when the corpus sample is absent.
 */
class Cmo3DocumentLoadTest {
	private val sample: File? = System.getProperty("cmo3.sample")?.let(::File)?.takeIf { it.isFile }

	@Test
	fun aCorpusModelLoadsWithItsEmbeddedAtlasBound() {
		val file = sample ?: skipTest("cmo3.sample not present")
		val load = loadDocument(file.readBytes(), file.name, file.path)

		val document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(load).document)
		assertTrue(document.puppet.drawables.isNotEmpty(), "the corpus model has drawables")

		// An empty atlas list indicates silent decode failure where drawables fall back to solid color.
		val textures = document.textures
		assertTrue(textures.atlases.isNotEmpty(), "at least one atlas page decoded")

		for (page in textures.atlases) {
			assertTrue(page.width > 0 && page.height > 0, "page has real dimensions")
			assertEquals(page.width * page.height * 4, page.rgba.size, "RGBA8888, tightly packed")
		}

		// PuppetRenderer indexes pages directly, so out-of-range indices crash on the first frame.
		assertTrue(textures.atlasIndexByDrawableId.isNotEmpty(), "drawables are bound to pages")

		for ((drawableId, pageIndex) in textures.atlasIndexByDrawableId) {
			assertTrue(pageIndex in textures.atlases.indices, "$drawableId points at a decoded page")
		}

		// Drawable and tile page mappings are resolved independently and must agree.
		val tiled = document.puppet.drawables.filter { drawable -> drawable.atlasTileId in textures.atlasIndexByTileId }
		assertTrue(tiled.isNotEmpty(), "tiles are bound to pages")

		for (drawable in tiled) {
			assertEquals(textures.atlasIndexByDrawableId[drawable.id.raw], textures.atlasIndexOf(drawable), "${drawable.id.raw} is on the page of its tile")
		}
	}
}