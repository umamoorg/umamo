package org.umamo.edit.mesh

import org.umamo.edit.weight.hasRestFor
import org.umamo.runtime.model.DeformerId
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
 * recipe the mesh's own deltas follow.  Where some of them are members and some are not, one that is not counts at
 * weight 0, with no offset, resting where it would were it to join.  Measuring that place takes the deformers'
 * spaces, which this module does not have, so the caller hands it over; without it the edit is refused.
 */

/**
 * This skin after a topology edit, each influence's members, weights, rest positions, and offsets rebuilt for the
 * new vertices.
 *
 * @param List<VertexSource> vertexSources  One source per new vertex.
 * @param Int                oldVertexCount The old mesh's vertex count.
 * @param Function           joinRestsOf    Where each old vertex would rest in a deformer's space, x then y, NaN for one
 *   it cannot reach, or null when that cannot be measured; asked only for a deformer some new vertex half joins.
 * @return SkinBinding? The carried skin, or null when a new vertex draws on both members and vertices that are not,
 *   and where those would rest is not known.
 */
internal fun SkinBinding.throughTopologyEdit(vertexSources: List<VertexSource>, oldVertexCount: Int, joinRestsOf: (DeformerId) -> FloatArray?): SkinBinding? {
	val carried = ArrayList<SkinInfluence>(influences.size)

	for (influence in influences) {
		carried.add(influence.throughTopologyEdit(vertexSources, oldVertexCount, joinRestsOf) ?: return null)
	}

	return SkinBinding(carried)
}

/**
 * This influence after a topology edit.  An influence left with no member stays, bound to the mesh with no
 * vertex weighted to it.
 *
 * @param List<VertexSource> vertexSources  One source per new vertex.
 * @param Int                oldVertexCount The old mesh's vertex count.
 * @param Function           joinRestsOf    Where each old vertex would rest in a deformer's space, NaN for one it cannot
 *   reach, or null when that cannot be measured.
 * @return SkinInfluence? The carried influence, or null when a new vertex draws on both members and vertices
 *   that are not, and where those would rest is not known.
 */
private fun SkinInfluence.throughTopologyEdit(vertexSources: List<VertexSource>, oldVertexCount: Int, joinRestsOf: (DeformerId) -> FloatArray?): SkinInfluence? {
	val memberOfOldVertex = IntArray(oldVertexCount) { -1 }

	for (memberIndex in 0 until memberCount) {
		if (vertices[memberIndex] in 0 until oldVertexCount) {
			memberOfOldVertex[vertices[memberIndex]] = memberIndex
		}
	}

	val newMembers = ArrayList<Int>()
	// Each new member's source again, naming old members where the edit's source names old vertices.
	val memberSources = ArrayList<VertexSource>()
	// The old vertices that are not members but are blended with one, each with the entry it takes after the members'.
	val joiningEntryOf = LinkedHashMap<Int, Int>()

	for ((newVertex, source) in vertexSources.withIndex()) {
		val oldVertices = oldVerticesOf(source)
		val oldMembers = IntArray(oldVertices.size) { term -> memberOfOldVertex.getOrElse(oldVertices[term]) { -1 } }
		val memberTerms = oldMembers.count { memberIndex -> memberIndex >= 0 }

		if (memberTerms == 0) {
			continue
		}

		if (memberTerms < oldMembers.size) {
			// Members at weight 0 have no weight to pass on, so the new vertex stays out of the group.
			if (oldMembers.none { memberIndex -> memberIndex >= 0 && weights[memberIndex] > 0f }) {
				continue
			}

			for (term in oldMembers.indices) {
				if (oldMembers[term] < 0) {
					oldMembers[term] = joiningEntryOf.getOrPut(oldVertices[term]) { memberCount + joiningEntryOf.size }
				}
			}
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

	val joinRests =
		if (joiningEntryOf.isEmpty()) {
			FloatArray(0)
		} else {
			val everyRest = joinRestsOf(deformerId)?.takeIf { rests -> joiningEntryOf.keys.all { oldVertex -> rests.hasRestFor(oldVertex, oldVertexCount) } } ?: return null

			remapPerVertex(everyRest, joiningEntryOf.keys.map { oldVertex -> VertexSource.FromOld(oldVertex) }, oldVertexCount)
		}
	val entryCount = memberCount + joiningEntryOf.size
	// The weights ride the per-vertex recipe as the first component of a pair.  A joining vertex's weight and offsets
	// lie past the end of the members' arrays, which the recipe reads as zero.
	val weightPairs = FloatArray(memberCount * 2) { component -> if (component % 2 == 0) weights[component / 2] else 0f }
	val carriedWeightPairs = remapPerVertex(weightPairs, memberSources, entryCount)

	return SkinInfluence(
		deformerId = deformerId,
		vertices = newMembers.toIntArray(),
		weights = FloatArray(newMembers.size) { memberIndex -> carriedWeightPairs[memberIndex * 2] },
		restPositions = remapPerVertex(restPositions + joinRests, memberSources, entryCount),
		offsetGrid =
			offsetGrid?.let { grid ->
				KeyformGrid(grid.axes, grid.cells.map { cell -> KeyformCell(cell.coordinate, MeshDeltaForm(remapPerVertex(cell.form.positionDeltas, memberSources, entryCount))) })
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