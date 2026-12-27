package org.umamo.format.moc3.encode

import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.io.LittleEndianWriter
import org.umamo.format.moc3.moc.ElementType
import org.umamo.format.moc3.moc.MocModel
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.moc.Section

/**
 * Serializes an ordered list of section payloads into a `.moc3` binary (header, offset table, and
 * aligned sections).
 *
 * Sections align to 64 bytes (4 bytes for identifier sections), matching the official editor.
 * [bake] carries any unsynthesized sections from a reference container; [bakeFresh] synthesizes
 * every section from the document alone.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §4, §7</a>
 */
public object MocEncoder {
	private const val HEADER_SIZE: Int = 64
	private val MAGIC: ByteArray = byteArrayOf(0x4D, 0x4F, 0x43, 0x33) // "MOC3"
	private const val SECTION_ALIGN: Int = 64

	/** Identifier-valued sections align to 4 rather than 64; see [sectionAlignments]. */
	private const val ID_SECTION_ALIGN: Int = 4
	private const val BUFFER_ALIGN: Int = 64

	/**
	 * Rounds [value] up to the next multiple of [alignment].
	 *
	 * @param Int value     The value to align.
	 * @param Int alignment The alignment boundary (e.g. 64).
	 * @return Int The smallest multiple of [alignment] >= [value].
	 */
	private fun align(value: Int, alignment: Int): Int = (value + alignment - 1) / alignment * alignment

	/**
	 * Frames [sections] (in table-index order) into a `.moc3` binary for [versionByte].
	 *
	 * @param Int     versionByte The moc version byte (1..6).
	 * @param Boolean isBigEndian The endian flag (false for all shipped files).
	 * @param List    sections    Section payloads in table order; section k is placed at `table[k]`.
	 * @return ByteArray The complete `.moc3` bytes.
	 */
	public fun encode(versionByte: Int, isBigEndian: Boolean, sections: List<ByteArray>): ByteArray {
		val sectionTotal = sections.size
		// Reserve the editor's fixed header + offset-table region (0x7C0 for v1-v5, 0x16C0 for v6)
		// so the runtime never reads past live offsets into section data.
		val headerRegion = if (versionByte >= 6) 0x16C0 else 0x7C0
		require(HEADER_SIZE + sectionTotal * 4 <= headerRegion) {
			"offset table ($sectionTotal entries) overruns the $headerRegion-byte header region"
		}
		val firstOffset = headerRegion
		val alignmentByIndex = sectionAlignments(versionByte, sectionTotal)
		val offsets = IntArray(sectionTotal)
		var cursor = firstOffset

		for (sectionIndex in 0 until sectionTotal) {
			// Align each section's start to its own alignment; empty sections still record the cursor.
			cursor = align(cursor, alignmentByIndex[sectionIndex])
			offsets[sectionIndex] = cursor
			cursor += sections[sectionIndex].size
		}

		val writer = LittleEndianWriter(align(cursor, BUFFER_ALIGN))
		writer.writeBytes(MAGIC) // MOC3 header: magic "MOC3" @ +0x00
		writer.writeU8(versionByte) // MOC3 header: version @ +0x04
		writer.writeU8(if (isBigEndian) 1 else 0) // MOC3 header: endian flag @ +0x05
		writer.zeroPad(HEADER_SIZE - writer.position) // reserved @ +0x06
		for (offset in offsets) writer.writeInt32(offset) // MOC3 offset table @ +0x40
		writer.zeroPad(firstOffset - writer.position) // Pad offset table to section data region.

		for (sectionIndex in 0 until sectionTotal) {
			// Pad up to this section's recorded table offset.
			writer.zeroPad(offsets[sectionIndex] - writer.position)
			writer.writeBytes(sections[sectionIndex])
		}

		writer.alignTo(BUFFER_ALIGN)

		return writer.toByteArray()
	}

	/**
	 * Returns the start alignment required for each section index of [versionByte]: 4 bytes for
	 * identifier sections and 64 bytes for everything else, matching the official editor.
	 *
	 * @param Int versionByte  The moc version byte.
	 * @param Int sectionTotal The number of table slots.
	 * @return IntArray The per-index alignment in bytes.
	 */
	private fun sectionAlignments(versionByte: Int, sectionTotal: Int): IntArray {
		val alignments = IntArray(sectionTotal) { SECTION_ALIGN }
		// Fall back to 64-byte alignment for unrecognized versions.
		val version = MocVersion.entries.firstOrNull { it.byteValue == versionByte } ?: return alignments

		for (section in Section.entries) {
			if (section.element != ElementType.ID) {
				continue
			}

			val index = section.indexIn(version)

			if (index in 0 until sectionTotal) {
				alignments[index] = ID_SECTION_ALIGN
			}
		}

		return alignments
	}

