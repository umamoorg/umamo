package org.umamo.format.moc3.encode

import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.moc.Section

/**
 * Lowers a [MocDocument] into deterministic section payloads (the semantic half of baking).
 *
 * Work is split by concern: structure ([structuralSections]), keyform value tables
 * ([valueTableSections]), color tables ([colorSections]), glue/render-order/offscreen tables
 * ([auxiliarySections]), parameter-binding grid ([keyformGridSections]), blend shapes
 * ([blendShapeSections]), zero-filled runtime slots ([MocRuntimeSlots]), self-contained derived
 * columns ([MocDerivedIndexes]), and CountInfo ([countInfoSection]).  Shared derivations live in
 * [MocLoweringContext]; writes go through [SectionSink].
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5, §7</a>
 */
public object MocLowering {
	/**
	 * Lowers [doc] to all synthesized sections, keyed by section-table index.
	 *
	 * Fails if two producers claim the same section index so silent overwrites cannot happen.
	 *
	 * @param MocDocument doc The semantic model.
	 * @return Map Section index → element-region bytes (no trailing padding).
	 */
	public fun lower(doc: MocDocument): Map<Int, ByteArray> {
		val context = MocLoweringContext(doc)
		val merged = LinkedHashMap<Int, ByteArray>()
		val claimedBy = HashMap<Int, String>()

		/**
		 * Adds a producer's sections to [merged], failing if any index is already claimed.
		 *
		 * @param String producerName The producer's name, used in the error message.
		 * @param Map    produced     The section index → element-region bytes map.
		 */
		fun merge(producerName: String, produced: Map<Int, ByteArray>) {
			for ((index, bytes) in produced) {
				val previousProducer = claimedBy.put(index, producerName)
				require(previousProducer == null) {
					val sectionName = Section.entries.firstOrNull { it.indexIn(doc.version) == index }?.name ?: "unmodeled"
					"section $index ($sectionName) claimed by both $previousProducer and $producerName"
				}
				merged[index] = bytes
			}
		}

		merge("structural", structuralSections(context))
		merge("valueTables", valueTableSections(context))
		merge("color", colorSections(context))
		merge("auxiliary", auxiliarySections(context))
		merge("keyformGrid", keyformGridSections(context))
		merge("blendShapes", blendShapeSections(context))
		merge("runtimeSlots", MocRuntimeSlots.runtimeSlotSections(doc))
		merge("derivedIndexes", MocDerivedIndexes.derivedIndexSections(doc))
		merge("countInfo", mapOf(Section.COUNT_INFO.indexIn(doc.version) to countInfoSection(context)))

		return merged
	}
}