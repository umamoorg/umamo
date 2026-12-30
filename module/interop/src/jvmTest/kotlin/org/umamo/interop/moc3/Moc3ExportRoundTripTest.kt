package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.interop.fidelity.FidelityGate
import org.umamo.interop.fidelity.FidelityLedger
import org.umamo.interop.fidelity.compareMocDocuments
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies the reference-free MOC3 round trip (`moc3 -> PuppetModel -> moc3`) across corpus v1-v6
 * models, and checks that a second round trip produces identical bytes.
 *
 * Compares objects by id through [compareMocDocuments] (excluding keyform-binding numbering).
 * Parameters retain file order and are compared positionally.
 */
class Moc3ExportRoundTripTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	/** The MOC3 versions covered by export. */
	private val supportedVersions = setOf(1, 2, 3, 4, 5, 6)

	private fun samples(): List<File> =
		samplesDir
			?.walkTopDown()
			// work/ holds our own bake outputs - same models, no new coverage.
			?.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
			?.sortedBy { it.name }
			?.toList()
			.orEmpty()

	@Test
	fun exportedDocumentMatchesTheImportedOne() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping export round trip")
		}

		val failures = ArrayList<String>()
		val ledger = FidelityLedger(FidelityGate.MOC3_ROUND_TRIP)
		var covered = 0

		for (file in files) {
			val source = Moc3.read(file.readBytes())

			if (source.version.byteValue !in supportedVersions) {
				continue
			}

			covered++
			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)
			val writtenBytes = Moc3.write(Moc3Export.toMocDocument(puppet, source.version).document)
			val exported = Moc3.read(writtenBytes)
			ledger.record(file.name, compareMocDocuments(source, exported))

			/**
			 * Records a mismatch against this file.
			 *
			 * @param String what     What differed.
			 * @param Any?   expected The source's value.
			 * @param Any?   actual   The exported value.
			 */
			fun check(what: String, expected: Any?, actual: Any?) {
				if (expected != actual) {
					failures.add("${file.name}: $what expected=$expected actual=$actual")
				}
			}

			// Parameters keep their file order (nothing reorders them), so compare positionally.
			for (index in source.parameters.indices) {
				check("parameter[$index]", source.parameters.getOrNull(index), exported.parameters.getOrNull(index))
			}

			// Meshes keep their exact keyform count because geometry axes are preserved through compaction.
			val sourceMeshesById = source.artMeshes.associateBy { it.id }

			for (mesh in exported.artMeshes) {
				val expected = sourceMeshesById[mesh.id] ?: continue
				check("mesh ${mesh.id} keyform count", expected.keyforms.size, mesh.keyforms.size)
			}

			// MOC3 v6 offscreens must have one keyform row per cell of their owner part's grid.
			for (offscreen in exported.offscreens) {
				val owner = exported.parts.getOrNull(offscreen.ownerPartIndex) ?: continue
				check("offscreen(${owner.id}) keyform rows", owner.drawOrderKeyforms.size, offscreen.keyforms.size)
			}

			val secondBytes = Moc3.write(Moc3Export.toMocDocument(Moc3Import.fromMocDocument(exported, displayInfo = null), source.version).document)

			if (!secondBytes.contentEquals(writtenBytes)) {
				val limit = minOf(writtenBytes.size, secondBytes.size)
				val firstDifference = (0 until limit).firstOrNull { offset -> writtenBytes[offset] != secondBytes[offset] } ?: limit
				failures.add(
					"${file.name}: a second trip changed the file Umamo wrote (sizes ${writtenBytes.size} and ${secondBytes.size}, first difference at byte $firstDifference)",
				)
			}
		}

		assertTrue(covered > 0, "no v1-v6 corpus model to round trip")
		ledger.tallyLines().forEach(::println)
		failures.addAll(0, ledger.problems())
		println("[export] round-tripped $covered v1-v6 models, ${failures.size} mismatches")
		assertEquals(emptyList(), failures.take(25), "export round trip diverged")
	}
}