package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.edit.operationKind
import org.umamo.edit.weight.WeightSubset
import org.umamo.edit.weight.WeightTarget
import org.umamo.edit.weight.WeightVertex
import org.umamo.edit.weight.activeWeightVertex
import org.umamo.edit.weight.assignVertexWeights
import org.umamo.edit.weight.copyVertexWeight
import org.umamo.edit.weight.copyVertexWeights
import org.umamo.edit.weight.hasRestFor
import org.umamo.edit.weight.otherSelectedVerticesOf
import org.umamo.edit.weight.runWeightTool
import org.umamo.edit.weight.selectedVerticesOf
import org.umamo.edit.weight.vertexGroupTarget
import org.umamo.edit.weight.weightSubsetOf
import org.umamo.edit.weight.weightTargets
import org.umamo.edit.weight.weightToolOf
import org.umamo.edit.weight.weightsAt
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.pointsHeld
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/*
 * Where a vertex rests when it joins a vertex group.
 *
 * A group's deformer places each member from a rest position in the deformer's own space.  A vertex that joins takes
 * the place it is drawn at now, at the default pose, read back through the deformer: so joining moves nothing at rest,
 * and from there the vertex follows the deformer by its weight.  Reading a place back through a deformer takes the
 * evaluator, which is why this half of Assign, of copying a vertex's weights to others, and of the weight tools that
 * spread a group to more vertices, lives here and hands :edit plain numbers.  A merge or a cut across a group's edge
 * reads the same places: the vertex it makes is part of one that never rested in the group.
 */

/**
 * Where every vertex of a drawable would rest in a deformer's space, were it to join that deformer's group: the place
 * the default pose draws it, through the deformer's own chain.
 *
 * @param PuppetModel model      The model.
 * @param DrawableId  drawableId The drawable.
 * @param DeformerId  deformerId The group's deformer.
 * @return FloatArray? One rest per mesh vertex, x then y, NaN for a vertex the deformer cannot reach there, or null when
 *   the default pose does not draw the drawable or the deformer, so there is no place to read.
 */
internal fun vertexGroupRestsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray? {
	val world = captureDrawableWorld(model, emptyMap(), drawableId)?.world ?: return null

	return restsUnder(model, deformerId, world)
}

/**
 * World places at the default pose, read back through a deformer's chain into its space.
 *
 * @param PuppetModel model      The model.
 * @param DeformerId  deformerId The deformer.
 * @param FloatArray  world      The places, interleaved x, z.
 * @return FloatArray? The places in the deformer's space, x then y, NaN for a place it cannot reach, or null when the
 *   default pose does not draw it.
 */
private fun restsUnder(model: PuppetModel, deformerId: DeformerId, world: FloatArray): FloatArray? {
	val deformerSpace = parentSpaceAt(model, deformerId) ?: return null
	val rests = worldPointsIntoParent(deformerSpace, world)

	// A bone scaled to nothing, or a warp folded short of a vertex, has no place for it.  What the inverse hands back
	// there is a guess, and the vertex would jump to it.
	for ((vertexIndex, held) in deformerSpace.pointsHeld(rests, world).withIndex()) {
		if (!held) {
			rests[vertexIndex * 2] = Float.NaN
			rests[vertexIndex * 2 + 1] = Float.NaN
		}
	}

	return rests
}

/**
 * Those of a drawable's [vertices] that are not in a deformer's group.
 *
 * @param PuppetModel model      The model.
 * @param DrawableId  drawableId The drawable.
 * @param DeformerId  deformerId The group's deformer.
 * @param IntArray    vertices   The vertices.
 * @return List<Int> The ones that would have to join.
 */
private fun verticesOutsideGroup(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId, vertices: IntArray): List<Int> {
	val members = model.drawables.firstOrNull { drawable -> drawable.id == drawableId }?.skin?.influenceOf(deformerId)?.vertices?.toHashSet().orEmpty()

	return vertices.filter { vertexIndex -> vertexIndex !in members }
}

/**
 * Tells the rigger when vertices cannot join a group, and which way: the default pose does not draw its deformer, so
 * none can, or the deformer does not reach where some of them are drawn.  Says nothing when all of them can.
 *
 * @param PuppetModel model      The model the deformer is in.
 * @param DeformerId  deformerId The group's deformer, which the notice names.
 * @param FloatArray? rests      One rest per mesh vertex under the deformer, as [vertexGroupRestsOf] has it.
 * @param List<Int>   joining    The vertices that are to join.
 */
private fun EditorSession.reportVerticesThatCannotJoin(model: PuppetModel, deformerId: DeformerId, rests: FloatArray?, joining: List<Int>) {
	val messageKey =
		when {
			rests == null -> "notice.weights.groupNotDrawn"
			joining.any { vertexIndex -> !rests.hasRestFor(vertexIndex, rests.size / 2) } -> "notice.weights.groupOutOfReach"
			else -> return
		}

	emitNotice(messageKey, NoticePlacement.NearCursor, listOf(model.deformerById[deformerId]?.name ?: deformerId.raw))
}

/**
 * Where the active mesh's vertices would rest in any group, as [vertexGroupRestsOf] has it: what a merge or a cut
 * needs to make a vertex from one in the group and one that is not.  The mesh and the model are the ones at the call,
 * so a rerun that asks later still reads the mesh as it was; nothing is measured until a group is asked for.
 *
 * @return Function The rests by the group's deformer, null for one that cannot be measured.
 */
