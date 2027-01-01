package org.umamo.runtime.modifier

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.edgeKeyOf

/*
 * Gluing the midpoints modifiers add along a seam.
 *
 * A glue joins vertices, so a seam whose edges are split can open at every new vertex.  Each modifier sees one mesh,
 * which makes this a step of its own once all of them are done.
 *
 * A new pair only ever joins two new vertices.  Glued to one of the rigger's own, it could take the place of a weld
 * that vertex already has, and move it.
 */

/**
 * Two glued meshes whose seam has an edge that modifiers split on one side only.  The vertices the other mesh lacks are
 * not glued, so the seam can open there.
 *
 * @property DrawableId meshA The glue's first mesh.
 * @property DrawableId meshB The glue's second mesh.
 */
data class UnevenSeam(val meshA: DrawableId, val meshB: DrawableId)

/**
 * Returns whether two meshes have the same vertex count, triangles, and loose edges, wherever their vertices are.
 *
 * @param DrawableMesh other The mesh to compare against.
 * @return Boolean True when they match.
 */
internal fun DrawableMesh.isConnectedLike(other: DrawableMesh): Boolean =
	vertexCount == other.vertexCount && indices.contentEquals(other.indices) && looseEdges.contentEquals(other.looseEdges)

/**
 * One mesh of a glue after its modifiers.
 *
 * @property DrawableMesh mesh         The mesh.
 * @property IntArray     midpointEnds Ends of the vertices its modifiers added, as in [ModifierResult.Modified.midpointEnds].
 */
internal class GluedMesh(val mesh: DrawableMesh, val midpointEnds: IntArray) {
	/** How many vertices the modifiers added, or 0 when they named no midpoint. */
	private val addedCount: Int get() = midpointEnds.size / 2

	/**
	 * Returns whether a glue's new pairs would be the same on [other], which may have its vertices in other places.
	 *
	 * @param GluedMesh other The mesh to compare against.
	 * @return Boolean True when both have the same midpoints and edges.
	 */
	fun isSplitLike(other: GluedMesh): Boolean =
		midpointEnds.contentEquals(other.midpointEnds) && mesh.isConnectedLike(other.mesh)

	/**
	 * Calls [visit] for every midpoint, in order.
	 *
	 * @param Function visit Called with the midpoint's vertex and its two ends.
	 */
	inline fun forEachMidpoint(visit: (Int, Int, Int) -> Unit) {
		val firstAdded = mesh.vertexCount - addedCount

		for (added in 0 until addedCount) {
			if (midpointEnds[added * 2] != NOT_A_MIDPOINT) {
				visit(firstAdded + added, midpointEnds[added * 2], midpointEnds[added * 2 + 1])
			}
		}
	}

	/**
	 * Indexes the midpoints by the edge each was put on.
	 *
	 * @return Map<Long, Int> The midpoint's vertex by [edgeKeyOf] its ends.
	 */
	fun midpointByEdge(): Map<Long, Int> {
		val midpoints = HashMap<Long, Int>(midpointEnds.size)
		forEachMidpoint { vertex, first, second -> midpoints[edgeKeyOf(first, second)] = vertex }

		return midpoints
	}

	/**
	 * Returns the edges the mesh has now, of its triangles and loose ones alike.
	 *
	 * @return Set<Long> The edges, each as [edgeKeyOf] its ends.
	 */
	fun edges(): Set<Long> {
		val edges = HashSet<Long>(mesh.indices.size + mesh.looseEdges.size)

		for (corner in mesh.indices.indices) {
			val next = if (corner % 3 == 2) corner - 2 else corner + 1
			edges.add(edgeKeyOf(mesh.indices[corner], mesh.indices[next]))
		}

		for (edgeStart in mesh.looseEdges.indices step 2) {
			edges.add(edgeKeyOf(mesh.looseEdges[edgeStart], mesh.looseEdges[edgeStart + 1]))
		}

		return edges
	}
}

