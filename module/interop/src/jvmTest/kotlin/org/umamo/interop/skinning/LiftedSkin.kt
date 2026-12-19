package org.umamo.interop.skinning

import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.PuppetModel

/*
 * The probe's lifted form of a skinning chain: one mesh with two weighted slots per vertex.  It holds
 * per-influence rest positions, per-influence keyed offsets, two slots, and the triangle partition in the
 * plainest shape that keeps every stored bit, so the round trip and the parity check can show which of
 * those an import of a skinning chain needs.
 */

/**
 * A skinning chain merged into one mesh.  Influence k is segment k's parent deformer; a vertex's slots
 * name the influences that move it, root first.
 *
 * @property List<DrawableId> segmentIds The segments the skin was lifted from, root first.
 * @property List<DeformerId?> influences Influence k: segment k's direct parent deformer.
 * @property IntArray uids Merged vertex i's UID, ascending.
 * @property FloatArray canvasPositions The canvas positions, interleaved x, y.
 * @property FloatArray uvs The stored texture coordinates, interleaved u, v.
 * @property IntArray triangles The triangles over merged vertices, three per triangle, each segment's in its order.
 * @property IntArray triangleOwner The influence each triangle came from.
 * @property IntArray slotInfluence Two slots per vertex: the influence index, or -1 when empty.
 * @property FloatArray slotWeight Two slots per vertex: the weight.
 * @property List<FloatArray> restByInfluence Per influence, each vertex's rest position in that influence's space; NaN where the vertex has no slot for it.
 * @property List<KeyformGrid<MeshDeltaForm>?> offsetsByInfluence Per influence, the keyed offsets over merged vertices; zero where the vertex has no slot for it.
 */
class LiftedSkin(
	val segmentIds: List<DrawableId>,
	val influences: List<DeformerId?>,
	val uids: IntArray,
	val canvasPositions: FloatArray,
	val uvs: FloatArray,
	val triangles: IntArray,
	val triangleOwner: IntArray,
	val slotInfluence: IntArray,
	val slotWeight: FloatArray,
	val restByInfluence: List<FloatArray>,
	val offsetsByInfluence: List<KeyformGrid<MeshDeltaForm>?>,
) {
	/** The merged vertex count. */
	val vertexCount: Int get() = uids.size

	/**
	 * The slot vertex [vertexIndex] holds for [influence].
	 *
	 * @param Int vertexIndex The merged vertex.
	 * @param Int influence The influence index.
	 * @return Int 0 or 1, or -1 when the vertex has no slot for it.
	 */
	fun slotOf(vertexIndex: Int, influence: Int): Int =
		when (influence) {
			slotInfluence[vertexIndex * 2] -> 0
			slotInfluence[vertexIndex * 2 + 1] -> 1
			else -> -1
		}
}

/**
 * The outcome of lifting one chain.
 */
sealed interface LiftOutcome {
	/**
	 * The chain lifted.
	 *
	 * @property LiftedSkin skin The skin.
	 */
	class Lifted(val skin: LiftedSkin) : LiftOutcome

	/**
	 * The chain failed a check and stays as segments and glue.
	 *
	 * @property List<ChainViolation> violations Why.
	 */
	class Failed(val violations: List<ChainViolation>) : LiftOutcome
}

/**
 * Lifts a checked chain into one skin: merges the copies by UID, gives a one-segment vertex weight 1 and
 * a glued vertex its pair's weights (segment k takes `wB`, segment k + 1 takes `wA`, the point the weld
 * lands on), and keeps each copy's rest position and keyed offsets in its own influence's space.
 *
 * @param ChainCheck check The chain's checks.
 * @param PuppetModel puppet The file's imported puppet.
 * @return LiftOutcome The skin, or the violations that refuse it.
 */
