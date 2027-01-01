package org.umamo.ui.transform

import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.VertexGroupRef
import org.umamo.edit.WeightTool
import org.umamo.edit.operationKind
import org.umamo.edit.weight.SkinShareRule
import org.umamo.edit.weight.WeightSubset
import org.umamo.edit.weight.WeightTarget
import org.umamo.edit.weight.WeightVertex
import org.umamo.edit.weight.activeWeightVertex
import org.umamo.edit.weight.assignVertexWeights
import org.umamo.edit.weight.copyVertexWeight
import org.umamo.edit.weight.copyVertexWeights
import org.umamo.edit.weight.hasRestFor
import org.umamo.edit.weight.limitTotalWeights
import org.umamo.edit.weight.otherSelectedVerticesOf
import org.umamo.edit.weight.runWeightTool
import org.umamo.edit.weight.selectedVerticesOf
import org.umamo.edit.weight.vertexGroupTarget
import org.umamo.edit.weight.weightSubsetOf
import org.umamo.edit.weight.weightTargets
import org.umamo.edit.weight.weightToolOf
import org.umamo.edit.weight.weightsAt
import org.umamo.interop.skinning.fitVerticesToCubism
import org.umamo.render.eval.ParentSpaceMapping
import org.umamo.render.eval.parentSpaceAt
import org.umamo.render.eval.placeGluedMidpointsAtRest
import org.umamo.render.eval.placeMidpointsAtRest
import org.umamo.render.pointsHeld
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableGeometry
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.modifier.RestPose

/*
 * Where a vertex rests when it joins a vertex group.
 *
 * A joining vertex takes its current default-pose position mapped back into the deformer's space so joining moves
 * nothing at rest.  That inverse lives here because it needs the evaluator; :edit receives plain arrays.  Merges and
 * cuts across a group boundary use the same rests for newly created vertices.
 */

/**
 * Share rule matching export constraints, where each triangle's three corners need a deformer in common.
 */
internal val exportedTriangles =
	SkinShareRule { mesh, shareWeights, vertices, limit, carriesWeight -> shareWeights.fitVerticesToCubism(mesh.indices, vertices, limit, carriesWeight) }

/**
 * Rest positions for every vertex of [drawableId] in [deformerId]'s space at the default pose.
 *
 * @param PuppetModel model      The model.
 * @param DrawableId  drawableId The drawable.
 * @param DeformerId  deformerId The group's deformer.
 * @return FloatArray? Interleaved x, y rests (NaN where unreachable), or null if the drawable or deformer is not drawn.
 */
internal fun vertexGroupRestsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray? {
	val world = captureDrawableWorld(model, emptyMap(), drawableId)?.world ?: return null

	return restsUnder(model, deformerId, world)
}

/** What applying a puppet's modifiers has to know of its default pose, from the evaluator. */
internal object EvaluatedRestPose : RestPose {
	override fun restsOf(model: PuppetModel, drawableId: DrawableId, deformerId: DeformerId): FloatArray? = vertexGroupRestsOf(model, drawableId, deformerId)

	override fun placeMidpoints(model: PuppetModel, drawableId: DrawableId, split: DrawableGeometry, midpointEnds: IntArray): DrawableGeometry =
		placeMidpointsAtRest(model, drawableId, split, midpointEnds)

	override fun placeGluedMidpoints(model: PuppetModel, midpointEnds: Map<DrawableId, IntArray>): Map<DrawableId, DrawableGeometry> = placeGluedMidpointsAtRest(model, midpointEnds)
}

/**
 * World places at the default pose, read back through a deformer's chain into its space.
 *
 * @param PuppetModel model      The model.
 * @param DeformerId  deformerId The deformer.
 * @param FloatArray  world      The places, interleaved x, z.
 * @return FloatArray? The places in the deformer's space, x then y, NaN for a place it cannot reach, or null when the
 *                     default pose does not draw it.
 */
