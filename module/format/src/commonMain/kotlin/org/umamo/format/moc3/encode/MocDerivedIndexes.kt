package org.umamo.format.moc3.encode

import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.model.RotationDeformer
import org.umamo.format.moc3.model.WarpDeformer

/**
 * Builds sections derived purely from the object lists: per-object keyform counts, prefix-sum
 * start columns into shared static tables, glue ids, and parameter snap type.
 *
 * Derived sections that depend on another producer's intermediates—such as per-form color
 * references (137–142), part-keyform offscreen rows (160), and parameter binding/key starts
 * (56, 103)—are emitted alongside those producers.  All identities here are verified against
 * the corpus by `UnmodeledSectionIdentityProbeTest`.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
public object MocDerivedIndexes {
	/**
	 * Builds all self-contained derived sections for [doc], keyed by section-table index.
	 *
	 * @param MocDocument doc The semantic model.
	 * @return Map Section index → element-region bytes.
	 */
	public fun derivedIndexSections(doc: MocDocument): Map<Int, ByteArray> {
		val sink = SectionSink(doc.version)

		/**
		 * Returns the exclusive prefix sums of [counts], starting at [base].
		 *
		 * @param List counts The per-object run lengths.
		 * @param Int  base   The value of entry 0.
		 * @return List<Int> The start column.
		 */
		fun prefixSum(counts: List<Int>, base: Int = 0): List<Int> {
			var running = base

			return counts.map { count ->
				val start = running
				running += count
				start
			}
		}

		// Per-object keyform counts.
		sink.putInts(Section.PART_KEYFORM_COUNT, doc.parts.map { it.drawOrderKeyforms.size })
		sink.putInts(Section.WARP_KEYFORM_COUNT, doc.deformers.filterIsInstance<WarpDeformer>().map { it.keyforms.size })
		sink.putInts(
			Section.ROTATION_KEYFORM_COUNT,
			doc.deformers.filterIsInstance<RotationDeformer>().map { it.keyforms.size },
		)

		// Start columns into shared static tables; section 78 (UVs) stores two floats per vertex.
		sink.putInts(Section.ARTMESH_UV_START, prefixSum(doc.artMeshes.map { it.vertexCount * 2 }))
		sink.putInts(Section.ARTMESH_INDEX_START, prefixSum(doc.artMeshes.map { it.triangleIndices.size }))
		// Offscreen masks precede drawable masks in section 80.
		sink.putInts(
			Section.ARTMESH_MASK_START,
			prefixSum(
				doc.artMeshes.map { it.maskDrawableIndices.size },
				base = doc.offscreens.sumOf { it.maskIndices.size },
			),
		)

		sink.putInts(Section.RENDER_ORDER_CHILD_START, prefixSum(doc.renderOrderGroups.map { it.children.size }))

		// Section 55 (PARAM_SNAP_TYPE): constant 3 in every corpus sample (v1 through v6).
		sink.putInts(Section.PARAM_SNAP_TYPE, List(doc.parameters.size) { SNAP_TYPE })

		sink.putIds(Section.GLUE_ID, doc.glues.map { it.id })

		return sink.toMap()
	}

	/** The only snap type any corpus model uses; see [Section.PARAM_SNAP_TYPE]. */
	private const val SNAP_TYPE: Int = 3
}