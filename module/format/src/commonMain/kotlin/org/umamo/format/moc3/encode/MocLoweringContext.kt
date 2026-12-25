package org.umamo.format.moc3.encode

import org.umamo.format.moc3.MocDocument
import org.umamo.format.moc3.moc.MocVersion
import org.umamo.format.moc3.moc.ParameterType
import org.umamo.format.moc3.model.BlendShape
import org.umamo.format.moc3.model.BlendShapeKeyform
import org.umamo.format.moc3.model.BlendShapeLimit
import org.umamo.format.moc3.model.BlendShapeTarget
import org.umamo.format.moc3.model.RotationDeformer
import org.umamo.format.moc3.model.WarpDeformer

/**
 * Shared derivations computed once from a [MocDocument] for all lowering producers.
 *
 * Computing layouts, deduplicated grids, and table sizes once keeps CountInfo (section 0) in
 * agreement with the sections emitted by the other producers.
 *
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
internal class MocLoweringContext(val doc: MocDocument) {
	val version: MocVersion = doc.version
	val warps: List<WarpDeformer> = doc.deformers.filterIsInstance<WarpDeformer>()
	val rotations: List<RotationDeformer> = doc.deformers.filterIsInstance<RotationDeformer>()

	/**
	 * The blend-shape layout, always constructed so blend-free v4+ documents emit the same
	 * empty-slot per-parameter filler values through one path.
	 */
	val blendLayout: BlendShapeLayout = BlendShapeLayout(doc)

	/** Whether the document contains any blend-shape records. */
	val hasBlendShapes: Boolean = doc.blendShapes.isNotEmpty()

	/** Whether the color tables include the blend-shape delta region. */
	val hasColorDeltaRows: Boolean = hasColorDeltaRows(doc)

	/**
	 * Whether color tables (sections 105–113) and v5+ per-form row refs (137–142) are written.
	 *
	 * Enabled on MOC3 v4+ when any keyform carries a color, unless an offscreen lacks typed
	 * keyforms (which would leave the v6 offscreen prefix incomplete).
	 */
	val writesColorTables: Boolean =
		version.byteValue >= 4 &&
			(doc.offscreens.isEmpty() || doc.offscreens.all { it.keyforms.isNotEmpty() }) &&
			(
				warps.any { warp -> warp.keyforms.any { it.multiplyColor != null } } ||
					rotations.any { rotation -> rotation.keyforms.any { it.multiplyColor != null } } ||
					doc.artMeshes.any { mesh -> mesh.keyforms.any { it.multiplyColor != null } } ||
					doc.offscreens.any { offscreen -> offscreen.keyforms.any { it.multiplyColor != null } }
			)

	/**
	 * Total row count of the color tables (CountInfo fields 23/24), or 0 when [writesColorTables]
	 * is false.
	 *
	 * Includes offscreen keyforms (v6), base rows (warps, rotations, and art meshes), and one
	 * delta row per non-part blend-shape keyform when [hasColorDeltaRows] is true.  MOC3 v4.2
	 * bakes omit the delta rows (e.g., Azxiana.moc3: 13957 color rows vs. 13997 keyforms).
	 */
	val colorRowCount: Int =
		if (!writesColorTables) {
			0
		} else {
			val deltaRows =
				if (hasBlendShapes && hasColorDeltaRows) {
					blendLayout.recordsInFileOrder.sumOf { record -> record.keyforms.count { it !is BlendShapeKeyform.Part } }
				} else {
					0
				}

			doc.offscreens.sumOf { it.keyforms.size } +
				warps.sumOf { it.keyforms.size } +
				rotations.sumOf { it.keyforms.size } +
				doc.artMeshes.sumOf { it.keyforms.size } +
				deltaRows
		}

	/**
	 * Width of the keyform-binding table (`0 until bindingCount`, CountInfo field 12).
	 *
	 * Derived from the highest binding index because sections 73/74 and the runtime index this
	 * table directly by raw `keyformBindingIndex`, which can exceed the entry count if sparse.
	 */
	val bindingCount: Int = (doc.bindings.maxOfOrNull { it.index } ?: -1) + 1

	/** Each keyform binding's axes as `(parameterIndex, keyPositions)`, in binding-index order. */
	val bindingAxes: List<List<Pair<Int, List<Float>>>> =
		(0 until bindingCount).map { bindingIndex ->
			doc.keyformBinding(bindingIndex)?.axes?.map { it.parameterIndex to it.keyPositions.toList() }
				?: emptyList()
		}

	/** Distinct main-grid axis key lists per parameter, in first-occurrence order. */
	val keySetsByParameter: Array<LinkedHashSet<List<Float>>> =
		Array<LinkedHashSet<List<Float>>>(doc.parameters.size) { LinkedHashSet() }.also { keySets ->
			for (axes in bindingAxes) {
				for ((parameterIndex, keys) in axes) {
					keySets[parameterIndex].add(keys)
				}
			}
		}

	/** Total distinct main-grid parameter bindings across all parameters (CountInfo field 13). */
	val totalParamBindings: Int = keySetsByParameter.sumOf { it.size }

	/** Float count of the main-grid region of KEY_POSITIONS (section 77). */
	val mainGridKeyTotal: Int = keySetsByParameter.sumOf { keySet -> keySet.sumOf { it.size } }

	/**
	 * Sorted union of main-grid axis keys and blend-binding keys for each parameter.
	 */
	val unionKeysByParameter: List<List<Float>> =
		doc.parameters.indices.map { parameterIndex ->
			val unionKeys = mutableSetOf<Float>()

			for (keys in keySetsByParameter[parameterIndex]) {
				unionKeys.addAll(keys)
			}

			for (bindingIndex in blendLayout.bindingKeys.indices) {
				if (blendLayout.bindingOwnerParameter[bindingIndex] == parameterIndex) {
					blendLayout.bindingKeys[bindingIndex].forEach { unionKeys.add(it) }
				}
			}

			unionKeys.sorted()
		}

	/**
	 * Whether KEY_POSITIONS (section 77) includes the per-parameter union region addressed by
	 * sections 103/104.
	 *
	 * Always true on MOC3 v4+; on earlier versions, follows `doc.keyPositionsHasParameterUnion`
	 * or the presence of blend shapes.  Shared by the grid producer and CountInfo field 14 so the
	 * declared section length matches what is written.
	 */
	val writesUnionRegion: Boolean =
		hasBlendShapes || doc.keyPositionsHasParameterUnion || version.byteValue >= 4
}

