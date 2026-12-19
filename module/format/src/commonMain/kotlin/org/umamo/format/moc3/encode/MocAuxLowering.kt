package org.umamo.format.moc3.encode

import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.model.BlendShapeKeyform
import org.umamo.format.moc3.model.RenderOrderChild

/**
 * Synthesizes the glue, render-order, and offscreen tables - the object kinds whose packing is
 * deterministic but which own no keyform value tables of their own.
 *
 * @param MocLoweringContext context The shared lowering derivations.
 * @return Map Section index → element-region bytes.
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
internal fun auxiliarySections(context: MocLoweringContext): Map<Int, ByteArray> {
	val doc = context.doc
	val sink = SectionSink(doc.version)

	// glue value tables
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

	// render-order group tree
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

		// Per-group render count (83) and child draw-order extent (84/85), which the runtime reads.  A kind-0 child's draw order is its
		// mesh's; a kind-1 child's is its sub-group part's; the render count recurses into sub-groups and
		// counts an extra slot for a sub-group part that owns an offscreen.  Draw order = floor(0.001+value).
		//
		// MOC3 §5.6: the extent spans every keyform of every child, so it covers each draw order the
		// keyform grid can blend to.  The runtime shares render orders between drawables, or fails its
		// update outright, once a posed child leaves the stored extent (DrawOrderExtentOracleTest).
		val ownerParts = doc.offscreens.map { it.ownerPartIndex }.toHashSet()
		val renderCountMemo = HashMap<Int, Int>()

		/**
		 * Total render-index count of group [groupIndex] (recursive, with offscreen-owner slots).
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
		 * The integer draw orders one render-order [child] holds across its keyforms (its mesh's, or its sub-group part's).
		 *
		 * @param RenderOrderChild child A render-order child.
		 * @return List<Int> The floored draw order (`floor(0.001 + value)`) of each keyform.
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
			// MOC3 §5.6: an EMPTY group stores the max/min fold identities (-INT_MAX / INT_MAX),
			// not a 500 default - probed on the ModelWithOffscreen family's childless groups.
			maxDraw.add(childOrders.maxOrNull() ?: -Int.MAX_VALUE)
			minDraw.add(childOrders.minOrNull() ?: Int.MAX_VALUE)
		}

		sink.putInts(Section.RENDER_ORDER_GROUP_RENDER_COUNT, renderCounts)
		sink.putInts(Section.RENDER_ORDER_GROUP_MAX_DRAW_ORDER, maxDraw)
		sink.putInts(Section.RENDER_ORDER_GROUP_MIN_DRAW_ORDER, minDraw)
	}

	// 152 and 160 are written on every v6 file, offscreens or not: the editor's v6 bake of modelC has
	// none and carries both, all -1, and the runtime's consistency check rejects a file without them.
	//
	// 152: the per-part inverse of OFFSCREEN_OWNER_PART (-1 for offscreen-less parts).
	val offscreenByPart = IntArray(doc.parts.size) { -1 }

	for ((offscreenIndex, offscreen) in doc.offscreens.withIndex()) {
		if (offscreen.ownerPartIndex in offscreenByPart.indices) {
			offscreenByPart[offscreen.ownerPartIndex] = offscreenIndex
		}
	}

	sink.putInts(Section.OFFSCREEN_BY_PART, offscreenByPart.toList())
	// 160 (MOC3 §5.6): per part keyform, in the order section 58 holds them, the offscreen keyform row
	// that form drives.  An offscreen's keyforms ride its owner part's grid, so an owner's forms map one
	// to one onto its offscreen's rows; every other part's forms, and the part blend delta rows after
	// the base rows, drive none.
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

	// offscreens: per-object scalar sections + keyform tables
	if (doc.offscreens.isNotEmpty()) {
		sink.putInts(Section.OFFSCREEN_OWNER_PART, doc.offscreens.map { it.ownerPartIndex })
		sink.putBytes(Section.OFFSCREEN_CONSTANT_FLAGS, ByteArray(doc.offscreens.size) { doc.offscreens[it].constantFlags.toByte() })
		sink.putInts(Section.OFFSCREEN_BLEND_MODE, doc.offscreens.map { it.blendMode })
		sink.putInts(Section.OFFSCREEN_MASK_COUNT, doc.offscreens.map { it.maskCount })
		// 158: cumulative mask base (the scan of 159; MOC3 §5.6, OffscreenKeyformProbeTest).
		val maskBases = ArrayList<Int>()
		var maskBaseCursor = 0

		for (offscreen in doc.offscreens) {
			maskBases.add(maskBaseCursor)
			maskBaseCursor += offscreen.maskCount
		}

		sink.putInts(Section.OFFSCREEN_MASK_BASE, maskBases)

		// Keyform tables only when the typed extraction populated them (else carried).
		if (doc.offscreens.all { it.keyforms.isNotEmpty() }) {
			val offscreenOpacities = doc.offscreens.flatMap { offscreen -> offscreen.keyforms.map { it.opacity } }
			sink.putFloats(Section.OFFSCREEN_OPACITY, offscreenOpacities)
			// 162/163: keyform → color-prefix row maps; identity because the offscreen keyform
			// rows ARE the color tables' prefix, in offscreen order.
			val identityRows = (0 until offscreenOpacities.size).toList()
			sink.putInts(Section.OFFSCREEN_KEYFORM_MULTIPLY_ROW, identityRows)
			sink.putInts(Section.OFFSCREEN_KEYFORM_SCREEN_ROW, identityRows)
		}
	}

	return sink.toMap()
}