/**
 * Record of one glue carried onto its meshes' midpoints, kept so the next run can use it again.
 *
 * @property GluedMesh meshA    The first mesh.
 * @property GluedMesh meshB    The second mesh.
 * @property Glue      modified The glue with its new pairs, or the authored one when it gained none.
 * @property Boolean   isUneven Whether an edge of the seam was split on one side only.
 */
internal class ModifiedGlue(val meshA: GluedMesh, val meshB: GluedMesh, val modified: Glue, val isUneven: Boolean)

/**
 * Glues every midpoint between two glued vertices to the midpoint between their partners, with the average of the two
 * pairs' weights.  The authored pairs stay first.
 *
 * @param GluedMesh meshA This glue's first mesh.
 * @param GluedMesh meshB Its second mesh.
 * @return ModifiedGlue The glue on the split meshes.
 */
internal fun Glue.onMidpoints(meshA: GluedMesh, meshB: GluedMesh): ModifiedGlue {
	val pairsByVertexA = pairs.groupByTo(HashMap()) { pair -> pair.indexA }
	val midpointByEdgeB = meshB.midpointByEdge()
	val added = ArrayList<GluePair>()

	// A midpoint's ends come before it, so one pass also covers midpoints between midpoints.
	meshA.forEachMidpoint { vertex, first, second ->
		val pairsHere = LinkedHashMap<Int, GluePair>()

		for (firstPair in pairsByVertexA[first].orEmpty()) {
			for (secondPair in pairsByVertexA[second].orEmpty()) {
				val partner = midpointByEdgeB[edgeKeyOf(firstPair.indexB, secondPair.indexB)] ?: continue
				pairsHere[partner] = GluePair(vertex, partner, (firstPair.weightA + secondPair.weightA) / 2f, (firstPair.weightB + secondPair.weightB) / 2f)
			}
		}

		if (pairsHere.isNotEmpty()) {
			pairsByVertexA[vertex] = pairsHere.values.toMutableList()
			added.addAll(pairsHere.values)
		}
	}

	val allPairs = pairs + added
	val isUneven =
		splitsAnEdgeLeftWholeIn(meshA, allPairs.groupBy({ pair -> pair.indexA }, { pair -> pair.indexB }), meshB, midpointByEdgeB) ||
			splitsAnEdgeLeftWholeIn(meshB, allPairs.groupBy({ pair -> pair.indexB }, { pair -> pair.indexA }), meshA, meshA.midpointByEdge())

	return ModifiedGlue(meshA, meshB, if (added.isEmpty()) this else copy(pairs = allPairs), isUneven)
}

/**
 * Returns whether [split] has a midpoint on an edge of the seam that [other] still has in one piece.  An edge between
 * two glued vertices that [other] never had is not one the seam follows, so it does not count.
 *
 * @param GluedMesh           split          The mesh whose midpoints are looked at.
 * @param Map<Int, List<Int>> partnersOf     Every glued vertex of [split] with its partners in [other].
 * @param GluedMesh           other          The mesh on the other side.
 * @param Map<Long, Int>      otherMidpoints The midpoints of [other], as [GluedMesh.midpointByEdge] has them.
 * @return Boolean True when such an edge exists.
 */
private fun splitsAnEdgeLeftWholeIn(split: GluedMesh, partnersOf: Map<Int, List<Int>>, other: GluedMesh, otherMidpoints: Map<Long, Int>): Boolean {
	// Only built once a midpoint has nothing to be glued to, so an evenly split seam skips it.
	val wholeEdges by lazy(LazyThreadSafetyMode.NONE) { other.edges() }

	split.forEachMidpoint { _, first, second ->
		for (firstPartner in partnersOf[first].orEmpty()) {
			for (secondPartner in partnersOf[second].orEmpty()) {
				val edge = edgeKeyOf(firstPartner, secondPartner)

				if (edge !in otherMidpoints && edge in wholeEdges) {
					return true
				}
			}
		}
	}

	return false
}