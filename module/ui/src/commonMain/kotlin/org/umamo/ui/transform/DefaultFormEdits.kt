package org.umamo.ui.transform

import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionTarget
import org.umamo.edit.change.MeshChange
import org.umamo.edit.editTopologyOf
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.commitDefaultForms
import org.umamo.edit.mesh.commitMeshPositions
import org.umamo.edit.mesh.isSameShape
import org.umamo.edit.selectsObjects
import org.umamo.render.eval.WarpLattice
import org.umamo.render.eval.drawableLocalPosed
import org.umamo.runtime.eval.gridLatticeAt
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.runtime.model.depthAt
import org.umamo.runtime.model.latticeDepthOf
import org.umamo.runtime.model.meshOf
import org.umamo.runtime.model.valuesFor

/*
 * Set as Default, Reset to Default, and Reset to UV Shape.  Setting reads the shape each mesh or lattice shows at the
 * pose, and resetting puts the selected points back, landing as any other edit of the mode does: on the rest shape in
 * Edit mode, and as a pending lattice in Pose mode.  Lives in :ui because all three read shapes through :render's
 * evaluator.
 */

/** How far two depths may be apart, in world px, and still be one: what blending a lattice's keys rounds by. */
private const val SAME_DEPTH_TOLERANCE = 1e-3f

/**
 * Makes the shape shown the default form of each mesh and lattice being edited, or in Object mode of each selected
 * drawable and warp, as one undo step.  Nothing on screen moves, so a near-cursor notice says what was set, or why
 * nothing was.  It does nothing while a modal operator is running.
 */
internal fun EditorSession.setShownFormsAsDefault() {
	if (activeOperator != null) {
		return
	}

	val current = model.value
	val stage = elementEditStage()
	val (drawableIds, warpIds) = defaultFormTargets()
	val positionsByDrawable = LinkedHashMap<DrawableId, FloatArray>()
	val latticeByWarp = LinkedHashMap<DeformerId, WarpLatticeForm>()

	for (drawableId in drawableIds) {
		shownBaseOf(current, drawableId, stage)?.let { positions -> positionsByDrawable[drawableId] = positions }
	}

	for (warpId in warpIds) {
		shownLatticeOf(current, warpId, stage)?.let { lattice -> latticeByWarp[warpId] = lattice }
	}

	val count = positionsByDrawable.size + latticeByWarp.size

	when {
		count == 0 -> emitNotice("notice.defaultForm.nothingToSet", NoticePlacement.NearCursor)
		commitDefaultForms(positionsByDrawable, latticeByWarp) -> emitNotice("notice.defaultForm.set", NoticePlacement.NearCursor, listOf(count.toString()))
		else -> emitNotice("notice.defaultForm.alreadySet", NoticePlacement.NearCursor)
	}
}

/**
 * The meshes and warps a Set as Default gives a default form: those open for editing, or in Object mode the selected
 * ones.
 *
 * @return Pair<List<DrawableId>, List<DeformerId>> The drawables, then the deformers, of which only warps have a form
 *                                                  to give.
 */
private fun EditorSession.defaultFormTargets(): Pair<List<DrawableId>, List<DeformerId>> {
	if (mode.value != EditorMode.Object) {
		return meshSelection.value.drawableIds to meshSelection.value.deformerIds
	}

	val targets = selection.value.targets

	return targets.filterIsInstance<SelectionTarget.Drawable>().map { target -> target.id } to targets.filterIsInstance<SelectionTarget.Deformer>().map { target -> target.id }
}

/**
 * The base that would rest a mesh in the shape its keys give it at [stage]'s pose: its own base, moved as far as the
 * keys move it from the default pose.
 *
 * @param PuppetModel      model      The model.
 * @param DrawableId       drawableId The drawable.
 * @param ElementEditStage stage      The pose shown.
 * @return FloatArray? The base, the mesh's own array where the keys move nothing, or null for a drawable with no mesh or
 *                     one its keys hide at the pose.
 */
private fun shownBaseOf(model: PuppetModel, drawableId: DrawableId, stage: ElementEditStage): FloatArray? {
	val base = model.meshOf(drawableId)?.localPositions ?: return null
	val shown = drawableLocalPosed(model, stage.pose, drawableId) ?: return null
	val atRest = drawableLocalPosed(model, emptyMap(), drawableId) ?: base

	return if (shown.contentEquals(atRest)) base else FloatArray(base.size) { componentIndex -> base[componentIndex] + (shown[componentIndex] - atRest[componentIndex]) }
}

/**
 * The lattice a warp shows at [stage]'s pose, before its blend shapes: the one held pending there, or its keys' own.
 *
 * @param PuppetModel      model  The model.
 * @param DeformerId       warpId The warp.
 * @param ElementEditStage stage  The pose shown.
 * @return WarpLatticeForm? The lattice, or null for a deformer that is no warp or one its keys hide at the pose.
 */