private fun restsUnder(model: PuppetModel, deformerId: DeformerId, world: FloatArray): FloatArray? = parentSpaceAt(model, deformerId)?.let { deformerSpace -> restsIn(deformerSpace, world) }

/**
 * World places at the default pose, read back into a deformer's space.
 *
 * @param ParentSpaceMapping deformerSpace The space of the deformer at the default pose.
 * @param FloatArray         world         The places, interleaved x, z.
 * @return FloatArray The places in the deformer's space, x then y, NaN for a place it cannot reach.
 */
internal fun restsIn(deformerSpace: ParentSpaceMapping, world: FloatArray): FloatArray {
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
 * Subset of [vertices] not yet in [deformerId]'s group.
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
 * Emits a notice when [joining] cannot enter [deformerId]'s group (not drawn at rest, or out of reach).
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
 * Lazily computes rests for the active mesh in any group, capturing the current model and mesh so later reruns
 * read the original state.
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
 * Rest positions for [vertices] joining [deformerId]'s group, emitting a notice if any cannot join.
 *
 * @param DrawableId drawableId The drawable.
 * @param DeformerId deformerId The group's deformer.
 * @param IntArray   vertices   The vertices the group is to hold.
 * @return FloatArray? One rest per mesh vertex, x then y, as [vertexGroupRestsOf] has it, or null when every one of
 *                     [vertices] is in the group already or none can join it.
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
 * Lazily computes and caches rests in any group of any drawable against the current model, so later reruns read the
 * original state.
 *
 * @return Function The rests by drawable and by the group's deformer, null for a group no vertex can join.
 */
private fun EditorSession.restsOfAnyGroup(): (DrawableId, DeformerId) -> FloatArray? {
	val current = model.value
	val worldByDrawable = HashMap<DrawableId, FloatArray?>()
	val restsByGroup = HashMap<Pair<DrawableId, DeformerId>, FloatArray?>()

	return { drawableId, deformerId ->
		val group = drawableId to deformerId

		if (group !in restsByGroup) {
			if (drawableId !in worldByDrawable) {
				worldByDrawable[drawableId] = captureDrawableWorld(current, emptyMap(), drawableId)?.world
			}

			restsByGroup[group] = worldByDrawable[drawableId]?.let { world -> restsUnder(current, deformerId, world) }
		}

		restsByGroup[group]
	}
}

/**
 * [restsOfAnyGroup], reporting each group that some of the targets' vertices cannot join, once.
 *
 * @param List<WeightTarget> targets The drawables the tool acts on and their vertices.
 * @return Function The rests by drawable and by the group's deformer, null for a group no vertex can join.
 */
private fun EditorSession.joinRestsOfAnyGroup(targets: List<WeightTarget>): (DrawableId, DeformerId) -> FloatArray? {
	val current = model.value
	val verticesByDrawable = targets.associate { target -> target.drawableId to target.vertices }
	val restsOf = restsOfAnyGroup()
	val reported = HashSet<Pair<DrawableId, DeformerId>>()

	return { drawableId, deformerId ->
		val rests = restsOf(drawableId, deformerId)

		if (reported.add(drawableId to deformerId)) {
			reportVerticesThatCannotJoin(current, deformerId, rests, verticesOutsideGroup(current, drawableId, deformerId, verticesByDrawable[drawableId] ?: IntArray(0)))
		}

		rests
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
 * Limits selected vertices to the configured deformer count and export triangle rule ([exportedTriangles]).
 * Unreachable groups are silently skipped so vertices keep weight among remaining groups.
 *
 * @param String? areaId The area the operation strip shows in, or null.
 */
internal fun EditorSession.limitTotalOnSelection(areaId: String?) {
	limitTotalWeights(weightTargets(), areaId = areaId, rule = exportedTriangles, joinRestsOf = restsOfAnyGroup())
}

/**
 * Gives the active mesh's selected vertices the session's Assign weight in the active group.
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