package org.umamo.format.moc3

import org.umamo.format.moc3.encode.MocEncoder
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.Section
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that [MocEncoder.bakeFresh] synthesizes every non-empty section present in the corpus.
 * Unlike [MocEncoder.bake], which carries unproduced sections from a source container, a fresh bake
 * emits empty data for anything it does not produce.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
class MocBakeFreshCoverageTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	private fun samples(): List<File> =
		samplesDir?.walkTopDown()?.filter { it.isFile && it.extension == "moc3" }?.sortedBy { it.name }?.toList()
			?: emptyList()

	/**
	 * Sections still carried instead of synthesized.  Empty while every corpus section is produced.
	 */
	private val knownUnproduced = emptySet<Section>()

	@Test
	fun freshBakeCoversEverySectionExceptTheKnownGaps() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping fresh bake coverage test")
		}

		val missingOverall = LinkedHashSet<String>()
		var totalProduced = 0
		var totalPresent = 0

		for (file in files) {
			val model = MocCodec.read(file.readBytes())
			val document = Moc3.decode(model)
			val produced = MocEncoder.bakeFreshCoverage(document)
			val nameByIndex =
				Section.entries
					.mapNotNull { section -> section.indexIn(document.version).takeIf { it >= 0 }?.to(section) }
					.toMap()
			// Empty indices in a given model need no producer.
			val presentIndices = (0 until model.sectionCount).filter { (model.section(it)?.size ?: 0) > 0 }
			totalPresent += presentIndices.size
			totalProduced += presentIndices.count { it in produced }

			for (index in presentIndices) {
				if (index !in produced) {
					missingOverall.add(nameByIndex[index]?.name ?: "index $index")
				}
			}
		}

		assertEquals(
			knownUnproduced.map { it.name }.toSortedSet(),
			missingOverall.toSortedSet(),
			"the set of unproduced sections changed",
		)
		assertTrue(totalPresent > 0, "no sections were examined")
		println(
			"[fresh-coverage] $totalProduced/$totalPresent present sections synthesized across ${files.size} " +
				"models; ${missingOverall.size} distinct sections still carried",
		)
	}
}