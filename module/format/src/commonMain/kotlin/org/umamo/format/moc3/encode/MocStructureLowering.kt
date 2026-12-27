package org.umamo.format.moc3.encode

import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.model.WarpDeformer

/**
 * Builds the structural and topology sections from [context], keyed by section-table index.
 *
 * @param MocLoweringContext context The shared lowering state.
 * @return Map Section index → element-region bytes (no trailing padding).
 */
internal fun structuralSections(context: MocLoweringContext): Map<Int, ByteArray> {
	val doc = context.doc
	val sink = SectionSink(doc.version)

	doc.canvas?.let { canvas ->
		sink.putFloats(Section.CANVAS, canvas.pixelsPerUnit, canvas.originX, canvas.originY, canvas.width, canvas.height, 0f)
	}

	// Parameters.
	sink.putIds(Section.PARAM_ID, doc.parameters.map { it.id })
	sink.putFloats(Section.PARAM_MAX, doc.parameters.map { it.maximumValue })
	sink.putFloats(Section.PARAM_MIN, doc.parameters.map { it.minimumValue })
	sink.putFloats(Section.PARAM_DEFAULT, doc.parameters.map { it.defaultValue })
	sink.putInts(Section.PARAM_REPEAT, doc.parameters.map { if (it.repeats) 1 else 0 })

	if (doc.parameters.any { it.type != null }) {
		sink.putInts(Section.PARAM_TYPE, doc.parameters.map { it.type!!.number })
	}

	// Parts.
	sink.putIds(Section.PART_ID, doc.parts.map { it.id })
	// MOC3 §5.6 sections 7/8: paired flag columns analogous to deformers (13/14) and art meshes
	// (37/38).  Section 7 carries visibility; section 8 is always 1 across the corpus and its
	// meaning is unpinned (PairedVisibilityFlagProbeTest), so it stays constant 1.
	sink.putInts(Section.PART_VISIBLE_ARTMESHES, doc.parts.map { if (it.isVisible) 1 else 0 })
	sink.putInts(Section.PART_VISIBLE_DEFORMERS, doc.parts.map { 1 })
	sink.putInts(Section.PART_PARENT, doc.parts.map { it.parentPartIndex })
	sink.putInts(Section.PART_KEYFORM_BINDING, doc.parts.map { it.keyformBindingIndex })

	// Drawables (art meshes) and topology.
	sink.putIds(Section.ARTMESH_ID, doc.artMeshes.map { it.id })
	sink.putInts(Section.ARTMESH_TEXTURE, doc.artMeshes.map { it.textureIndex })
	sink.putBytes(Section.ARTMESH_CONSTANT_FLAGS, ByteArray(doc.artMeshes.size) { doc.artMeshes[it].constantFlags.toByte() })
	// MOC3 v6 §5.6 section 153: packed extended blend mode (dropped below v6 by SectionSink).
	sink.putInts(Section.ARTMESH_EXTENDED_BLEND, doc.artMeshes.map { it.extendedBlend })
	// Preserve hidden art meshes with isVisible = 0 rather than dropping them.
	sink.putInts(Section.ARTMESH_IS_VISIBLE, doc.artMeshes.map { if (it.isVisible) 1 else 0 })
	sink.putInts(Section.ARTMESH_IS_ENABLED, doc.artMeshes.map { if (it.isEnabled) 1 else 0 })
	sink.putInts(Section.ARTMESH_VERTEX_COUNT, doc.artMeshes.map { it.vertexCount })
	sink.putInts(Section.ARTMESH_INDEX_COUNT, doc.artMeshes.map { it.triangleIndices.size })
	sink.putInts(Section.ARTMESH_MASK_COUNT, doc.artMeshes.map { it.maskDrawableIndices.size })
	sink.putInts(Section.ARTMESH_PARENT_PART, doc.artMeshes.map { it.parentPartIndex })
	sink.putInts(Section.ARTMESH_PARENT_DEFORMER, doc.artMeshes.map { it.parentDeformerIndex })
	sink.putInts(Section.ARTMESH_KEYFORM_BINDING, doc.artMeshes.map { it.keyformBindingIndex })
	sink.putInts(Section.ARTMESH_KEYFORM_COUNT, doc.artMeshes.map { doc.keyformBinding(it.keyformBindingIndex)?.gridSize ?: 1 })
	sink.putFloatConcat(Section.ARTMESH_UV_DATA, doc.artMeshes) { it.vertexUvs }
	sink.putShortConcat(Section.ARTMESH_INDEX_DATA, doc.artMeshes) { it.triangleIndices }

	// MOC3 §5.6 section 80 (MASK_INDEX_DATA): on v6, offscreen mask lists precede drawable mask
	// lists (section 158 offsets from block start).  Skip when offscreen maskIndices are unpopulated
	// so MocEncoder.bake can carry the existing section.
	if (doc.offscreens.all { it.maskIndices.size == it.maskCount }) {
		val maskIndexValues = ArrayList<Int>()

		for (offscreen in doc.offscreens) {
			offscreen.maskIndices.forEach { maskIndexValues.add(it) }
		}

		for (mesh in doc.artMeshes) {
			mesh.maskDrawableIndices.forEach { maskIndexValues.add(it) }
		}

		sink.putInts(Section.MASK_INDEX_DATA, maskIndexValues)
	}

	// Deformers (unified list plus per-type tables; runtime slot is emitted by MocRuntimeSlots).
	sink.putIds(Section.DEFORMER_ID, doc.deformers.map { it.id })
	sink.putInts(Section.DEFORMER_KEYFORM_BINDING, doc.deformers.map { it.keyformBindingIndex })
	sink.putInts(Section.DEFORMER_IS_VISIBLE, doc.deformers.map { if (it.isVisible) 1 else 0 })
	sink.putInts(Section.DEFORMER_IS_ENABLED, doc.deformers.map { if (it.isEnabled) 1 else 0 })
	sink.putInts(Section.DEFORMER_PARENT_PART, doc.deformers.map { it.parentPartIndex })
	sink.putInts(Section.DEFORMER_PARENT, doc.deformers.map { it.parentDeformerIndex })
	sink.putInts(Section.DEFORMER_TYPE, doc.deformers.map { if (it is WarpDeformer) 0 else 1 })
	// Per-deformer index within its type group (warp or rotation), in unified deformer order.
	val localIndex = IntArray(doc.deformers.size)
	run {
		var nextWarpLocal = 0
		var nextRotationLocal = 0

		for ((deformerIndex, deformer) in doc.deformers.withIndex()) {
			localIndex[deformerIndex] = if (deformer is WarpDeformer) nextWarpLocal++ else nextRotationLocal++
		}
	}
	sink.putInts(Section.DEFORMER_LOCAL_INDEX, localIndex.toList())
	val warps = context.warps
	val rotations = context.rotations
	sink.putInts(Section.WARP_CONTROL_POINT_COUNT, warps.map { (it.rows + 1) * (it.columns + 1) })
	sink.putInts(Section.WARP_ROWS, warps.map { it.rows })
	sink.putInts(Section.WARP_COLUMNS, warps.map { it.columns })
	sink.putInts(Section.WARP_MODE, warps.map { it.mode })
	sink.putInts(Section.WARP_KEYFORM_BINDING, warps.map { it.keyformBindingIndex })
	sink.putFloats(Section.ROTATION_BASE_ANGLE, rotations.map { it.baseAngle })
	sink.putInts(Section.ROTATION_KEYFORM_BINDING, rotations.map { it.keyformBindingIndex })

	// Glue topology (mesh pair and keyform binding).
	sink.putInts(Section.GLUE_MESH_A, doc.glues.map { it.meshAIndex })
	sink.putInts(Section.GLUE_MESH_B, doc.glues.map { it.meshBIndex })
	sink.putInts(Section.GLUE_KEYFORM_BINDING, doc.glues.map { it.keyformBindingIndex })

	return sink.toMap()
}