/**
 * Returns whether [doc] carries blend-shape delta rows in its color tables.
 *
 * Older v4.2 bakes (e.g., Azxiana.moc3) omit the delta region, and the decoder represents
 * absence as null colors on all non-part blend keyforms.  Because the region is all-or-nothing
 * per file (zero deltas decode as non-null Rgb), checking `multiplyColor != null` suffices.
 *
 * @param MocDocument doc The semantic model.
 * @return Boolean True if blend keyforms carry color delta rows.
 */
internal fun hasColorDeltaRows(doc: MocDocument): Boolean =
	doc.blendShapes.any { blend ->
		blend.keyforms.any { keyform ->
			when (keyform) {
				is BlendShapeKeyform.Warp -> keyform.form.multiplyColor != null
				is BlendShapeKeyform.Mesh -> keyform.form.multiplyColor != null
				is BlendShapeKeyform.Rotation -> keyform.form.multiplyColor != null
				is BlendShapeKeyform.Part -> false
			}
		}
	}

/**
 * Blend-shape file layout derived from a [MocDocument]:
 * - Global record order: warps, art meshes, parts, then rotations, sorted by kind-local index.
 * - Deduplicated bindings: grouped by parameter ascending, first-occurrence order within each.
 * - Deduplicated limit sub-bindings: sorted by gating-parameter index, first-occurrence tie-break.
 */
internal class BlendShapeLayout(doc: MocDocument) {
	val warpRecords: List<BlendShape>
	val meshRecords: List<BlendShape>
	val partRecords: List<BlendShape>
	val rotationRecords: List<BlendShape>
	val recordsInFileOrder: List<BlendShape>
	val warpLocalByDeformer: Map<Int, Int>
	val rotationLocalByDeformer: Map<Int, Int>
	val bindingKeys: List<FloatArray>
	val bindingNeutral: IntArray
	val bindingOwnerParameter: IntArray
	val parameterBegin: IntArray
	val parameterBindingCount: IntArray
	val bindingIndexOfRecord: IntArray
	val pool: List<BlendShapeLimit>
	private val poolIndexByValue: Map<List<Any>, Int>

