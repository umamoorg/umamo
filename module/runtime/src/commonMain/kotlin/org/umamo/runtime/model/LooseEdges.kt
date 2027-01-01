package org.umamo.runtime.model

/** Shared empty array for meshes without loose edges so identity checks see no change. */
val NO_LOOSE_EDGES = IntArray(0)

/**
 * Filters [candidates] to valid edges that do not belong to any triangle in [indices].
 *
 * Returns each surviving edge once, low vertex index first, in first-seen order.  Self-loops and
 * out-of-range vertex indices are discarded.
 *
 * @param IntArray candidates  Vertex index pairs in either vertex order.
 * @param IntArray indices     The mesh's triangle indices.
 * @param Int      vertexCount Total vertex count of the mesh.
 * @return IntArray Vertex index pairs for loose edges, or [NO_LOOSE_EDGES] if none remain.
 */
fun looseEdgesOf(candidates: IntArray, indices: IntArray, vertexCount: Int): IntArray {
	if (candidates.isEmpty()) {
		return NO_LOOSE_EDGES
	}

	// Pre-populate triangle edges so both triangle sides and duplicate candidates fail taken.add.
	val taken = HashSet<Long>(indices.size + candidates.size / 2)

	for (triangleStart in 0..indices.size - 3 step 3) {
		for (corner in 0 until 3) {
			taken.add(edgeKeyOf(indices[triangleStart + corner], indices[triangleStart + (corner + 1) % 3]))
		}
	}

	val loose = IntArray(candidates.size)
	var written = 0

	for (edgeStart in 0..candidates.size - 2 step 2) {
		val low = minOf(candidates[edgeStart], candidates[edgeStart + 1])
		val high = maxOf(candidates[edgeStart], candidates[edgeStart + 1])

		if (low < 0 || high >= vertexCount || low == high || !taken.add(edgeKeyOf(low, high))) {
			continue
		}

		loose[written] = low
		loose[written + 1] = high
		written += 2
	}

	return if (written == 0) NO_LOOSE_EDGES else loose.copyOf(written)
}

/**
 * Packs an undirected edge into a canonical key independent of vertex order.
 *
 * @param Int vertexA First vertex index.
 * @param Int vertexB Second vertex index.
 * @return Long Canonical edge key.
 */
internal fun edgeKeyOf(vertexA: Int, vertexB: Int): Long = (minOf(vertexA, vertexB).toLong() shl 32) or maxOf(vertexA, vertexB).toLong()