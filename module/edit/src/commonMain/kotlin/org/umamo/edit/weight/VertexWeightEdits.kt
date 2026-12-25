package org.umamo.edit.weight

import org.umamo.edit.EditorSession
import org.umamo.edit.MeshElement
import org.umamo.edit.MeshSelection
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.change.WeightChange
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.normalizedAll
import org.umamo.runtime.model.weightsAt
import org.umamo.runtime.model.withWeightsCopied

/*
 * The active vertex's own weights, edited one at a time through the session: a weight set in one group, that weight or
 * all of them given to the other selected vertices, and the whole brought to sum to 1.
 *
 * Like Assign, each goes through the model's weight rules with the drawable's locks and is one history step.  None
 * puts a row on the operation strip, since the vertex's weights stay on screen to be set again.
 */

/**
 * One vertex of a drawable that has vertex groups.
 *
 * @property DrawableId drawableId  The drawable.
 * @property Int        vertexIndex The vertex, as an index into its mesh.
 */
data class WeightVertex(val drawableId: DrawableId, val vertexIndex: Int)

/**
 * The vertex whose weights a panel lists: a selection's active element, where that is a vertex of a drawable with a
 * vertex group.  Outside vertex select mode the active element is an edge or a face, and there is none.
 *
 * @param PuppetModel   model     The model.
 * @param MeshSelection selection The Edit session's selection.
 * @return WeightVertex? The vertex, or null.
 */
fun activeWeightVertexOf(model: PuppetModel, selection: MeshSelection): WeightVertex? {
	val active = selection.activeElement ?: return null
	val vertex = active.element as? MeshElement.Vertex ?: return null
	val drawable = active.drawableId?.let { drawableId -> model.drawableOf(drawableId) } ?: return null
	val vertexCount = drawable.mesh?.vertexCount ?: return null

	return if (drawable.skin != null && vertex.index in 0 until vertexCount) WeightVertex(drawable.id, vertex.index) else null
}

/**
 * The session's active vertex, where its drawable has a vertex group (see [activeWeightVertexOf]).
 *
 * @return WeightVertex? The vertex, or null.
 */
fun EditorSession.activeWeightVertex(): WeightVertex? = activeWeightVertexOf(model.value, meshSelection.value)

/**
 * The selected vertices of a vertex's own drawable but the vertex itself: the ones its weights are copied to.
 *
 * @param WeightVertex vertex The vertex the weights are read from.
 * @return IntArray The other vertices, in no set order.
 */
fun EditorSession.otherSelectedVerticesOf(vertex: WeightVertex): IntArray = selectedVerticesOf(vertex.drawableId).filter { vertexIndex -> vertexIndex != vertex.vertexIndex }.toIntArray()

/**
 * Whether a vertex's drawable has another vertex selected for a weight to be copied to.  It counts the selected
 * elements, which are vertices whenever one is the active element, so a panel can ask it as often as it draws.
 *
 * @param WeightVertex vertex The vertex the weights are read from.
 * @return Boolean True when there is one.
 */
fun EditorSession.hasOtherSelectedVertices(vertex: WeightVertex): Boolean = meshSelection.value.elementsOf(vertex.drawableId).any { element -> element != MeshElement.Vertex(vertex.vertexIndex) }

/**
 * Whether the active vertex's weights can be copied whole: another vertex of its drawable is selected, and no group
 * that holds the active vertex is locked, since a locked group would take no weight and the copies would differ.
 *
 * @return Boolean True when [copyVertexWeights] applies.
 */
fun EditorSession.canCopyActiveVertexWeights(): Boolean {
	val vertex = activeWeightVertex() ?: return false
	val locked = lockedVertexGroupsOf(vertex.drawableId)

	return hasOtherSelectedVertices(vertex) && groupDeformersHolding(model.value, vertex).none { deformerId -> deformerId in locked }
}

/**
 * The deformers whose groups a vertex is in, in the skin's order.
 *
 * @param PuppetModel  model  The model.
 * @param WeightVertex vertex The vertex.
 * @return List<DeformerId> The deformers.
 */
private fun groupDeformersHolding(model: PuppetModel, vertex: WeightVertex): List<DeformerId> =
	model.drawableOf(vertex.drawableId)?.skin?.weightsAt(vertex.vertexIndex).orEmpty().map { held -> held.deformerId }

/**
 * A model with one vertex's weight in a group it is in set, as [setVertexWeight] would leave it.
 *
 * @param PuppetModel  model      The model.
 * @param WeightVertex vertex     The vertex.
 * @param DeformerId   deformerId The deformer the group is of.
 * @param Float        weight     The weight.
 * @return PuppetModel The edited model, or [model] when nothing changes.
 */