fun liftChain(check: ChainCheck, puppet: PuppetModel): LiftOutcome {
	if (check.violations.isNotEmpty()) {
		return LiftOutcome.Failed(check.violations)
	}

	val chain = check.chain
	val drawableById = puppet.drawables.associateBy { drawable -> drawable.id }
	val drawables = chain.segments.map { segment -> drawableById.getValue(segment.drawableId) }
	val membership = membershipOf(chain)
	val uids = membership.keys.sorted().toIntArray()
	val mergedIndexOf = uids.withIndex().associate { (vertexIndex, uid) -> uid to vertexIndex }
	val vertexCount = uids.size
	val canvasPositions = FloatArray(vertexCount * 2)
	val uvs = FloatArray(vertexCount * 2)
	val slotInfluence = IntArray(vertexCount * 2) { -1 }
	val slotWeight = FloatArray(vertexCount * 2)
	val pairWeightsByGlue = chain.glues.map { glue -> (0 until glue.pairCount).associate { pairIndex -> glue.uidsA[pairIndex] to (glue.weightsA[pairIndex] to glue.weightsB[pairIndex]) } }

	for ((vertexIndex, uid) in uids.withIndex()) {
		val members = membership.getValue(uid)
		val first = chain.segments[members.first()]
		val firstIndex = first.indexOfUid.getValue(uid)
		first.positions.copyInto(canvasPositions, vertexIndex * 2, firstIndex * 2, firstIndex * 2 + 2)
		first.uvs.copyInto(uvs, vertexIndex * 2, firstIndex * 2, firstIndex * 2 + 2)
		slotInfluence[vertexIndex * 2] = members.first()

		if (members.size == 1) {
			slotWeight[vertexIndex * 2] = 1f

			continue
		}

		// The checks guarantee two neighbors, k and k + 1, joined by glue k.
		val (weightA, weightB) = pairWeightsByGlue[members.first()].getValue(uid)
		slotWeight[vertexIndex * 2] = weightB
		slotInfluence[vertexIndex * 2 + 1] = members[1]
		slotWeight[vertexIndex * 2 + 1] = weightA
	}

	val triangles = ArrayList<Int>()
	val triangleOwner = ArrayList<Int>()

	for ((segmentIndex, segment) in chain.segments.withIndex()) {
		for (vertexIndex in segment.indices) {
			triangles.add(mergedIndexOf.getValue(segment.uids[vertexIndex]))
		}

		repeat(segment.indices.size / 3) { triangleOwner.add(segmentIndex) }
	}

	return LiftOutcome.Lifted(
		LiftedSkin(
			segmentIds = chain.segmentIds,
			influences = drawables.map { drawable -> drawable.parentDeformerId },
			uids = uids,
			canvasPositions = canvasPositions,
			uvs = uvs,
			triangles = triangles.toIntArray(),
			triangleOwner = triangleOwner.toIntArray(),
			slotInfluence = slotInfluence,
			slotWeight = slotWeight,
			restByInfluence =
				chain.segments.zip(drawables).map { (segment, drawable) ->
					scatter(segment, mergedIndexOf, vertexCount, drawable.mesh?.localPositions ?: FloatArray(0), Float.NaN)
				},
			offsetsByInfluence =
				chain.segments.zip(drawables).map { (segment, drawable) ->
					drawable.geometryGrid?.let { grid ->
						KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(scatter(segment, mergedIndexOf, vertexCount, cell.form.positionDeltas, 0f))) })
					}
				},
		),
	)
}

/**
 * Spreads one segment's per-vertex values over the merged vertices.
 *
 * @param GraphMesh segment The segment.
 * @param Map mergedIndexOf UID to merged vertex.
 * @param Int vertexCount The merged vertex count.
 * @param FloatArray values The segment's values, interleaved x, y.
 * @param Float fill The value for a merged vertex the segment does not hold.
 * @return FloatArray The merged values, interleaved x, y.
 */
private fun scatter(segment: GraphMesh, mergedIndexOf: Map<Int, Int>, vertexCount: Int, values: FloatArray, fill: Float): FloatArray {
	val merged = FloatArray(vertexCount * 2) { fill }

	for ((vertexIndex, uid) in segment.uids.withIndex()) {
		val mergedIndex = mergedIndexOf.getValue(uid)
		merged[mergedIndex * 2] = values[vertexIndex * 2]
		merged[mergedIndex * 2 + 1] = values[vertexIndex * 2 + 1]
	}

	return merged
}