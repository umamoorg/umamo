package org.umamo.edit.mesh

import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.MeshDeltaForm
import org.umamo.runtime.model.SkinBinding
import org.umamo.runtime.model.SkinInfluence

/*
 * A skin carried through a topology edit.
 *
 * An influence holds, per member vertex, a weight, a rest position in its deformer's space, and keyed offsets.
 * A new vertex that is one old vertex, kept or copied, takes that vertex's entries as they are.  A new vertex
 * made from several old ones (a merge at the center, a cut across an edge) takes their mean or blend, by the
 * recipe the mesh's own deltas follow, when every one of them is a member.  When some are members and some are
 * not, the new vertex would need a rest position under a deformer part of it never rested under, and making one
 * takes the deformers' spaces, which this module does not have.  The edit is refused instead.
 */

/**
 * This skin after a topology edit, each influence's members, weights, rest positions, and offsets rebuilt for the
 * new vertices.
 *
 * @param List<VertexSource> vertexSources  One source per new vertex.
 * @param Int                oldVertexCount The old mesh's vertex count.
 * @return SkinBinding? The carried skin, or null when a new vertex draws on old vertices that are not weighted to
 *   the same deformers.
 */
internal fun SkinBinding.throughTopologyEdit(vertexSources: List<VertexSource>, oldVertexCount: Int): SkinBinding? {
	val carried = ArrayList<SkinInfluence>(influences.size)

	for (influence in influences) {
		carried.add(influence.throughTopologyEdit(vertexSources, oldVertexCount) ?: return null)
	}

	return SkinBinding(carried)
}

/**
 * This influence after a topology edit.  An influence left with no member stays, bound to the mesh with no
 * vertex weighted to it.
 *
 * @param List<VertexSource> vertexSources  One source per new vertex.
 * @param Int                oldVertexCount The old mesh's vertex count.
 * @return SkinInfluence? The carried influence, or null when a new vertex draws on both members and vertices
 *   that are not.
 */
private fun SkinInfluence.throughTopologyEdit(vertexSources: List<VertexSource>, oldVertexCount: Int): SkinInfluence? {
	val memberOfOldVertex = IntArray(oldVertexCount) { -1 }

	for (memberIndex in 0 until memberCount) {
		if (vertices[memberIndex] in 0 until oldVertexCount) {
			memberOfOldVertex[vertices[memberIndex]] = memberIndex
		}
	}

	val newMembers = ArrayList<Int>()
	// Each new member's source again, naming old members where the edit's source names old vertices.
	val memberSources = ArrayList<VertexSource>()

	for ((newVertex, source) in vertexSources.withIndex()) {
		val oldVertices = oldVerticesOf(source)
		val oldMembers = IntArray(oldVertices.size) { term -> memberOfOldVertex.getOrElse(oldVertices[term]) { -1 } }
		val memberTerms = oldMembers.count { memberIndex -> memberIndex >= 0 }

		if (memberTerms == 0) {
			continue
		}

		if (memberTerms < oldMembers.size) {
			return null
		}

		newMembers.add(newVertex)
		memberSources.add(
			when (source) {
				is VertexSource.FromOld -> VertexSource.FromOld(oldMembers[0])
				is VertexSource.AverageOf -> VertexSource.AverageOf(oldMembers.toList())
				is VertexSource.LerpOf -> VertexSource.LerpOf(oldMembers[0], oldMembers[1], source.fraction)
				is VertexSource.Weighted -> VertexSource.Weighted(oldMembers, source.weights)
			},
		)
	}

	// The weights ride the per-vertex recipe as the first component of a pair.
	val weightPairs = FloatArray(memberCount * 2) { component -> if (component % 2 == 0) weights[component / 2] else 0f }
	val carriedWeightPairs = remapPerVertex(weightPairs, memberSources, memberCount)

	return SkinInfluence(
		deformerId = deformerId,
		vertices = newMembers.toIntArray(),
		weights = FloatArray(newMembers.size) { memberIndex -> carriedWeightPairs[memberIndex * 2] },
		restPositions = remapPerVertex(restPositions, memberSources, memberCount),
		offsetGrid =
			offsetGrid?.let { grid ->
				KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(remapPerVertex(cell.form.positionDeltas, memberSources, memberCount))) })
			},
	)
}

/**
 * The old vertices a new vertex's source reads, in the source's own order.
 *
 * @param VertexSource source The source.
 * @return IntArray The old vertex indices.
 */
private fun oldVerticesOf(source: VertexSource): IntArray =
	when (source) {
		is VertexSource.FromOld -> intArrayOf(source.oldIndex)
		is VertexSource.AverageOf -> source.oldIndices.toIntArray()
		is VertexSource.LerpOf -> intArrayOf(source.oldA, source.oldB)
		is VertexSource.Weighted -> source.oldIndices
	}