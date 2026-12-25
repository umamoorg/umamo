package org.umamo.format.moc3.encode

import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.model.BlendShapeKeyform
import org.umamo.format.moc3.model.RenderOrderChild

/**
 * Builds the glue, render-order, and offscreen sections (MOC3 §5.6).
 *
 * @param MocLoweringContext context The shared lowering state.
 * @return Map Section index → element-region bytes.
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
internal fun auxiliarySections(context: MocLoweringContext): Map<Int, ByteArray> {
	val doc = context.doc
	val sink = SectionSink(doc.version)

	// Glue value tables.
	if (doc.glues.isNotEmpty()) {
		val vertexStart = ArrayList<Int>()
		val glueVertexCount = ArrayList<Int>()
		val keyOffset = ArrayList<Int>()
		val keyCount = ArrayList<Int>()
		val weights = ArrayList<Float>()
		val indices = ArrayList<Short>()
		val intensities = ArrayList<Float>()

		for (glue in doc.glues) {
			vertexStart.add(weights.size)
			glueVertexCount.add(glue.pairs.size * 2)

			for (pair in glue.pairs) {
				weights.add(pair.weightA)
				weights.add(pair.weightB)
				indices.add(pair.vertexA.toShort())
				indices.add(pair.vertexB.toShort())
			}

			keyOffset.add(intensities.size)
			keyCount.add(glue.intensityKeyforms.size)
			glue.intensityKeyforms.forEach { intensities.add(it) }
		}

		sink.putInts(Section.GLUE_VERTEX_START, vertexStart)
		sink.putInts(Section.GLUE_VERTEX_COUNT, glueVertexCount)
		sink.putInts(Section.GLUE_KEY_OFFSET, keyOffset)
		sink.putInts(Section.GLUE_KEY_COUNT, keyCount)
		sink.putFloats(Section.GLUE_WEIGHTS, weights)
		sink.putFloats(Section.GLUE_INTENSITIES, intensities)
		sink.putShorts(Section.GLUE_VERTEX_INDICES, indices)
	}

	// Render-order group tree.
	if (doc.renderOrderGroups.isNotEmpty()) {
		val groups = doc.renderOrderGroups
		val childCount = ArrayList<Int>()
		val childKind = ArrayList<Int>()
		val childIndex = ArrayList<Int>()
		val childGroupIndex = ArrayList<Int>()

		for (group in groups) {
			childCount.add(group.children.size)

			for (child in group.children) {
				childKind.add(child.kind)
				childIndex.add(child.index)
				childGroupIndex.add(child.groupIndex)
			}
		}

		sink.putInts(Section.RENDER_ORDER_CHILD_COUNT, childCount)
		sink.putInts(Section.RENDER_ORDER_CHILD_KIND, childKind)
		sink.putInts(Section.RENDER_ORDER_CHILD_INDEX, childIndex)
		sink.putInts(Section.RENDER_ORDER_GROUP_INDEX, childGroupIndex)

		// Sections 83-85: per-group recursive render count and draw-order extent across every
		// keyform of every child.  Draw order is floor(0.001 + value); kind-0 children read their
		// mesh's keyforms and kind-1 children read their sub-group part's.  Sub-group parts that
		// own an offscreen occupy one extra render slot.
		//
		// MOC3 §5.6: if a posed child's draw order falls outside [min, max], the runtime shares
		// render orders or rejects the update (DrawOrderExtentOracleTest).
		val ownerParts = doc.offscreens.map { it.ownerPartIndex }.toHashSet()
		val renderCountMemo = HashMap<Int, Int>()

		/**
		 * Returns the recursive render-index count for [groupIndex], counting an extra slot for
		 * each sub-group part that owns an offscreen.
		 *
		 * @param Int groupIndex The render-order group index.
		 * @return Int The recursive render count.
		 */
		fun renderCount(groupIndex: Int): Int =
			renderCountMemo.getOrPut(groupIndex) {
				groups[groupIndex].children.sumOf { child ->
					if (child.kind == 0) {
						1
					} else {
						(if (child.index in ownerParts) 1 else 0) + renderCount(child.groupIndex)
					}
				}
			}

		/**
		 * Returns the floored draw orders (`floor(0.001 + value)`) across all keyforms of [child].
		 *
		 * @param RenderOrderChild child A render-order child.
		 * @return List<Int> The floored draw order for each keyform.
		 */
		fun childDrawOrders(child: RenderOrderChild): List<Int> {
			val drawOrderValues =
				if (child.kind == 0) {
					doc.artMeshes[child.index].keyforms.map { keyform -> keyform.drawOrder }
				} else {
					doc.parts[child.index].drawOrderKeyforms.toList()
				}

			return drawOrderValues.map { drawOrderValue -> (0.001f + drawOrderValue).toInt() }
		}

		val renderCounts = ArrayList<Int>()
		val maxDraw = ArrayList<Int>()
		val minDraw = ArrayList<Int>()

		for (groupIndex in groups.indices) {
			renderCounts.add(renderCount(groupIndex))
			val childOrders = groups[groupIndex].children.flatMap(::childDrawOrders)
			// MOC3 §5.6: empty groups store the max/min fold identities (-Int.MAX_VALUE /
			// Int.MAX_VALUE) rather than a default draw order.
			maxDraw.add(childOrders.maxOrNull() ?: -Int.MAX_VALUE)
			minDraw.add(childOrders.minOrNull() ?: Int.MAX_VALUE)
		}

		sink.putInts(Section.RENDER_ORDER_GROUP_RENDER_COUNT, renderCounts)
		sink.putInts(Section.RENDER_ORDER_GROUP_MAX_DRAW_ORDER, maxDraw)
		sink.putInts(Section.RENDER_ORDER_GROUP_MIN_DRAW_ORDER, minDraw)
	}

	// MOC3 v6 §5.6: sections 152 and 160 are required on every v6 file even when it has no
	// offscreens (filled with -1); the runtime's consistency check rejects files without them.
	//
	// Section 152 (OFFSCREEN_BY_PART): inverse of OFFSCREEN_OWNER_PART, or -1 if unowned.
	val offscreenByPart = IntArray(doc.parts.size) { -1 }

	for ((offscreenIndex, offscreen) in doc.offscreens.withIndex()) {
		if (offscreen.ownerPartIndex in offscreenByPart.indices) {
			offscreenByPart[offscreen.ownerPartIndex] = offscreenIndex
		}
	}

	sink.putInts(Section.OFFSCREEN_BY_PART, offscreenByPart.toList())
	// Section 160 (MOC3 v6 §5.6): maps each part keyform (in section 58 order) to the offscreen
	// keyform row it drives.  Offscreen keyforms share their owner part's grid, so owner forms
	// map 1:1 to offscreen rows.  Non-owner forms and trailing part blend-shape delta rows map to -1.
	val offscreenRowBase = IntArray(doc.offscreens.size)
	var offscreenRowCursor = 0

	for ((offscreenIndex, offscreen) in doc.offscreens.withIndex()) {
		offscreenRowBase[offscreenIndex] = offscreenRowCursor
		offscreenRowCursor += offscreen.keyforms.size
	}

	val partKeyformOffscreenRows = ArrayList<Int>()

	for ((partIndex, part) in doc.parts.withIndex()) {
		val offscreenIndex = offscreenByPart[partIndex]
		val offscreenKeyformCount = if (offscreenIndex >= 0) doc.offscreens[offscreenIndex].keyforms.size else 0

		for (keyformIndex in part.drawOrderKeyforms.indices) {
			partKeyformOffscreenRows.add(
				if (keyformIndex < offscreenKeyformCount) offscreenRowBase[offscreenIndex] + keyformIndex else -1,
			)
		}
	}

	for (record in context.blendLayout.partRecords) {
		repeat(record.keyforms.count { it is BlendShapeKeyform.Part }) { partKeyformOffscreenRows.add(-1) }
	}

	sink.putInts(Section.PART_KEYFORM_OFFSCREEN_ROW, partKeyformOffscreenRows)

	// Offscreens: per-object scalars and keyform tables (MOC3 v6 §5.6).
	if (doc.offscreens.isNotEmpty()) {
		sink.putInts(Section.OFFSCREEN_OWNER_PART, doc.offscreens.map { it.ownerPartIndex })
		sink.putBytes(Section.OFFSCREEN_CONSTANT_FLAGS, ByteArray(doc.offscreens.size) { doc.offscreens[it].constantFlags.toByte() })
		sink.putInts(Section.OFFSCREEN_BLEND_MODE, doc.offscreens.map { it.blendMode })
		sink.putInts(Section.OFFSCREEN_MASK_COUNT, doc.offscreens.map { it.maskCount })
		// Section 158: cumulative mask base into the offscreen prefix of section 80
		// (MOC3 v6 §5.6, OffscreenKeyformProbeTest).
		val maskBases = ArrayList<Int>()
		var maskBaseCursor = 0

		for (offscreen in doc.offscreens) {
			maskBases.add(maskBaseCursor)
			maskBaseCursor += offscreen.maskCount
		}

		sink.putInts(Section.OFFSCREEN_MASK_BASE, maskBases)

		// Emit keyform tables only when every offscreen has populated keyforms.
		if (doc.offscreens.all { it.keyforms.isNotEmpty() }) {
			val offscreenOpacities = doc.offscreens.flatMap { offscreen -> offscreen.keyforms.map { it.opacity } }
			sink.putFloats(Section.OFFSCREEN_OPACITY, offscreenOpacities)
			// Sections 162/163: keyform-to-color-row maps.  Identity because offscreen keyforms
			// occupy the color tables' leading prefix in offscreen order.
			val identityRows = (0 until offscreenOpacities.size).toList()
			sink.putInts(Section.OFFSCREEN_KEYFORM_MULTIPLY_ROW, identityRows)
			sink.putInts(Section.OFFSCREEN_KEYFORM_SCREEN_ROW, identityRows)
		}
	}

	return sink.toMap()
}