internal fun EditorSession.activeMeshGroupRests(): (DeformerId) -> FloatArray? {
	val current = model.value
	val drawableId = meshSelection.value.activeDrawableId ?: return { null }
	val world by lazy(LazyThreadSafetyMode.NONE) { captureDrawableWorld(current, emptyMap(), drawableId)?.world }

	return { deformerId -> world?.let { places -> restsUnder(current, deformerId, places) } }
}

/**
 * Where a drawable's vertices would rest in a group they are being put in, where some of [vertices] have yet to join
 * it.  A notice names a group that cannot take them all ([reportVerticesThatCannotJoin]).
 *
 * @param DrawableId drawableId The drawable.
 * @param DeformerId deformerId The group's deformer.
 * @param IntArray   vertices   The vertices the group is to hold.
 * @return FloatArray? One rest per mesh vertex, x then y, as [vertexGroupRestsOf] has it, or null when every one of
 *   [vertices] is in the group already or none can join it.
 */
private fun EditorSession.joinRestsOrNotice(drawableId: DrawableId, deformerId: DeformerId, vertices: IntArray): FloatArray? {
	val current = model.value
	val joining = verticesOutsideGroup(current, drawableId, deformerId, vertices)

	if (joining.isEmpty()) {
		return null
	}

	val rests = vertexGroupRestsOf(current, drawableId, deformerId)
	reportVerticesThatCannotJoin(current, deformerId, rests, joining)

	return rests
}

/**
 * Where the vertices of any drawable would rest in any group, as [vertexGroupRestsOf] has it: what a weight tool needs
 * to put more vertices in the groups it works on.  The model is the one at the call, so a changed strip row reads the
 * drawables as they were; each drawable's places and each group's rests are measured once, when first asked for.  A
 * notice names a group that cannot take every vertex the tool acts on, that once ([reportVerticesThatCannotJoin]).
 *
 * @param List<WeightTarget> targets The drawables the tool acts on and their vertices.
 * @return Function The rests by drawable and by the group's deformer, null for a group no vertex can join.
 */
private fun EditorSession.joinRestsOfAnyGroup(targets: List<WeightTarget>): (DrawableId, DeformerId) -> FloatArray? {
	val current = model.value
	val verticesByDrawable = targets.associate { target -> target.drawableId to target.vertices }
	val worldByDrawable = HashMap<DrawableId, FloatArray?>()
	val restsByGroup = HashMap<Pair<DrawableId, DeformerId>, FloatArray?>()

	return { drawableId, deformerId ->
		val group = drawableId to deformerId

		if (group !in restsByGroup) {
			if (drawableId !in worldByDrawable) {
				worldByDrawable[drawableId] = captureDrawableWorld(current, emptyMap(), drawableId)?.world
			}

			val rests = worldByDrawable[drawableId]?.let { world -> restsUnder(current, deformerId, world) }
			restsByGroup[group] = rests
			reportVerticesThatCannotJoin(current, deformerId, rests, verticesOutsideGroup(current, drawableId, deformerId, verticesByDrawable[drawableId] ?: IntArray(0)))
		}

		restsByGroup[group]
	}
}

/**
 * Runs a weight tool over each skinned drawable the session's selection is on, as [weightTargets] has it, with the
 * settings and the groups the rigger last ran it with.
 *
 * @param WeightTool tool   The tool, with what each setting is before the rigger sets it.
 * @param String?    areaId The area the operation strip shows in, or null.
 */
internal fun EditorSession.runWeightToolOnSelection(tool: WeightTool, areaId: String?) {
	val rows = adjustedRows(tool.operationKind)
	val targets = weightTargets()

	runWeightTool(targets, weightToolOf(rows, tool), weightSubsetOf(rows, WeightSubset.ActiveGroup), areaId, joinRestsOfAnyGroup(targets))
}

/**
 * Gives the active mesh's selected vertices the session's Assign weight in the mesh's active group (Assign).
 *
 * @param String? areaId The area the operation strip shows in, or null.
 */
internal fun EditorSession.assignSelectedToVertexGroup(areaId: String?) {
	val target = vertexGroupTarget() ?: return
	val vertices = selectedVerticesOf(target.drawableId)
	val joinRests = (target.group as? VertexGroupRef.OfDeformer)?.let { group -> joinRestsOrNotice(target.drawableId, group.deformerId, vertices) }

	assignVertexWeights(target.drawableId, target.group, vertices, vertexGroupWeight.value, joinRests, areaId)
}

/**
 * Gives the other selected vertices of a vertex's drawable the weight it has in one group.
 *
 * @param WeightVertex vertex     The vertex the weight is read from.
 * @param DeformerId   deformerId The group's deformer.
 */
internal fun EditorSession.copyVertexWeightToSelected(vertex: WeightVertex, deformerId: DeformerId) {
	val others = otherSelectedVerticesOf(vertex)

	copyVertexWeight(vertex, deformerId, others, joinRestsOrNotice(vertex.drawableId, deformerId, others))
}

/**
 * Gives the other selected vertices of the active vertex's drawable all of its weights.
 */
internal fun EditorSession.copyActiveVertexWeightsToSelected() {
	val vertex = activeWeightVertex() ?: return
	val others = otherSelectedVerticesOf(vertex)
	val held = model.value.drawables.firstOrNull { drawable -> drawable.id == vertex.drawableId }?.skin?.weightsAt(vertex.vertexIndex).orEmpty()
	val joinRests =
		buildMap {
			for ((deformerId, _) in held) {
				joinRestsOrNotice(vertex.drawableId, deformerId, others)?.let { rests -> put(deformerId, rests) }
			}
		}

	copyVertexWeights(vertex, others, joinRests)
}