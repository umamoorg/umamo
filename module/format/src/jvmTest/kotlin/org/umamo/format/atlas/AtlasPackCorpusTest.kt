package org.umamo.format.atlas

import org.umamo.format.art.ArtReader
import org.umamo.format.art.SourceLayerKind
import org.umamo.format.art.locateLayeredCorpusSamples
import org.umamo.format.png.PngCodec
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Packs every layered corpus sample (PSD, CLIP, KRA) and asserts packer invariants on real art.
 * Corpus-gated: skips when test/corpus is absent.
 *
 * Checks that packed tiles round-trip byte-for-byte, tiles stay separated by the gutter, pages
 * survive a PNG round trip, and packing is deterministic.
 */
class AtlasPackCorpusTest {
	@Test
	fun packingInvariantsHoldOnCorpusDocuments() {
		val samples = locateLayeredCorpusSamples()

		if (samples.isEmpty()) {
			skipTest("no test/corpus directory; skipping atlas-pack corpus test")
		}

		var packedSampleCount = 0

		for ((sample, reader) in samples) {
			if (checkSample(sample, reader)) {
				packedSampleCount++
			}
		}

		if (packedSampleCount == 0) {
			skipTest("no corpus sample has a raster layer to pack")
		}
	}

	/**
	 * Packs one sample's raster layers and asserts the invariants.
	 *
	 * @param File      sample The layered source file to read.
	 * @param ArtReader reader The reader that decodes it.
	 * @return Boolean Whether the sample contained raster layers and was packed.
	 */
	private fun checkSample(sample: File, reader: ArtReader): Boolean {
		val options = AtlasPackOptions(maxPageSize = 4096)
		val art = reader.read(sample.readBytes())
		val items = art.atlasPackItems { layer -> layer.kind == SourceLayerKind.Raster }

		if (items.isEmpty()) {
			println("checked ${sample.name}: no raster layers")

			return false
		}

		val startNanos = System.nanoTime()
		val result = packAtlas(items, options)
		val packedNanos = System.nanoTime()

		assertEquals(
			items.map { item -> item.key }.sorted(),
			(result.placements.map { placement -> placement.key } + result.skipped.map { skip -> skip.key }).sorted(),
			"${sample.name}: every layer must be placed or reported",
		)
		assertTilesRoundTripByteExact(items, result)
		assertNoTileOverlap(result, options.gutter)

		for ((pageIndex, page) in result.pages.withIndex()) {
			val decoded = PngCodec.read(PngCodec.write(page))
			assertEquals(page.width, decoded.width, "${sample.name}: page $pageIndex width survives PNG")
			assertEquals(page.height, decoded.height, "${sample.name}: page $pageIndex height survives PNG")
			assertContentEquals(page.rgba, decoded.rgba, "${sample.name}: page $pageIndex pixels survive PNG")
		}

		val repacked = packAtlas(items, options)
		assertContentEquals(
			result.placements,
			repacked.placements,
			"${sample.name}: an unchanged document must repack identically",
		)

		for (pageIndex in result.pages.indices) {
			assertContentEquals(
				result.pages[pageIndex].rgba,
				repacked.pages[pageIndex].rgba,
				"${sample.name}: page $pageIndex pixels must repack identically",
			)
		}

		val occupancy =
			result.pages.indices.joinToString(", ") { pageIndex ->
				val page = result.pages[pageIndex]
				"${page.width}x${page.height} ${(result.pageOccupancy(pageIndex) * 100f).toInt()}%"
			}
		// Real artwork can exceed a 4096 page (ricardo_en.clip); reporting it without downscaling is
		// expected packer behavior.
		val oversized = result.skipped.filter { skip -> skip.reason == AtlasPackSkipReason.LargerThanPage }
		val oversizedNote =
			if (oversized.isEmpty()) {
				""
			} else {
				", oversized: ${oversized.joinToString(", ") { skip -> skip.key }}"
			}
		println(
			"checked ${sample.name}: ${result.placements.size} packed, ${result.skipped.size} skipped, " +
				"${result.pages.size} page(s) [$occupancy], ${(packedNanos - startNanos) / 1_000_000} ms$oversizedNote",
		)

		return true
	}
}