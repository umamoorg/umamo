package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that channel compaction during import does not change what MOC3 export writes.
 *
 * Imports each corpus model with compaction on and off, exports both, and checks that owners with
 * geometry match identically and geometry-less owners (parts, glues) match or collapse a constant
 * track to a single equal value.
 */
class Moc3ExportCompactionTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	/** The MOC3 versions covered by export. */
	private val supportedVersions = setOf(1, 2, 3, 4, 5, 6)

	private fun samples(): List<File> =
		samplesDir
			?.walkTopDown()
			?.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
			?.sortedBy { it.name }
			?.toList()
			.orEmpty()

	/**
	 * Asserts a geometry-less owner's track either kept its shape or collapsed value-preservingly.
	 *
	 * @param ArrayList  failures  The shared collector.
	 * @param String     fileName  The model being checked.
	 * @param String     what      The owner and channel being checked.
	 * @param FloatArray control   The uncompacted values.
	 * @param FloatArray collapsed The compacted values.
	 */
	private fun checkCollapsed(
		failures: ArrayList<String>,
		fileName: String,
		what: String,
		control: FloatArray,
		collapsed: FloatArray,
	) {
		if (control.contentEquals(collapsed)) {
			return
		}

		if (collapsed.size == 1 && control.all { value -> value == collapsed[0] }) {
			// All cells held the same value, so collapsing to one cell is value-preserving.
			return
		}

		failures.add(
			"$fileName: $what collapsed lossily (uncompacted=${control.toList().take(4)} " +
				"compacted=${collapsed.toList().take(4)})",
		)
	}

	@Test
	fun compactionDoesNotChangeWhatTheExportWrites() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping export compaction test")
		}

		val failures = ArrayList<String>()
		var covered = 0

		for (file in files) {
			val source = Moc3.decode(MocCodec.read(file.readBytes()))

			if (source.version.byteValue !in supportedVersions) {
				continue
			}

			covered++
			val compacted =
				Moc3Export.toMocDocument(
					Moc3Import.fromMocDocument(source, displayInfo = null, compactChannels = true),
					source.version,
				).document
			val uncompacted =
				Moc3Export.toMocDocument(
					Moc3Import.fromMocDocument(source, displayInfo = null, compactChannels = false),
					source.version,
				).document

			/**
			 * Records a divergence between the two exports.
			 *
			 * @param String what     What differed.
			 * @param Any?   expected The uncompacted (control) value.
			 * @param Any?   actual   The compacted value.
			 */
			fun check(what: String, expected: Any?, actual: Any?) {
				if (expected != actual) {
					failures.add("${file.name}: $what uncompacted=$expected compacted=$actual")
				}
			}

			// Document types implement structural equality over their arrays.
			check("parameters", uncompacted.parameters, compacted.parameters)
			val compactedParts = compacted.parts.associateBy { it.id }

			for (part in uncompacted.parts) {
				val other = compactedParts[part.id] ?: continue
				check("part ${part.id} parent", part.parentPartIndex, other.parentPartIndex)
				check("part ${part.id} visibility", part.isVisible, other.isVisible)
				checkCollapsed(failures, file.name, "part ${part.id} draw order", part.drawOrderKeyforms, other.drawOrderKeyforms)
			}

			check("deformers", uncompacted.deformers, compacted.deformers)
			// Geometry-less owners may collapse constant tracks to one cell; verify value preservation.
			val compactedGlues = compacted.glues.associateBy { it.id }

			for (glue in uncompacted.glues) {
				val other = compactedGlues[glue.id] ?: continue
				check("glue ${glue.id} mesh pair", glue.meshAIndex to glue.meshBIndex, other.meshAIndex to other.meshBIndex)
				check("glue ${glue.id} pairs", glue.pairs, other.pairs)
				checkCollapsed(failures, file.name, "glue ${glue.id} intensity", glue.intensityKeyforms, other.intensityKeyforms)
			}

			// Field-level for art meshes: dumping whole objects buries which value moved.
			val compactedMeshes = compacted.artMeshes.associateBy { it.id }

			for (mesh in uncompacted.artMeshes) {
				val other = compactedMeshes[mesh.id] ?: continue
				check("mesh ${mesh.id} keyform count", mesh.keyforms.size, other.keyforms.size)
				check("mesh ${mesh.id} binding", mesh.keyformBindingIndex, other.keyformBindingIndex)

				for (keyIndex in mesh.keyforms.indices) {
					val uncompactedKeyform = mesh.keyforms.getOrNull(keyIndex) ?: continue
					val compactedKeyform = other.keyforms.getOrNull(keyIndex) ?: continue

					if (!uncompactedKeyform.vertexPositions.contentEquals(compactedKeyform.vertexPositions)) {
						val worst =
							uncompactedKeyform.vertexPositions.indices.maxByOrNull { component ->
								kotlin.math.abs(uncompactedKeyform.vertexPositions[component] - (compactedKeyform.vertexPositions.getOrNull(component) ?: 0f))
							} ?: 0
						failures.add(
							"${file.name}: mesh ${mesh.id} keyform $keyIndex positions differ at $worst " +
								"uncompacted=${uncompactedKeyform.vertexPositions.getOrNull(worst)} compacted=${compactedKeyform.vertexPositions.getOrNull(worst)}",
						)
					}

					check("mesh ${mesh.id} keyform $keyIndex opacity", uncompactedKeyform.opacity, compactedKeyform.opacity)
					check("mesh ${mesh.id} keyform $keyIndex drawOrder", uncompactedKeyform.drawOrder, compactedKeyform.drawOrder)
				}
			}

			check("render-order groups", uncompacted.renderOrderGroups, compacted.renderOrderGroups)
			check("binding count", uncompacted.bindings.size, compacted.bindings.size)

			for (index in uncompacted.bindings.indices) {
				check("binding[$index]", uncompacted.bindings.getOrNull(index), compacted.bindings.getOrNull(index))
			}
		}

		assertTrue(covered > 0, "no v1-v6 corpus model to compare")
		println("[export] compaction-invariant across $covered v1-v6 models, ${failures.size} divergences")
		assertEquals(emptyList(), failures.take(15), "compaction changed the exported document")
	}
}