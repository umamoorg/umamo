package org.umamo.interop.moc3

import org.umamo.format.moc3.Moc3
import org.umamo.format.moc3.encode.MocEncoder
import org.umamo.format.moc3.encode.MocLowering
import org.umamo.format.moc3.io.LittleEndianReader
import org.umamo.format.moc3.moc.MocCodec
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.moc.Section
import org.umamo.interop.moc3.export.Moc3Export
import org.umamo.interop.moc3.import.Moc3Import
import org.umamo.testkit.skipTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Verifies `CountInfo` consistency on reference-free MOC3 export across corpus models (each model's
 * own version and V53).
 *
 * Checks `KEY_POSITIONS` (field 14), `KEYFORM_BINDING_START` (field 12), color tables (fields 23
 * and 24), v6 offscreen tables (fields 0 and 6), parameter key run bounds (s103/s104), and that
 * `MocEncoder.bakeFresh` output reads back cleanly.  Skips when `moc3.samples` is absent.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
class Moc3ExportCountInfoTest {
	private val samplesDir: File? = System.getProperty("moc3.samples")?.let(::File)?.takeIf { it.isDirectory }

	private fun samples(): List<File> =
		samplesDir
			?.walkTopDown()
			// work/ holds our own bake outputs - same models, no new coverage.
			?.filter { it.isFile && it.extension == "moc3" && it.parentFile?.name != "work" }
			?.sortedBy { it.name }
			?.toList()
			.orEmpty()

	/**
	 * Reads a lowered section back as an [IntArray].
	 *
	 * @param Map        sections The lowered section map, keyed by table index.
	 * @param Section    section  The section to read.
	 * @param MocVersion version  The version whose table index applies.
	 * @return IntArray The decoded values, empty when the section is absent.
	 */
	private fun intsOf(sections: Map<Int, ByteArray>, section: Section, version: MocVersion): IntArray {
		val bytes = sections[section.indexIn(version)] ?: return IntArray(0)
		val reader = LittleEndianReader(bytes)

		return IntArray(bytes.size / 4) { reader.readInt32() }
	}

	@Test
	fun freshlyExportedDocumentsDeclareTheSectionsTheyCarry() {
		val files = samples()

		if (files.isEmpty()) {
			skipTest("moc3.samples not present; skipping export CountInfo gate")
		}

		val failures = ArrayList<String>()
		var covered = 0
		var withKeyPositions = 0

		for (file in files) {
			val source = Moc3.decode(MocCodec.read(file.readBytes()))
			val puppet = Moc3Import.fromMocDocument(source, displayInfo = null)

			for (targetVersion in listOf(source.version, MocVersion.V53)) {
				val exported = Moc3Export.toMocDocument(puppet, targetVersion).document
				val lowered = MocLowering.lower(exported)
				val countInfo = intsOf(lowered, Section.COUNT_INFO, targetVersion)
				val label = "${file.name} → ${targetVersion.name}"
				covered++

				val keyPositions = lowered[Section.KEY_POSITIONS.indexIn(targetVersion)] ?: ByteArray(0)

				if (keyPositions.isNotEmpty()) {
					withKeyPositions++
				}

				if (countInfo[14] * 4 != keyPositions.size) {
					failures.add(
						"$label: CountInfo[14] declares ${countInfo[14]} floats but KEY_POSITIONS carries" +
							" ${keyPositions.size / 4}",
					)
				}

				val bindingStart = intsOf(lowered, Section.KEYFORM_BINDING_START, targetVersion)

				if (countInfo[12] != bindingStart.size) {
					failures.add(
						"$label: CountInfo[12] declares ${countInfo[12]} bindings but s73 carries ${bindingStart.size}",
					)
				}

				val colorRows = intsOf(lowered, Section.COLOR_MULTIPLY_R, targetVersion).size

				if (countInfo[23] != colorRows || countInfo[24] != colorRows) {
					failures.add(
						"$label: CountInfo[23]/[24] declare ${countInfo[23]}/${countInfo[24]} color rows but the tables" +
							" carry $colorRows",
					)
				}

				if (targetVersion.byteValue >= 6) {
					val partEntries = intsOf(lowered, Section.OFFSCREEN_BY_PART, targetVersion).size
					val partKeyformEntries = intsOf(lowered, Section.PART_KEYFORM_OFFSCREEN_ROW, targetVersion).size

					if (partEntries != countInfo[0]) {
						failures.add("$label: OFFSCREEN_BY_PART carries $partEntries entries for ${countInfo[0]} parts")
					}

					if (partKeyformEntries != countInfo[6]) {
						failures.add(
							"$label: PART_KEYFORM_OFFSCREEN_ROW carries $partKeyformEntries entries for ${countInfo[6]} part keyforms",
						)
					}
				}

				// Sections 103/104 index into the buffer sized by CountInfo[14].
				val keyStart = intsOf(lowered, Section.PARAM_KEY_START, targetVersion)
				val keyCount = intsOf(lowered, Section.PARAM_KEY_COUNT, targetVersion)

				if (keyStart.isNotEmpty()) {
					val lastRunEnd = keyStart.last() + keyCount.last()

					if (lastRunEnd > countInfo[14]) {
						failures.add("$label: parameter key runs end at $lastRunEnd, past the declared ${countInfo[14]}")
					}
				}

				// Verify the baked output survives re-reading.
				val baked = MocEncoder.bakeFresh(targetVersion, exported)
				MocCodec.read(baked)
			}
		}

		failures.forEach { failureMessage -> println("[export-countinfo] FAIL $failureMessage") }
		assertTrue(failures.isEmpty(), "exported CountInfo disagrees with its sections:\n" + failures.joinToString("\n"))
		println("[export-countinfo] $covered exports checked, $withKeyPositions with a non-empty KEY_POSITIONS")
		// Require at least one export to exercise the KEY_POSITIONS union region.
		assertTrue(withKeyPositions > 0, "no exported document carried KEY_POSITIONS - the gate covered nothing")
	}
}