package org.umamo.runtime.model

/** The loose edges of a mesh that has none: one array, so a reader that compares by identity sees no change. */
val NO_LOOSE_EDGES = IntArray(0)

/**
 * The loose edges among some candidate edges of a mesh: those that are a side of none of its triangles.
 *
 * Each edge comes out with its lower vertex first, once, in the order it was first offered.  A candidate that joins a
 * vertex to itself or names a vertex the mesh does not have is left out, so an edit can offer its edges as it
 * renumbered them.
 *
 * @param IntArray candidates  Two vertices per edge, in either order.
 * @param IntArray indices     The mesh's triangle indices.
 * @param Int      vertexCount How many vertices the mesh has.
 * @return IntArray Two vertices per loose edge; [NO_LOOSE_EDGES] when there is none.
 */
fun looseEdgesOf(candidates: IntArray, indices: IntArray, vertexCount: Int): IntArray {
	if (candidates.isEmpty()) {
		return NO_LOOSE_EDGES
	}

	// Holding the triangles' sides from the start leaves out a candidate that is one and a repeated one alike.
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
 * One undirected edge as a single value, the same from either end.
 *
 * @param Int vertexA One end.
 * @param Int vertexB The other.
 * @return Long The value.
 */
private fun edgeKeyOf(vertexA: Int, vertexB: Int): Long = (minOf(vertexA, vertexB).toLong() shl 32) or maxOf(vertexA, vertexB).toLong()