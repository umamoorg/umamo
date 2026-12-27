package org.umamo.format.moc3.encode

import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.moc.ElementType
import org.umamo.format.moc3.moc.Section

/**
 * Builds the zero-filled 8-byte runtime-slot sections that lead each object block (MOC3 §5.6).
 *
 * The runtime populates these after memory-casting the file, so they carry no authored data, but
 * each array must match its object count to avoid out-of-bounds reads after edits.  Verified
 * all-zero across the corpus by `UnmodeledSectionIdentityProbeTest`.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
public object MocRuntimeSlots {
	/**
	 * Builds all runtime-slot sections for [doc], keyed by section-table index.
	 *
	 * @param MocDocument doc The semantic model.
	 * @return Map Section index → zero bytes sized to the owning object list.
	 */
	public fun runtimeSlotSections(doc: MocDocument): Map<Int, ByteArray> {
		val sink = SectionSink(doc.version)

		/**
		 * Writes a zero-filled slot array sized for [objectCount] objects.
		 *
		 * @param Section section     The runtime-slot section.
		 * @param Int     objectCount The number of objects.
		 */
		fun put(section: Section, objectCount: Int) = sink.putZeros(section, objectCount * ElementType.U64.size)

		put(Section.PART_RUNTIME_SLOT, doc.parts.size)
		put(Section.DEFORMER_RUNTIME_SLOT, doc.deformers.size)
		// Art meshes open with four 8-byte runtime slots (header plus three reserved/unknown).
		put(Section.ARTMESH_RUNTIME_SLOT, doc.artMeshes.size)
		put(Section.ARTMESH_RUNTIME_SLOT_A, doc.artMeshes.size)
		put(Section.ARTMESH_RUNTIME_SLOT_B, doc.artMeshes.size)
		put(Section.ARTMESH_RUNTIME_SLOT_C, doc.artMeshes.size)
		put(Section.PARAM_RUNTIME_SLOT, doc.parameters.size)
		put(Section.PARAM_RUNTIME_SLOT_A, doc.parameters.size)
		put(Section.GLUE_RUNTIME_SLOT, doc.glues.size)
		put(Section.OFFSCREEN_RUNTIME_SLOT, doc.offscreens.size)

		return sink.toMap()
	}
}