private fun EditorSession.vertexWeightSet(model: PuppetModel, vertex: WeightVertex, deformerId: DeformerId, weight: Float): PuppetModel =
	weightAssigned(model, vertex.drawableId, VertexGroupRef.OfDeformer(deformerId), intArrayOf(vertex.vertexIndex), weight, joinRests = null, weightEditRulesOf(vertex.drawableId))

/**
 * The model [setVertexWeight] would commit, for a scrub to show while it is in flight.
 *
 * @param WeightVertex vertex     The vertex.
 * @param DeformerId   deformerId The deformer the group is of.
 * @param Float        weight     The weight, from 0 to 1.
 * @return PuppetModel? The model, or null when the weight would change nothing.
 */
fun EditorSession.previewVertexWeight(vertex: WeightVertex, deformerId: DeformerId, weight: Float): PuppetModel? {
	val current = model.value

	return vertexWeightSet(current, vertex, deformerId, weight).takeIf { edited -> edited !== current }
}

/**
 * Sets the weight one vertex gives a group it is in, as one undo step, its other weights settled by Auto Normalize and
 * the drawable's locks.  A locked group's weight stays, and a vertex that is not in the group is not put there.
 *
 * @param WeightVertex vertex     The vertex.
 * @param DeformerId   deformerId The deformer the group is of.
 * @param Float        weight     The weight, from 0 to 1.
 */
fun EditorSession.setVertexWeight(vertex: WeightVertex, deformerId: DeformerId, weight: Float) {
	mutate(WeightChange.Assign(vertex.drawableId, VertexGroupRef.OfDeformer(deformerId))) { model -> vertexWeightSet(model, vertex, deformerId, weight) }
}

/**
 * Brings one vertex's bone weights to sum to 1, as one undo step, so its parent keeps none of it.  A locked group's
 * weight stays.
 *
 * @param WeightVertex vertex The vertex.
 */
fun EditorSession.normalizeVertexWeights(vertex: WeightVertex) {
	val locked = lockedVertexGroupsOf(vertex.drawableId)

	mutate(WeightChange.NormalizeVertex(vertex.drawableId, vertex.vertexIndex)) { model ->
		model.withSkinEdited(vertex.drawableId) { _, skin, vertexCount -> skin.normalizedAll(intArrayOf(vertex.vertexIndex), vertexCount, locked) }
	}
}

/**
 * Gives other vertices the weight one vertex has in a group, as one undo step, each one's other weights settled by
 * Auto Normalize and the drawable's locks.  A locked group takes no weight.
 *
 * @param WeightVertex vertex     The vertex the weight is read from; nothing is copied when it is not in the group.
 * @param DeformerId   deformerId The deformer the group is of.
 * @param IntArray     toVertices The vertices to give it to.
 * @param FloatArray?  joinRests  Where each mesh vertex rests in the group's deformer's space, x then y, for the
 *   vertices that join the group; null sets the weight on its members alone.
 */
fun EditorSession.copyVertexWeight(vertex: WeightVertex, deformerId: DeformerId, toVertices: IntArray, joinRests: FloatArray?) {
	val rules = weightEditRulesOf(vertex.drawableId)

	mutate(WeightChange.CopyFromVertex(vertex.drawableId, deformerId)) { model ->
		val held = model.drawableOf(vertex.drawableId)?.skin?.weightsAt(vertex.vertexIndex)?.firstOrNull { weight -> weight.deformerId == deformerId }

		if (held == null) model else weightAssigned(model, vertex.drawableId, VertexGroupRef.OfDeformer(deformerId), toVertices, held.weight, joinRests, rules)
	}
}

/**
 * Gives other vertices all of one vertex's weights, as one undo step: each ends in the groups that vertex is in, at
 * its weights, and out of the ones it is not (see [withWeightsCopied]).  Auto Normalize is not read, since a copy is
 * to match what it was copied from.
 *
 * @param WeightVertex                vertex     The vertex the weights are read from.
 * @param IntArray                    toVertices The vertices to give them to.
 * @param Map<DeformerId, FloatArray> joinRests  Where each mesh vertex rests in a deformer's space, x then y, for each
 *   group a vertex may have to join.
 */
fun EditorSession.copyVertexWeights(vertex: WeightVertex, toVertices: IntArray, joinRests: Map<DeformerId, FloatArray>) {
	val locked = lockedVertexGroupsOf(vertex.drawableId)

	mutate(WeightChange.CopyFromVertex(vertex.drawableId, null)) { model ->
		model.withSkinEdited(vertex.drawableId) { _, skin, vertexCount -> skin.withWeightsCopied(vertex.vertexIndex, toVertices, vertexCount, locked, joinRests) }
	}
}