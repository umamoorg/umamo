package org.umamo.runtime.modifier

import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.Glue
import org.umamo.runtime.model.GluePair
import org.umamo.runtime.model.edgeKeyOf

/*
 * Propagates glues onto midpoints added by modifiers along a seam.
 *
 * Because modifiers operate on one mesh at a time, seam propagation runs after all per-mesh modifiers complete.
 * New pairs only join two newly added vertices; pairing a new vertex with an authored one could displace an existing
 * weld.
 */

/**
 * Pair of glued drawables whose seam was split on one side only, leaving unglued midpoints on that side.
 *
 * @property DrawableId meshA The glue's first mesh.
 * @property DrawableId meshB The glue's second mesh.
 */
data class UnevenSeam(val meshA: DrawableId, val meshB: DrawableId)

/**
 * Returns whether two meshes share the same vertex count, triangles, and loose edges, ignoring vertex positions.
 *
 * @param DrawableMesh other The mesh to compare against.
 * @return Boolean True when topology matches.
 */
internal fun DrawableMesh.isConnectedLike(other: DrawableMesh): Boolean =
	vertexCount == other.vertexCount && indices.contentEquals(other.indices) && looseEdges.contentEquals(other.looseEdges)

/**
 * One endpoint mesh of a glue after modifier evaluation.
 *
 * @property DrawableMesh mesh         The mesh.
 * @property IntArray     midpointEnds Endpoint pairs for added vertices, as in [ModifierResult.Modified.midpointEnds].
 */
internal class GluedMesh(val mesh: DrawableMesh, val midpointEnds: IntArray) {
	/** Number of vertices added by modifiers, or 0 if no midpoints were recorded. */
	private val addedCount: Int get() = midpointEnds.size / 2

	/**
	 * Returns whether [other] has identical midpoint records and topology, ignoring vertex positions.
	 *
	 * @param GluedMesh other The mesh to compare against.
	 * @return Boolean True when both have the same midpoints and edges.
	 */
	fun isSplitLike(other: GluedMesh): Boolean =
		midpointEnds.contentEquals(other.midpointEnds) && mesh.isConnectedLike(other.mesh)

	/**
	 * Calls [visit] for every midpoint, in order.
	 *
	 * @param Function visit Called with the midpoint vertex index and its two endpoint indices.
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
	 * Indexes midpoints by the edge they bisect.
	 *
	 * @return Map<Long, Int> Midpoint vertex index keyed by [edgeKeyOf] of its endpoints.
	 */
	fun midpointByEdge(): Map<Long, Int> {
		val midpoints = HashMap<Long, Int>(midpointEnds.size)
		forEachMidpoint { vertex, first, second -> midpoints[edgeKeyOf(first, second)] = vertex }

		return midpoints
	}

	/**
	 * Returns all current triangle and loose edges of the mesh.
	 *
	 * @return Set<Long> Edge keys produced by [edgeKeyOf].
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
 * Cached record of a glue propagated onto its meshes' added midpoints.
 *
 * @property GluedMesh meshA    The first mesh.
 * @property GluedMesh meshB    The second mesh.
 * @property Glue      modified The updated glue, or the authored glue if no pairs were added.
 * @property Boolean   isUneven True if any seam edge was split on only one side.
 */
internal class ModifiedGlue(val meshA: GluedMesh, val meshB: GluedMesh, val modified: Glue, val isUneven: Boolean)

/**
 * Pairs each midpoint between two glued vertices with the midpoint between their partners using averaged weights,
 * preserving authored pairs first.
 *
 * @param GluedMesh meshA This glue's first mesh.
 * @param GluedMesh meshB Its second mesh.
 * @return ModifiedGlue The propagated glue record.
 */
internal fun Glue.onMidpoints(meshA: GluedMesh, meshB: GluedMesh): ModifiedGlue {
	val pairsByVertexA = pairs.groupByTo(HashMap()) { pair -> pair.indexA }
	val midpointByEdgeB = meshB.midpointByEdge()
	val added = ArrayList<GluePair>()

	// Midpoint endpoints always precede the midpoint, so a single pass handles recursive splits.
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
 * Returns whether [split] bisects a seam edge that remains unsplit in [other].  Edges between glued vertices absent from
 * [other] are not part of the seam and are ignored.
 *
 * @param GluedMesh           split          The mesh whose midpoints are inspected.
 * @param Map<Int, List<Int>> partnersOf     Partner vertices in [other] for each glued vertex in [split].
 * @param GluedMesh           other          The opposing mesh.
 * @param Map<Long, Int>      otherMidpoints Midpoint index map for [other] from [GluedMesh.midpointByEdge].
 * @return Boolean True if an unsplit opposing seam edge exists.
 */
private fun splitsAnEdgeLeftWholeIn(split: GluedMesh, partnersOf: Map<Int, List<Int>>, other: GluedMesh, otherMidpoints: Map<Long, Int>): Boolean {
	// Lazily constructed only when a midpoint has no matching partner midpoint.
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