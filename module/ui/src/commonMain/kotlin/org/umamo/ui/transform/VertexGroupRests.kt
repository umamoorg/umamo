package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.weight.assignVertexWeights
import org.umamo.edit.weight.selectedVerticesOf
import org.umamo.edit.weight.vertexGroupTarget
import org.umamo.render.eval.parentSpaceAt
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/*
 * Where a vertex rests when it joins a vertex group.
 *
 * A group's deformer places each member from a rest position in the deformer's own space.  A vertex that joins takes
 * the place it is drawn at now, at the default pose, read back through the deformer: so joining moves nothing at rest,
 * and from there the vertex follows the deformer by its weight.  Reading a place back through a deformer takes the
 * evaluator, which is why this half of Assign lives here and hands :edit plain numbers.
 */

/**
 * Where every vertex of a drawable would rest in a deformer's space, were it to join that deformer's group: the place
 * the default pose draws it, through the deformer's own chain.
 *
 * @param PuppetModel model      The model.
 * @param DrawableId  drawableId The drawable.
 * @param DeformerId  deformerId The group's deformer.
 * @return FloatArray? One rest per mesh vertex, x then y, or null when the default pose does not draw the drawable or
 *   the deformer, so there is no place to read.
 */
internal fun vertexGroupRestsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray? {
	val world = captureDrawableWorld(model, emptyMap(), drawableId)?.world ?: return null
	val deformerSpace = parentSpaceAt(model, deformerId) ?: return null

	return worldPointsIntoParent(deformerSpace, world)
}

/**
 * Gives the active mesh's selected vertices the session's Assign weight in the mesh's active group (Assign).
 *
 * @param String? areaId The area the operation strip shows in, or null.
 */
internal fun EditorSession.assignSelectedToVertexGroup(areaId: String?) {
	val target = vertexGroupTarget() ?: return
	val vertices = selectedVerticesOf(target.drawableId)
	val current = model.value
	val deformerId = (target.group as? VertexGroupRef.OfDeformer)?.deformerId
	val joinRests = deformerId?.let { groupDeformerId -> vertexGroupRestsOf(current, target.drawableId, groupDeformerId) }

	if (deformerId != null && joinRests == null) {
		val members = current.drawables.firstOrNull { drawable -> drawable.id == target.drawableId }?.skin?.influenceOf(deformerId)?.vertices

		if (vertices.any { vertexIndex -> members?.contains(vertexIndex) != true }) {
			emitNotice("notice.weights.groupNotDrawn", NoticePlacement.NearCursor, listOf(current.deformerById[deformerId]?.name ?: deformerId.raw))
		}
	}

	assignVertexWeights(target.drawableId, target.group, vertices, vertexGroupWeight.value, joinRests, areaId)
}