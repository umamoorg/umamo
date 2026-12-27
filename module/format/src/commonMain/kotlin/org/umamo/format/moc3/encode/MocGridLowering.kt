package org.umamo.format.moc3.encode

import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.moc.ParameterType
import org.umamo.format.moc3.moc.Section

/**
 * Builds the keyform-binding grid sections from [context] (MOC3 §5.6).
 *
 * Deduplicates `(parameter, key positions)` pairs grouped by parameter in first-occurrence order,
 * matching the official editor.
 *
 * @param MocLoweringContext context The shared lowering state.
 * @return Map Section index → element-region bytes.
 */
internal fun keyformGridSections(context: MocLoweringContext): Map<Int, ByteArray> {
	val doc = context.doc
	val sink = SectionSink(doc.version)
	val version = doc.version

	val parameterCount = doc.parameters.size
	val bindingCount = context.bindingCount
	val bindingAxes = context.bindingAxes
	val keySetsByParameter = context.keySetsByParameter
	// Assign parameter-binding indices grouped by parameter.
	val parameterBindingIndex = HashMap<Pair<Int, List<Float>>, Int>()
	val parameterBindingOrder = ArrayList<List<Float>>()
	val parameterBindingCount = IntArray(parameterCount)

	for (parameterIndex in 0 until parameterCount) {
		parameterBindingCount[parameterIndex] = keySetsByParameter[parameterIndex].size

		for (keys in keySetsByParameter[parameterIndex]) {
			parameterBindingIndex[parameterIndex to keys] = parameterBindingOrder.size
			parameterBindingOrder.add(keys)
		}
	}

	val keyOffset = ArrayList<Int>()
	val keyCount = ArrayList<Int>()
	val keyPositions = ArrayList<Float>()

	for (keys in parameterBindingOrder) {
		keyOffset.add(keyPositions.size)
		keyCount.add(keys.size)
		keyPositions.addAll(keys)
	}

	val keyformBindingStart = ArrayList<Int>()
	val keyformBindingCount = ArrayList<Int>()
	val keyformBindingSlot = ArrayList<Int>()

	for (bindingIndex in 0 until bindingCount) {
		keyformBindingStart.add(keyformBindingSlot.size)
		keyformBindingCount.add(bindingAxes[bindingIndex].size)

		for ((parameterIndex, keys) in bindingAxes[bindingIndex]) {
			keyformBindingSlot.add(parameterBindingIndex.getValue(parameterIndex to keys))
		}
	}

	sink.putInts(Section.PARAMETER_BINDING_COUNT, parameterBindingCount.toList())
	// Section 56 (PARAM_BINDING_START): computed here because it depends on the pool above.
	// Parameters with no bindings store -1 for NORMAL and 0 for BLEND_SHAPE (both occur within
	// single corpus files such as LimeBirb and modelF).
	val parameterBindingStart = IntArray(parameterCount)
	run {
		var cursor = 0

		for (parameterIndex in 0 until parameterCount) {
			parameterBindingStart[parameterIndex] =
				if (parameterBindingCount[parameterIndex] > 0) {
					val start = cursor
					cursor += parameterBindingCount[parameterIndex]
					start
				} else if (doc.parameters.getOrNull(parameterIndex)?.type == ParameterType.BLEND_SHAPE) {
					0
				} else {
					-1
				}
		}
	}
	sink.putInts(Section.PARAM_BINDING_START, parameterBindingStart.toList())
	sink.putInts(Section.BINDING_KEY_OFFSET, keyOffset)
	sink.putInts(Section.BINDING_KEY_COUNT, keyCount)
	// KEY_POSITIONS (section 77, MOC3 §5.6) contains up to three regions: main-grid keys,
	// blend-binding key runs (addressed by section 117), and the per-parameter sorted union of
	// both (counted by section 104).  The runtime reads section 104 unconditionally on v4+ to
	// size its parameter key store, so it must be present even on blend-free files.
	val allKeyPositions = ArrayList(keyPositions)

	for (bindingKeys in context.blendLayout.bindingKeys) {
		bindingKeys.forEach { allKeyPositions.add(it) }
	}

	val unionBase = allKeyPositions.size
	val unionKeyCounts = ArrayList<Int>()

	if (context.writesUnionRegion) {
		for (unionKeys in context.unionKeysByParameter) {
			unionKeyCounts.add(unionKeys.size)
			allKeyPositions.addAll(unionKeys)
		}
	}

	sink.putFloats(Section.KEY_POSITIONS, allKeyPositions)
	putParameterKeyRuns(sink, version, unionKeyCounts, unionBase)
	sink.putInts(Section.KEYFORM_BINDING_SLOT, keyformBindingSlot)
	sink.putInts(Section.KEYFORM_BINDING_START, keyformBindingStart)
	sink.putInts(Section.KEYFORM_BINDING_COUNT, keyformBindingCount)

	return sink.toMap()
}

/**
 * Writes the per-parameter union-key run columns (sections 103 start, 104 count) for MOC3 v4+.
 *
 * @param SectionSink sink        The section sink.
 * @param MocVersion  version     The target moc version.
 * @param List        counts      Each parameter's union key count, in parameter order.
 * @param Int         regionStart The start offset of the union region within KEY_POSITIONS.
 */
private fun putParameterKeyRuns(
	sink: SectionSink,
	version: MocVersion,
	counts: List<Int>,
	regionStart: Int,
) {
	if (version.byteValue < 4 || counts.isEmpty()) {
		return
	}

	// Section 103 holds offsets into KEY_POSITIONS relative to its start, so seed the cursor
	// at regionStart rather than 0.
	var cursor = regionStart
	val starts =
		counts.map { count ->
			val start = cursor
			cursor += count
			start
		}
	sink.putInts(Section.PARAM_KEY_START, starts)
	sink.putInts(Section.PARAM_KEY_COUNT, counts)
}