private fun shownLatticeOf(model: PuppetModel, warpId: DeformerId, stage: ElementEditStage): WarpLatticeForm? {
	val warp = model.deformerById[warpId] as? Deformer.Warp ?: return null

	return stage.formOverrides.lattices[warpId] ?: warp.gridLatticeAt(model.poseValueLookup(stage.pose))
}

/**
 * Puts the selected vertices or lattice points back at their default form as one undo step.  In Edit mode the rest
 * shape changes, with a lattice's children kept in place; in Pose mode the lattice is held pending until it is keyed.
 * A near-cursor notice answers when nothing is selected or every selected point is there already.  It does nothing
 * outside those modes, over bones, or while a modal operator is running.
 */
internal fun EditorSession.resetSelectedToDefaultForm() {
	if (selectsObjects || meshSelection.value.editsBones || activeOperator != null) {
		return
	}

	val stage = elementEditStage()
	val covered = coveredToReset(stage) ?: return
	val meshesLanded = resetMeshes(covered, ElementEditKind.ResetToDefault) { geometry, indices -> geometry.backAtDefault(indices) }

	// A session edits one kind of owner, so at most one of these lands.
	if (!meshesLanded && !resetLattices(covered, stage)) {
		emitNotice("notice.defaultForm.alreadyReset", NoticePlacement.NearCursor)
	}
}

/**
 * Puts the selected vertices back in the shape of their UVs as one undo step, the layout of each connected piece placed
 * where it fits its default form best ([DrawableWorldGeometry.uvShapeWorld]).  A near-cursor notice answers when nothing is selected or
 * every selected vertex is there already, and counts the meshes whose UVs have no shape.  It does nothing outside Edit
 * mode, over anything but meshes, or while a modal operator is running.
 */
internal fun EditorSession.resetSelectedToUvShape() {
	if (mode.value != EditorMode.Edit || !meshSelection.value.editsMeshes || activeOperator != null) {
		return
	}

	val current = model.value
	val covered = coveredToReset(elementEditStage()) ?: return
	var shapelessCount = 0
	val landed =
		resetMeshes(covered, ElementEditKind.ResetToUvShape) { geometry, indices ->
			val uvShape = current.meshOf(geometry.drawableId)?.let { mesh -> geometry.uvShapeWorld(mesh) }

			if (uvShape == null) {
				shapelessCount++
			}

			uvShape?.let { shape -> geometry.backAtUvShape(shape, indices) }
		}

	when {
		shapelessCount > 0 -> emitNotice("notice.defaultForm.noUvShape", NoticePlacement.NearCursor, listOf(shapelessCount.toString()))
		!landed -> emitNotice("notice.defaultForm.alreadyUvShape", NoticePlacement.NearCursor)
	}
}

/**
 * The selected points a reset puts back, or a near-cursor notice that there are none.
 *
 * @param ElementEditStage stage Where to capture them.
 * @return List<CoveredVertices>? The covered points of each owner that has some, or null when there is nothing to reset.
 */
private fun EditorSession.coveredToReset(stage: ElementEditStage): List<CoveredVertices>? {
	val current = model.value
	val selection = meshSelection.value
	val geometries = captureDrawableWorlds(current, stage.pose, selection.drawableIds) + captureLatticeWorlds(current, selection.deformerIds, stage)
	val topologyByOwner = selection.owners.mapNotNull { owner -> current.editTopologyOf(owner)?.let { topology -> owner to topology } }.toMap()

	if (geometries.isEmpty()) {
		emitNotice("notice.edit.noEditableGeometry", NoticePlacement.NearCursor)

		return null
	}

	val covered = coveredVerticesOf(selection, geometries, topologyByOwner)

	if (covered.isEmpty()) {
		emitNotice("notice.defaultForm.nothingSelected", NoticePlacement.NearCursor)

		return null
	}

	return covered
}

/**
 * Commits the covered vertices of every mesh where [restOf] puts them back.
 *
 * @param List<CoveredVertices> covered The covered vertices.
 * @param ElementEditKind       kind    Which reset this is, for the history.
 * @param Function              restOf  A mesh's new rest arrays for its covered vertices, or null to leave the mesh alone.
 * @return Boolean True when a step was recorded.
 */