	/**
	 * Re-frames an existing [MocModel]'s sections into a valid `.moc3` without re-lowering.
	 *
	 * Used to verify the serializer independently of lowering; use
	 * [org.umamo.format.moc3.moc.MocCodec.write] when byte-identical output is needed.
	 *
	 * @param MocModel model A parsed container.
	 * @return ByteArray The repacked `.moc3` bytes.
	 */
	public fun repack(model: MocModel): ByteArray =
		encode(model.versionByte, model.isBigEndian, model.sectionBytesInOrder())

	/**
	 * Bakes [doc] to `.moc3` bytes, synthesizing all covered sections and carrying any
	 * unsynthesized sections from [reference].
	 *
	 * For every current corpus model the carried set is empty (`MocBakeFreshCoverageTest`);
	 * carrying exists for sections introduced by future format versions.
	 *
	 * @param MocModel    reference The source container providing version and carried sections.
	 * @param MocDocument doc       The semantic model to bake.
	 * @return ByteArray The `.moc3` bytes.
	 */
	public fun bake(reference: MocModel, doc: MocDocument): ByteArray {
		val synthesized = synthesize(doc)
		// Grow past reference.sectionCount when a stripped container omits trailing slots.
		val tableSize = maxOf(reference.sectionCount, sectionCount(reference.version))
		val sections =
			List(tableSize) { index ->
				synthesized[index] ?: (reference.section(index) ?: ByteArray(0))
			}

		return encode(reference.versionByte, reference.isBigEndian, sections)
	}

	/**
	 * Bakes [doc] with no reference container, emitting undefined sections for [version] as empty.
	 *
	 * @param MocVersion  version     The moc version to emit; must match [doc]'s version.
	 * @param MocDocument doc         The semantic model.
	 * @param Boolean     isBigEndian The endian flag (false for all shipped files).
	 * @return ByteArray The `.moc3` bytes.
	 */
	public fun bakeFresh(version: MocVersion, doc: MocDocument, isBigEndian: Boolean = false): ByteArray {
		// Reject mismatches so sections for one version are never packed with values for another.
		require(version == doc.version) { "bakeFresh version $version does not match the document's ${doc.version}" }
		val synthesized = synthesize(doc)
		val sections = List(sectionCount(version)) { index -> synthesized[index] ?: ByteArray(0) }

		return encode(version.byteValue, isBigEndian, sections)
	}

	/**
	 * Returns the section indices [bakeFresh] synthesizes for [doc].
	 *
	 * @param MocDocument doc The semantic model.
	 * @return Set<Int> The produced section indices.
	 */
	public fun bakeFreshCoverage(doc: MocDocument): Set<Int> = synthesize(doc).keys

	/**
	 * Lowers [doc] into all synthesizable sections, keyed by section-table index.
	 *
	 * @param MocDocument doc The semantic model.
	 * @return Map Section index → element-region bytes.
	 */
	private fun synthesize(doc: MocDocument): Map<Int, ByteArray> = MocLowering.lower(doc)

	/**
	 * Returns the section-table length the official editor emits for [version].
	 *
	 * Confirmed on corpus samples for v1 (101), v3 (102), v4 (137), v5 (152), and v6 (167); v2
	 * (102) is unsampled and follows the version gates (+1 at 3.3, +35 at 4.2, +15 at 5.0).
	 * Exhaustive over [MocVersion] so adding a version forces a deliberate entry.
	 *
	 * @param MocVersion version The moc version.
	 * @return Int The section count.
	 */
	public fun sectionCount(version: MocVersion): Int =
		when (version) {
			MocVersion.V30 -> 101
			MocVersion.V33, MocVersion.V40 -> 102
			MocVersion.V42 -> 137
			MocVersion.V50 -> 152
			MocVersion.V53 -> 167
		}
}

/**
 * Returns section payloads in table-index order, substituting empty byte arrays for absent slots.
 *
 * @return List<ByteArray> Each section's raw bytes, in table order.
 */
internal fun MocModel.sectionBytesInOrder(): List<ByteArray> = List(sectionCount) { section(it) ?: ByteArray(0) }