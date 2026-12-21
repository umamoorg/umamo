package org.umamo.format.moc3.encode

import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.model.BlendShape
import org.umamo.format.moc3.model.BlendShapeTarget

/**
 * Builds the blend-shape sections from [context] (MOC3 v4+ §5.6: sections 115–136 and the
 * per-kind object trios 125–130, 143–148).
 *
 * @param MocLoweringContext context The shared lowering state.
 * @return Map Section index → element-region bytes.  Empty only when the document has no
 *             parameters; v4+ documents without blend shapes still emit sections 115/116.
 */
internal fun blendShapeSections(context: MocLoweringContext): Map<Int, ByteArray> {
	val doc = context.doc
	val sink = SectionSink(doc.version)
	val layout = context.blendLayout

	// Sections 115/116 (MOC3 v4+ §5.6): per-parameter binding ranges.  A parameter with no
	// bindings stores begin = 0 (or -1 if it is a blend-shape parameter), not the running cursor.
	//
	// Emitted on every v4+ document with parameters, including blend-free ones; SectionSink drops
	// both below v4.  Skipped when there are no parameters so an empty override does not replace
	// a carried section from the reference file in MocEncoder.bake.
	if (doc.parameters.isNotEmpty()) {
		sink.putInts(Section.BLENDSHAPE_PARAMETER_BEGIN, layout.parameterBegin.toList())
		sink.putInts(Section.BLENDSHAPE_PARAMETER_COUNT, layout.parameterBindingCount.toList())
	}

	if (!context.hasBlendShapes) {
		return sink.toMap()
	}

	// Sections 117-119: per-binding key runs (float offsets into KEY_POSITIONS past the
	// main-grid region) and neutral key indices.
	val mainGridKeyTotal = context.mainGridKeyTotal
	val bindingKeyOffsets = ArrayList<Int>()
	var bindingKeyCursor = mainGridKeyTotal

	for (bindingKeys in layout.bindingKeys) {
		bindingKeyOffsets.add(bindingKeyCursor)
		bindingKeyCursor += bindingKeys.size
	}

	sink.putInts(Section.BLENDSHAPE_BINDING_KEY_OFFSET, bindingKeyOffsets)
	sink.putInts(Section.BLENDSHAPE_BINDING_KEY_COUNT, layout.bindingKeys.map { it.size })
	sink.putInts(Section.BLENDSHAPE_BINDING_NEUTRAL, layout.bindingNeutral.toList())

	// Sections 120-122: binding index, value-table base (after base keyforms for that kind),
	// and key count per record.
	sink.putInts(Section.BLENDSHAPE_RECORD_BINDING, layout.bindingIndexOfRecord.toList())
	val warps = context.warps
	val rotations = context.rotations
	val kindCursors =
		hashMapOf(
			BlendShapeTarget.WARP to warps.sumOf { it.keyforms.size },
			BlendShapeTarget.ART_MESH to doc.artMeshes.sumOf { it.keyforms.size },
			BlendShapeTarget.ROTATION to rotations.sumOf { it.keyforms.size },
			BlendShapeTarget.PART to doc.parts.sumOf { it.drawOrderKeyforms.size },
		)
	val recordBases = ArrayList<Int>()

	for (record in layout.recordsInFileOrder) {
		val cursor = kindCursors.getValue(record.target)
		recordBases.add(cursor)
		kindCursors[record.target] = cursor + record.keyPositions.size
	}

	sink.putInts(Section.BLENDSHAPE_RECORD_BASE, recordBases)
	sink.putInts(Section.BLENDSHAPE_RECORD_KEY_COUNT, layout.recordsInFileOrder.map { it.keyPositions.size })

	// Sections 123/124 and 131-136: limit references into the deduplicated sub-binding pool.
	// Unlike parameter begin (section 115), SUBSTART carries the running cursor across records
	// with no limits.
	val substarts = ArrayList<Int>()
	val cornerCounts = ArrayList<Int>()
	val subIndices = ArrayList<Int>()
	var cornerCursor = 0

	for (record in layout.recordsInFileOrder) {
		substarts.add(cornerCursor)
		cornerCounts.add(record.limits.size)
		cornerCursor += record.limits.size

		for (limit in record.limits) {
			subIndices.add(layout.poolIndexOf(limit))
		}
	}

	sink.putInts(Section.BLENDSHAPE_RECORD_SUBSTART, substarts)
	sink.putInts(Section.BLENDSHAPE_RECORD_CORNER_COUNT, cornerCounts)

	if (layout.pool.isNotEmpty()) {
		val subKeyOffsets = ArrayList<Int>()
		val subKeyCounts = ArrayList<Int>()
		val subKeys = ArrayList<Float>()
		val subWeights = ArrayList<Float>()

		for (poolEntry in layout.pool) {
			subKeyOffsets.add(subKeys.size)
			subKeyCounts.add(poolEntry.keyPositions.size)
			poolEntry.keyPositions.forEach { subKeys.add(it) }
			poolEntry.weights.forEach { subWeights.add(it) }
		}

		sink.putInts(Section.BLENDSHAPE_SUB_INDEX, subIndices)
		sink.putInts(Section.BLENDSHAPE_SUB_PARAMETER, layout.pool.map { it.parameterIndex })
		sink.putInts(Section.BLENDSHAPE_SUB_KEY_OFFSET, subKeyOffsets)
		sink.putInts(Section.BLENDSHAPE_SUB_KEY_COUNT, subKeyCounts)
		sink.putFloats(Section.BLENDSHAPE_SUB_KEYS, subKeys)
		sink.putFloats(Section.BLENDSHAPE_SUB_WEIGHT_VALUES, subWeights)
	}

	/**
	 * Writes one kind's object trio: objects with records in ascending kind-local index, plus
	 * each object's start index and count in the global record list.
	 *
	 * @param List<BlendShape> records       The kind's blend-shape records, in file order.
	 * @param Int              recordOffset  The global index of the kind's first record.
	 * @param Function         localIndexOf  Maps a record's target index to its kind-local object index.
	 * @param Section          objectSection The section for object indices.
	 * @param Section          startSection  The section for each object's first record index.
	 * @param Section          countSection  The section for each object's record count.
	 */
	fun putTrio(
		records: List<BlendShape>,
		recordOffset: Int,
		localIndexOf: (Int) -> Int,
		objectSection: Section,
		startSection: Section,
		countSection: Section,
	) {
		if (records.isEmpty()) {
			return
		}

		val objectIndices = ArrayList<Int>()
		val recordStarts = ArrayList<Int>()
		val recordCounts = ArrayList<Int>()

		for ((recordOrdinal, record) in records.withIndex()) {
			val localObjectIndex = localIndexOf(record.targetIndex)

			if (objectIndices.isEmpty() || objectIndices.last() != localObjectIndex) {
				objectIndices.add(localObjectIndex)
				recordStarts.add(recordOffset + recordOrdinal)
				recordCounts.add(1)
			} else {
				recordCounts[recordCounts.size - 1] = recordCounts.last() + 1
			}
		}

		sink.putInts(objectSection, objectIndices)
		sink.putInts(startSection, recordStarts)
		sink.putInts(countSection, recordCounts)
	}

	val meshRecordOffset = layout.warpRecords.size
	val partRecordOffset = meshRecordOffset + layout.meshRecords.size
	val rotationRecordOffset = partRecordOffset + layout.partRecords.size
	putTrio(
		layout.warpRecords,
		0,
		{ deformerIndex -> layout.warpLocalByDeformer[deformerIndex] ?: deformerIndex },
		Section.BLENDSHAPE_WARP_OBJECT,
		Section.BLENDSHAPE_WARP_RECORD_START,
		Section.BLENDSHAPE_WARP_RECORD_COUNT,
	)
	putTrio(
		layout.meshRecords,
		meshRecordOffset,
		{ drawableIndex -> drawableIndex },
		Section.BLENDSHAPE_MESH_OBJECT,
		Section.BLENDSHAPE_MESH_RECORD_START,
		Section.BLENDSHAPE_MESH_RECORD_COUNT,
	)
	putTrio(
		layout.partRecords,
		partRecordOffset,
		{ partIndex -> partIndex },
		Section.BLENDSHAPE_PART_OBJECT,
		Section.BLENDSHAPE_PART_RECORD_START,
		Section.BLENDSHAPE_PART_RECORD_COUNT,
	)
	putTrio(
		layout.rotationRecords,
		rotationRecordOffset,
		{ deformerIndex -> layout.rotationLocalByDeformer[deformerIndex] ?: deformerIndex },
		Section.BLENDSHAPE_ROTATION_OBJECT,
		Section.BLENDSHAPE_ROTATION_RECORD_START,
		Section.BLENDSHAPE_ROTATION_RECORD_COUNT,
	)

	return sink.toMap()
}