package org.umamo.ui.document

import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.runBlocking
import org.umamo.format.png.PngCodec
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Tests that CMO3 export of a MOC3-origin document reuses the document's decoded page buffers without copying
 * or mutating them.  Skips without `moc3.sample`.
 */
class DecodedPageExportTest {
	private val sample: File? = System.getProperty("moc3.sample")?.let(::File)?.takeIf { it.isFile }

	/**
	 * The corpus sample opened the way File > Import MOC3 opens it, or null without a sample.
	 *
	 * @return Moc3Document? The loaded document.
	 */
	private fun loadSample(): Moc3Document? {
		val file = sample ?: return null
		val load = runBlocking { loadMoc3Document(PlatformFile(file), file.readBytes()) }

		return assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(load).document)
	}

	@Test
	fun theHandedOverPagesAreThePagePngsDecodedWithoutACopy() {
		val document = loadSample()

		if (document == null) {
			skipTest("moc3.sample not present; skipping the decoded-page export gate")
		}

		val pages = conversionPagesFor(document)
		assertEquals(document.textures.atlases.size, pages.size, "one conversion page per decoded page")

		for ((pageIndex, page) in pages.withIndex()) {
			val decoded = assertNotNull(page.decoded, "page $pageIndex carries its decoded pixels")
			assertSame(document.textures.atlases[pageIndex].rgba, decoded.rgba, "page $pageIndex is the document's own buffer, not a copy")
			assertContentEquals(PngCodec.read(page.pngBytes).rgba, decoded.rgba, "page $pageIndex decoded pixels are its PNG decoded")
		}
	}

	@Test
	fun anExportLeavesTheDocumentsPagesUntouched() {
		val document = loadSample()

		if (document == null) {
			skipTest("moc3.sample not present; skipping the decoded-page export gate")
		}

		val before = document.textures.atlases.map { page -> page.rgba.contentHashCode() }

		val rendered = renderCmo3Export(document, exportedModelFor(document, null), document.textures, "gate", nowMillis = 0L, obfuscateKey = 0)

		assertTrue(rendered.bytes.isNotEmpty(), "the export wrote a file")
		assertEquals(before, document.textures.atlases.map { page -> page.rgba.contentHashCode() }, "every page the viewport draws from is as it was")
	}
}