	init {
		val warpLocal = HashMap<Int, Int>()
		val rotationLocal = HashMap<Int, Int>()
		var nextWarpLocal = 0
		var nextRotationLocal = 0

		for ((deformerIndex, deformer) in doc.deformers.withIndex()) {
			if (deformer is WarpDeformer) {
				warpLocal[deformerIndex] = nextWarpLocal++
			} else {
				rotationLocal[deformerIndex] = nextRotationLocal++
			}
		}

		warpLocalByDeformer = warpLocal
		rotationLocalByDeformer = rotationLocal
		warpRecords =
			doc.blendShapes.filter { it.target == BlendShapeTarget.WARP }
				.sortedBy { warpLocal[it.targetIndex] ?: Int.MAX_VALUE }
		meshRecords = doc.blendShapes.filter { it.target == BlendShapeTarget.ART_MESH }.sortedBy { it.targetIndex }
		partRecords = doc.blendShapes.filter { it.target == BlendShapeTarget.PART }.sortedBy { it.targetIndex }
		rotationRecords =
			doc.blendShapes.filter { it.target == BlendShapeTarget.ROTATION }
				.sortedBy { rotationLocal[it.targetIndex] ?: Int.MAX_VALUE }
		recordsInFileOrder = warpRecords + meshRecords + partRecords + rotationRecords

		// Deduplicate bindings by (parameter, keys, neutral); stable sort keeps first-occurrence
		// order within each parameter.
		data class BindingIdentity(val parameterIndex: Int, val keys: List<Float>, val neutralKeyIndex: Int)

		val discoveredBindings = LinkedHashSet<BindingIdentity>()

		for (record in recordsInFileOrder) {
			discoveredBindings.add(
				BindingIdentity(record.parameterIndex, record.keyPositions.toList(), record.neutralKeyIndex),
			)
		}

		val orderedBindings = discoveredBindings.toList().sortedBy { it.parameterIndex }
		bindingKeys = orderedBindings.map { it.keys.toFloatArray() }
		bindingNeutral = IntArray(orderedBindings.size) { bindingIndex -> orderedBindings[bindingIndex].neutralKeyIndex }
		bindingOwnerParameter = IntArray(orderedBindings.size) { bindingIndex -> orderedBindings[bindingIndex].parameterIndex }
		val bindingIndexByIdentity = orderedBindings.withIndex().associate { (bindingIndex, identity) -> identity to bindingIndex }
		bindingIndexOfRecord =
			IntArray(recordsInFileOrder.size) { recordIndex ->
				val record = recordsInFileOrder[recordIndex]
				bindingIndexByIdentity.getValue(
					BindingIdentity(record.parameterIndex, record.keyPositions.toList(), record.neutralKeyIndex),
				)
			}
		parameterBegin = IntArray(doc.parameters.size)
		parameterBindingCount = IntArray(doc.parameters.size)
		var bindingCursor = 0

		for (parameterIndex in doc.parameters.indices) {
			parameterBindingCount[parameterIndex] =
				orderedBindings.count { it.parameterIndex == parameterIndex }
			// Parameters with no bindings store 0, or -1 if the parameter type is BLEND_SHAPE.
			parameterBegin[parameterIndex] =
				when {
					parameterBindingCount[parameterIndex] > 0 -> bindingCursor
					doc.parameters[parameterIndex].type == ParameterType.BLEND_SHAPE -> -1
					else -> 0
				}
			bindingCursor += parameterBindingCount[parameterIndex]
		}

		// Deduplicate limits by value, sorted stably by gating-parameter index.

		/**
		 * Returns the deduplication key for [limit] (gating parameter, keys, and weights).
		 *
		 * @param BlendShapeLimit limit The limit entry.
		 * @return List<Any> Value-comparable key.
		 */
		fun identityOf(limit: BlendShapeLimit): List<Any> =
			listOf(limit.parameterIndex, limit.keyPositions.toList(), limit.weights.toList())

		val distinctLimits = LinkedHashMap<List<Any>, BlendShapeLimit>()

		for (record in recordsInFileOrder) {
			for (limit in record.limits) {
				distinctLimits.getOrPut(identityOf(limit)) { limit }
			}
		}

		pool = distinctLimits.values.sortedBy { it.parameterIndex }
		poolIndexByValue = pool.withIndex().associate { (poolIndex, poolEntry) -> identityOf(poolEntry) to poolIndex }
	}

	/**
	 * Returns the deduplicated pool index matching [limit] by value.
	 *
	 * @param BlendShapeLimit limit A per-record expanded limit curve.
	 * @return Int The deduplicated pool index.
	 */
	fun poolIndexOf(limit: BlendShapeLimit): Int =
		poolIndexByValue.getValue(listOf(limit.parameterIndex, limit.keyPositions.toList(), limit.weights.toList()))
}