private fun EditorSession.resetMeshes(
	covered: List<CoveredVertices>,
	kind: ElementEditKind,
	restOf: (DrawableWorldGeometry, Set<Int>) -> MeshRestPositions?,
): Boolean {
	val restByDrawable = LinkedHashMap<DrawableId, MeshRestPositions>()
	val movedByDrawable = LinkedHashMap<DrawableId, List<Int>>()

	for (owner in covered) {
		val geometry = owner.geometry as? DrawableWorldGeometry ?: continue
		val rest = restOf(geometry, owner.indices) ?: continue
		restByDrawable[geometry.drawableId] = rest
		movedByDrawable[geometry.drawableId] = owner.indices.toList()
	}

	if (restByDrawable.isEmpty()) {
		return false
	}

	commitMeshPositions(MeshChange.TransformVertices(movedByDrawable, kind), restByDrawable)

	return true
}

/**
 * Commits the covered points of every lattice back at their default form, landing where [stage] lands a lattice.
 *
 * @param List<CoveredVertices> covered The covered points.
 * @param ElementEditStage      stage   Where they were captured.
 * @return Boolean True when a step was recorded.
 */
private fun EditorSession.resetLattices(covered: List<CoveredVertices>, stage: ElementEditStage): Boolean {
	val current = model.value
	val landing =
		when (stage) {
			ElementEditStage.Rest -> {
				val pointsByWarp = covered.mapNotNull { owner -> (owner.geometry as? LatticeWorldGeometry)?.let { geometry -> geometry.deformerId to owner.indices } }.toMap()
				LatticeLanding.Reshape(pointsByWarp.keys.toList(), latticeResetOf(current, pointsByWarp))
			}

			is ElementEditStage.Posed -> {
				LatticeLanding.Posed(latticesBackAtDefault(current, covered))
			}
		}

	return commitLatticeLanding(landing, ElementEditKind.ResetToDefault)
}

/**
 * The lattices shown with their covered points at their default form, as Pose mode holds them pending.  The default
 * form is stored in the space the pending one is held in, so nothing is inverted and no float changes.
 *
 * @param PuppetModel           model   The model.
 * @param List<CoveredVertices> covered The covered points, as captured at the pose.
 * @return Map<DeformerId, WarpLatticeForm> The lattice of each warp that has a covered point away from its default form.
 */
internal fun latticesBackAtDefault(model: PuppetModel, covered: List<CoveredVertices>): Map<DeformerId, WarpLatticeForm> =
	covered.mapNotNull { owner ->
		val geometry = owner.geometry as? LatticeWorldGeometry ?: return@mapNotNull null
		val warp = model.deformerById[geometry.deformerId] as? Deformer.Warp

		warp?.latticeBackAtDefault(geometry.lattice, owner.indices)?.let { form -> geometry.deformerId to form }
	}.toMap()

/**
 * Reshapes the lattices of [pointsByWarp] at rest so those points lie at their default form, every keyed motion and
 * every child staying as it was.
 *
 * @param PuppetModel               model        The model.
 * @param Map<DeformerId, Set<Int>> pointsByWarp The points to put back, by warp.
 * @return LatticeReshape The reshaped model and the children it could not keep in place.
 */
private fun latticeResetOf(model: PuppetModel, pointsByWarp: Map<DeformerId, Set<Int>>): LatticeReshape =
	latticesShifted(model, pointsByWarp.keys) { warp, lattice ->
		warp.latticeBackAtDefault(lattice, pointsByWarp.getValue(warp.id))?.let { target ->
			LatticeShift(
				FloatArray(target.controlPoints.size) { componentIndex -> target.controlPoints[componentIndex] - lattice.gridLocal[componentIndex] },
				latticeDepthOf(FloatArray(target.controlPoints.size / 2) { pointIndex -> target.depth.depthAt(pointIndex) - lattice.gridDepth.depthAt(pointIndex) }),
			)
		}
	}

/**
 * The lattice this warp shows, before its blend shapes, with [points] at their default form, their depths included.
 *
 * @param WarpLattice lattice The lattice shown.
 * @param Set<Int>    points  The points to put back.
 * @return WarpLatticeForm? The lattice in the warp's parent's space, or null when every one of [points] is there already or
 *                          the warp has no default form.
 */
private fun Deformer.Warp.latticeBackAtDefault(lattice: WarpLattice, points: Set<Int>): WarpLatticeForm? {
	val default = defaultLattice?.takeIf { form -> form.controlPoints.size == lattice.gridLocal.size } ?: return null
	val controlPoints = lattice.gridLocal.copyOf()
	val shownDepths = lattice.gridDepth.valuesFor(controlPoints.size / 2)
	val depths = shownDepths.copyOf()

	for (pointIndex in points) {
		default.controlPoints.copyInto(controlPoints, pointIndex * 2, pointIndex * 2, pointIndex * 2 + 2)
		depths[pointIndex] = default.depth.depthAt(pointIndex)
	}

	if (isSameShape(controlPoints, lattice.gridLocal) && isSameShape(depths, shownDepths, SAME_DEPTH_TOLERANCE)) {
		return null
	}

	return WarpLatticeForm(controlPoints, latticeDepthOf(depths))
}