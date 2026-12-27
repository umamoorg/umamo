package org.umamo.format.moc3.encode

import org.umamo.format.moc3.io.LittleEndianWriter
import org.umamo.format.moc3.model.BlendShape
import org.umamo.format.moc3.model.BlendShapeKeyform

/**
 * Builds the CountInfo header block (section 0) from [context].
 *
 * Fields 6–10 and 14 cover the full shared tables, including blend-shape delta rows (MOC3 §5.6).
 * Derived table extents come from [context] so CountInfo matches what the other producers emit.
 *
 * @param MocLoweringContext context The shared lowering state.
 * @return ByteArray The packed `u32[fieldCount]` bytes.
 */
internal fun countInfoSection(context: MocLoweringContext): ByteArray {
	val doc = context.doc
	val warps = context.warps
	val rotations = context.rotations
	val blendLayout = context.blendLayout.takeIf { context.hasBlendShapes }

	/**
	 * Rounds a coordinate count up to a multiple of 16.
	 *
	 * @param Int coordinateCount The count to round.
	 * @return Int The padded count.
	 */
	fun padded(coordinateCount: Int): Int = (coordinateCount + 15) / 16 * 16

	/**
	 * Sums the key counts across [records].
	 *
	 * @param List<BlendShape>? records One kind's blend-shape records, or null when absent.
	 * @return Int The total delta row count.
	 */
	fun deltaRowsOf(records: List<BlendShape>?): Int = records?.sumOf { it.keyPositions.size } ?: 0
	val positionFloatCount =
		warps.sumOf { warp -> warp.keyforms.sumOf { padded(it.controlPoints.size) } } +
			doc.artMeshes.sumOf { mesh -> mesh.keyforms.sumOf { padded(it.vertexPositions.size) } } +
			(
				blendLayout?.let { layout ->
					layout.warpRecords.sumOf { record ->
						record.keyforms.filterIsInstance<BlendShapeKeyform.Warp>().sumOf { padded(it.form.controlPoints.size) }
					} +
						layout.meshRecords.sumOf { record ->
							record.keyforms.filterIsInstance<BlendShapeKeyform.Mesh>().sumOf { padded(it.form.vertexPositions.size) }
						}
				} ?: 0
			)
	// MOC3 v5 expands CountInfo from 32 to 64 words (e.g. field 33 for rotation blend shapes).
	val fieldCount = if (doc.version.byteValue >= 5) 64 else 32
	val countInfo = IntArray(fieldCount)
	countInfo[0] = doc.parts.size
	countInfo[1] = doc.deformers.size
	countInfo[2] = warps.size
	countInfo[3] = rotations.size
	countInfo[4] = doc.artMeshes.size
	countInfo[5] = doc.parameters.size
	countInfo[6] = doc.parts.sumOf { it.drawOrderKeyforms.size } + deltaRowsOf(blendLayout?.partRecords)
	countInfo[7] = warps.sumOf { it.keyforms.size } + deltaRowsOf(blendLayout?.warpRecords)
	countInfo[8] = rotations.sumOf { it.keyforms.size } + deltaRowsOf(blendLayout?.rotationRecords)
	countInfo[9] = doc.artMeshes.sumOf { it.keyforms.size } + deltaRowsOf(blendLayout?.meshRecords)
	countInfo[10] = positionFloatCount
	countInfo[11] = doc.bindings.sumOf { it.axes.size } // Total keyform-binding slots.
	// Field 12 sizes the keyform-binding array indexed by raw keyformBindingIndex, so it stores
	// the table width matching sections 73/74.
	countInfo[12] = context.bindingCount
	countInfo[13] = context.totalParamBindings
	// Field 14: total length of KEY_POSITIONS (main-grid keys, blend-binding keys, and, when
	// present, the per-parameter union region counted by section 104).
	countInfo[14] = context.mainGridKeyTotal + context.blendLayout.bindingKeys.sumOf { it.size }

	if (context.writesUnionRegion) {
		countInfo[14] += context.unionKeysByParameter.sumOf { it.size }
	}

	countInfo[15] = 2 * doc.artMeshes.sumOf { it.vertexCount }
	countInfo[16] = doc.artMeshes.sumOf { it.triangleIndices.size }
	// Field 17: total length of MASK_INDEX_DATA, including the v6 offscreen mask prefix (§5.6).
	countInfo[17] = doc.artMeshes.sumOf { it.maskDrawableIndices.size } + doc.offscreens.sumOf { it.maskCount }
	countInfo[18] = doc.renderOrderGroups.size
	countInfo[19] = doc.renderOrderGroups.sumOf { it.children.size }
	countInfo[20] = doc.glues.size
	countInfo[21] = 2 * doc.glues.sumOf { it.pairs.size }
	countInfo[22] = doc.glues.sumOf { it.intensityKeyforms.size }

	/**
	 * Writes CountInfo field [fieldIndex] if [fieldCount] includes it.
	 *
	 * @param Int fieldIndex The CountInfo word index.
	 * @param Int value      The field value.
	 */
	fun putField(fieldIndex: Int, value: Int) {
		if (fieldIndex < fieldCount) {
			countInfo[fieldIndex] = value
		}
	}
	val offscreenKeyformTotal = doc.offscreens.sumOf { it.keyforms.size }
	// Fields 23/24: color table row count (checked by the runtime against the table sizes).
	putField(23, context.colorRowCount)
	putField(24, context.colorRowCount)

	if (blendLayout != null) {
		putField(25, blendLayout.bindingKeys.size)
		putField(26, blendLayout.recordsInFileOrder.size)
		putField(27, blendLayout.warpRecords.map { it.targetIndex }.distinct().size)
		putField(28, blendLayout.meshRecords.map { it.targetIndex }.distinct().size)
		putField(29, blendLayout.recordsInFileOrder.sumOf { it.limits.size })
		putField(30, blendLayout.pool.size)
		putField(31, blendLayout.pool.sumOf { it.keyPositions.size })
		putField(32, blendLayout.partRecords.map { it.targetIndex }.distinct().size)
		putField(33, blendLayout.rotationRecords.map { it.targetIndex }.distinct().size)
		// Field 34 (glue blend shapes) is unmodeled and stays zero; empty in all corpus samples.
	}

	putField(35, doc.offscreens.size)
	putField(36, offscreenKeyformTotal)

	return intList(countInfo.toList())
}

/**
 * Encodes [values] as a packed little-endian `i32[]`.
 *
 * @param List<Int> values The integers to write.
 * @return ByteArray The packed bytes.
 */
private fun intList(values: List<Int>): ByteArray {
	val writer = LittleEndianWriter(values.size * 4)
	values.forEach(writer::writeInt32)

	return writer.toByteArray()
}