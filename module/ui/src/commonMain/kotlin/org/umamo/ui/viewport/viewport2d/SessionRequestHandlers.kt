package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.ElementEditKind
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.MeshTopology
import org.umamo.edit.NoticePlacement
import org.umamo.edit.SelectionTarget
import org.umamo.edit.SnapKind
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.change.MeshChange
import org.umamo.edit.eligibleTransformTargets
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.MeshTopologyOps
import org.umamo.edit.mesh.commitMeshTopology
import org.umamo.edit.mesh.commitObjectTransform
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.posedBoneTargets
import org.umamo.edit.selectedBonesDrawnAt
import org.umamo.edit.structure.selectableOf
import org.umamo.edit.switchEditOwner
import org.umamo.edit.switchOwnerTo
import org.umamo.edit.transform.MeshTransforms
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.isPoseNeutral
import org.umamo.edit.transform.snapToWorldGrid
import org.umamo.edit.transformableTargets
import org.umamo.render.ViewportCamera
import org.umamo.render.eval.BonePose
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.eval.warpDrawnAt
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.deformerChain
import org.umamo.runtime.model.translationAffine
import org.umamo.ui.transform.BoneMove
import org.umamo.ui.transform.BoneWorldGeometry
import org.umamo.ui.transform.DrawableWorldGeometry
import org.umamo.ui.transform.ElementEditStage
import org.umamo.ui.transform.LatticeWorldGeometry
import org.umamo.ui.transform.MeshJobOutcome
import org.umamo.ui.transform.activeBoneHead
import org.umamo.ui.transform.activeObjectCentroid
import org.umamo.ui.transform.captureBonePoses
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.captureLatticeWorlds
import org.umamo.ui.transform.commitDrive
import org.umamo.ui.transform.coveredMedian
import org.umamo.ui.transform.coveredVerticesOf
import org.umamo.ui.transform.elementEditStage
import org.umamo.ui.transform.foldDrive
import org.umamo.ui.transform.outcomeOf
import org.umamo.ui.transform.withBonesTransformed
import org.umamo.ui.transform.withWarpsTransformed
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.asObjectPickCandidates
import org.umamo.ui.viewport.gizmo.activeElementMedian
import org.umamo.ui.viewport.gizmo.selectableDeformerTargets
import org.umamo.ui.viewport.gizmo.worldToScreen

/*
 * The bodies of the session-request handlers the 2D viewport's gizmo overlays collect: keymap commands
 * that carry no pointer (Alt+Q switch-owner, Rip, the Shift+S snaps) land on the session's request
 * flows, and only the overlay knows the pointer position and the projected geometry to execute them
 * against.  Each overlay keeps a thin, area-gated collector (the Edit overlay's is EditGizmoRequests.kt);
 * the work lives here as plain functions, testable without Compose.  Select Linked serves both surfaces
 * and sits with the shared selection input (gizmo/GizmoSelectionInput.kt); the UV editor's snap is in
 * uv/UvSessionRequestHandlers.kt.
 */

/**
 * Alt+Q: switch the session to the owner under the pointer.  In Edit mode that is the drawable whose art is there,
 * and in Pose mode the deformer to pose, a warp's lattice or a bone: one candidate switches directly, and a stack
 * opens the overlap-picker popup (the same picker Object mode's Alt-click uses), so the rigger chooses by name and
 * thumbnail instead of blind-cycling.
 *
 * @param EditorSession         session          The session owning the mesh selection.
 * @param PuppetViewportService service          The render service (the GPU pick).
 * @param String                areaId           The requesting overlay's area (the pick target).
 * @param Offset                pointer          The pointer in area-local pixels.
 * @param Function              onOverlapRequest Opens the overlap-picker popup for 2+ stacked candidates.
 */
internal fun handleSwitchEditOwnerRequest(
	session: EditorSession,
	service: PuppetViewportService,
	areaId: String,
	pointer: Offset,
	onOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
) {
	val model = session.model.value

	if (session.mode.value == EditorMode.Pose) {
		// Best first, the one a lone Alt+Q takes, so the picker's default row is the same deformer.  The warps being
		// posed draw as the session's cage, so the lattices here are the others.
		val deformers = selectableDeformerTargets(deformersUnder(service, areaId, pointer), model)

		when {
			deformers.size >= 2 -> onOverlapRequest(pointer, deformers.map { target -> ObjectPickCandidate(target) })
			deformers.size == 1 -> session.switchOwnerTo(deformers.single())
			else -> poseWarpMovingArtUnder(session, service, areaId, pointer)?.let { warpId -> session.switchEditOwner(ElementOwner.Deformer(warpId)) }
		}

		return
	}

	val candidates =
		service.pickAllAt(areaId, pointer.x, pointer.y)
			.filter { candidate ->
				model.drawables.any { drawable -> drawable.id == candidate.id && drawable.mesh != null } &&
					model.selectableOf(SelectionTarget.Drawable(candidate.id))
			}

	when {
		candidates.isEmpty() -> return

		// The only thing under the cursor is the mesh already being edited: switching to it
		// would wipe the element selection for nothing.
		candidates.size == 1 && candidates.single().id == session.meshSelection.value.activeDrawableId -> return

		candidates.size == 1 -> session.switchEditOwner(ElementOwner.Drawable(candidates.single().id))

		else -> onOverlapRequest(pointer, candidates.asObjectPickCandidates())
	}
}

/**
 * The warp Alt+Q poses at [pointer] in Pose mode when no drawn deformer is under it: the nearest warp up the
 * deformer chain of the front-most art there that the pose draws - so pointing at art poses the lattice that moves
 * it.
 *
 * @param EditorSession         session The session.
 * @param PuppetViewportService service The render service (the art pick).
 * @param String                areaId  The requesting area.
 * @param Offset                pointer The pointer in area-local pixels.
 * @return DeformerId? The warp, or null when there is none.
 */
private fun poseWarpMovingArtUnder(
	session: EditorSession,
	service: PuppetViewportService,
	areaId: String,
	pointer: Offset,
): DeformerId? {
	val model = session.model.value
	val drawableId = service.pickAt(areaId, pointer.x, pointer.y) ?: return null
	val parentId = model.drawables.firstOrNull { drawable -> drawable.id == drawableId }?.parentDeformerId ?: return null
	// The same rule the session accepts a Pose-mode owner by, so the warp chosen here is one it opens on.
	val valueOf = model.poseValueLookup(session.pose.value)

	return model.deformerChain(parentId).firstOrNull { deformer -> deformer is Deformer.Warp && model.warpDrawnAt(deformer.id, valueOf) }?.id
}

/**
 * Rip (Blender's V): duplicate the covered vertices and re-point the triangles on the pointer's side
 * at the copies, then auto-grab so they pull away under the pointer.  The side rule: a triangle
 * follows the copies when its screen centroid sits nearer the pointer than the covered median does.
 *
 * @param EditorSession          session    The session owning the mesh selection and topology commits.
 * @param List<EditMeshGeometry> geometries The session meshes' live geometry.
 * @param String                 areaId     The collecting overlay's area id - the rip runs under this viewport's
 *   pointer, so its auto-grab latches with it as the initiating area.
 * @param Offset                 pointer    The pointer in area-local pixels.
 * @param ViewportCamera         camera     The area camera.
 * @param IntSize                size       The area size in pixels.
 */
internal fun handleRipRequest(
	session: EditorSession,
	geometries: List<EditMeshGeometry>,
	areaId: String,
	pointer: Offset,
	camera: ViewportCamera,
	size: IntSize,
) {
	val selection = session.meshSelection.value
	val ripDrawableId = selection.activeDrawableId ?: return
	val geometry = geometries.firstOrNull { candidate -> candidate.drawableId == ripDrawableId } ?: return
	val covered = MeshTopology.coveredVertexIndices(selection.elementsOf(ripDrawableId), geometry.topology)

	if (covered.isEmpty()) {
		return
	}

	var coveredSumX = 0f
	var coveredSumY = 0f

	for (vertexIndex in covered) {
		coveredSumX += geometry.worldPosed[vertexIndex * 2]
		coveredSumY += geometry.worldPosed[vertexIndex * 2 + 1]
	}

	val medianScreen = worldToScreen(coveredSumX / covered.size, coveredSumY / covered.size, camera, size)
	val medianDistance = (medianScreen - pointer).getDistance()
	val result =
		MeshTopologyOps.ripElements(geometry.mesh, covered) { triangleIndex ->
			val cornerA = geometry.mesh.indices[triangleIndex * 3]
			val cornerB = geometry.mesh.indices[triangleIndex * 3 + 1]
			val cornerC = geometry.mesh.indices[triangleIndex * 3 + 2]
			val centroidScreen =
				worldToScreen(
					(geometry.worldPosed[cornerA * 2] + geometry.worldPosed[cornerB * 2] + geometry.worldPosed[cornerC * 2]) / 3f,
					(geometry.worldPosed[cornerA * 2 + 1] + geometry.worldPosed[cornerB * 2 + 1] + geometry.worldPosed[cornerC * 2 + 1]) / 3f,
					camera,
					size,
				)
			(centroidScreen - pointer).getDistance() < medianDistance
		}

	if (result == null) {
		session.emitNotice("notice.rip.nothing", NoticePlacement.NearCursor)

		return
	}

	session.commitMeshTopology("change.mesh.rip", ripDrawableId, result)
	session.beginMeshOperator(MeshOperatorKind.Grab, areaId, suppressProportional = true)
}

/**
 * Executes the geometry-dependent Shift+S snaps for Edit and Pose mode over the covered world median, a selection
 * move landing as one undo step through the same pipeline as a finished Grab.  The grid snap rounds to the executing
 * area's own grid, the lines that area draws.
 *
 * @param EditorSession           session    The session owning the selection, cursor, and commits.
 * @param List<EditOwnerGeometry> geometries The session owners' live geometry.
 * @param ElementEditStage        stage      Where [geometries] were captured.
 * @param SnapKind                kind       The requested snap.
 * @param Float                   gridStep   The executing area's grid snap increment in world units.
 */
internal fun handleEditSnapRequest(
	session: EditorSession,
	geometries: List<EditOwnerGeometry>,
	stage: ElementEditStage,
	kind: SnapKind,
	gridStep: Float,
) {
	val selection = session.meshSelection.value
	// The covered set and median the sidebar's Vertex / Median panel reads too, so the two cannot disagree.
	val coveredByMesh =
		coveredVerticesOf(
			selection,
			geometries.map { geometry -> geometry.worldGeometry },
			geometries.associate { geometry -> geometry.owner to geometry.topology },
		)
	val median = coveredMedian(coveredByMesh) ?: return
	val medianX = median.worldX
	val medianY = median.worldZ
	// The active element's own median (its covered vertices), or null when nothing is active.
	val activeMedian = activeElementMedian(selection, geometries.map { geometry -> geometry.gizmo })
	val model = session.model.value
	val cursor = session.cursor2dOrWorldOrigin()

	when (kind) {
		SnapKind.CursorToSelected -> {
			session.setCursor2d(medianX, medianY)
		}

		SnapKind.CursorToActive -> {
			// With nothing active the cursor falls back to the whole selection's median.
			val target = activeMedian ?: (medianX to medianY)
			session.setCursor2d(target.first, target.second)
		}

		else -> {
			// Selection to Active with nothing active has no target: a silent no-op (Blender
			// parity), never an empty history step.
			if (kind == SnapKind.SelectionToActive && activeMedian == null) {
				return
			}

			val outcomes = ArrayList<MeshJobOutcome>(coveredByMesh.size)
			val movedIndicesByDrawable = LinkedHashMap<DrawableId, List<Int>>(coveredByMesh.size)
			val latticeMoved = LinkedHashMap<DeformerId, Set<Int>>()

			for (coveredMesh in coveredByMesh) {
				val geometry = coveredMesh.geometry
				val covered = coveredMesh.indices
				outcomes.add(geometry.outcomeOf(snappedElementsWorld(kind, geometry.world, covered, cursor.worldX to cursor.worldZ, medianX to medianY, activeMedian, model, gridStep), covered))

				when (geometry) {
					is DrawableWorldGeometry -> {
						movedIndicesByDrawable[geometry.drawableId] = covered.toList()
					}

					is LatticeWorldGeometry -> {
						latticeMoved[geometry.deformerId] = covered
					}

					// A bone's moved points are its outcome, and its landing reads nothing else.
					is BoneWorldGeometry -> {}
				}
			}

			// A snap relocates geometry without scaling or turning it, so it files under the move label; its lattices
			// land at the stage they were captured at and its bones at rest, as a finished Grab's do.
			session.commitDrive(foldDrive(model, outcomes, latticeMoved, stage), stage, ElementEditKind.Grab, movedIndicesByDrawable)
		}
	}
}

/**
 * One owner's world shape after an Edit or Pose-mode selection snap moves its covered vertices.
 *
 * @param SnapKind            kind         The requested selection snap.
 * @param FloatArray          world        The owner's world shape.
 * @param Set<Int>            covered      The vertices the snap moves.
 * @param Pair<Float, Float>  cursor       The 2D cursor, x and z.
 * @param Pair<Float, Float>  median       The whole selection's median, x and z.
 * @param Pair<Float, Float>? activeMedian The active element's median, or null with nothing active.
 * @param PuppetModel         model        The model, whose grid a grid snap rounds to.
 * @param Float               gridStep     The executing area's grid snap increment in world units.
 * @return FloatArray The snapped shape (the same array when nothing moves).
 */
private fun snappedElementsWorld(
	kind: SnapKind,
	world: FloatArray,
	covered: Set<Int>,
	cursor: Pair<Float, Float>,
	median: Pair<Float, Float>,
	activeMedian: Pair<Float, Float>?,
	model: PuppetModel,
	gridStep: Float,
): FloatArray =
	when (kind) {
		// Every covered vertex lands ON the cursor (Blender's pile-up semantics).
		SnapKind.SelectionToCursor -> {
			MeshTransforms.collapseVertices(world, covered, cursor.first, cursor.second)
		}

		// A rigid translate: the covered median lands on the cursor, offsets kept.
		SnapKind.SelectionToCursorOffset -> {
			MeshTransforms.translateVertices(world, covered, cursor.first - median.first, cursor.second - median.second)
		}

		// Each covered vertex rounds to its own nearest grid point (the finest subdivision).
		SnapKind.SelectionToGrid -> {
			world.copyOf().also { positions ->
				for (vertexIndex in covered) {
					val (snappedX, snappedZ) = model.snapToWorldGrid(positions[vertexIndex * 2], positions[vertexIndex * 2 + 1], gridStep)
					positions[vertexIndex * 2] = snappedX
					positions[vertexIndex * 2 + 1] = snappedZ
				}
			}
		}

		// Every covered vertex lands ON the active element's median - the same pile-up as Selection to Cursor, not a
		// rigid translate (Blender parity).
		SnapKind.SelectionToActive -> {
			activeMedian?.let { target -> MeshTransforms.collapseVertices(world, covered, target.first, target.second) } ?: world
		}

		// The cursor moves never reach here.
		SnapKind.CursorToSelected, SnapKind.CursorToActive -> {
			world
		}
	}

/**
 * Executes the geometry-dependent Shift+S snaps over whole objects.  In Object mode they run over the selected
 * drawables, warps, and bones, each read by its centroid and a bone by its head, and a selection move lands in the
 * document as one undo step.  While bones are posed they run over the posed bones instead, and a selection move is a
 * pose ([handleBonePoseSnapRequest]).  Which items a snap sends where, and in what order they land, is
 * [WholeObjectSnap]'s in both.  The grid snap rounds to the executing area's own grid, the lines that area draws.
 *
 * @param EditorSession session  The session owning the selection, cursor, and commits.
 * @param SnapKind      kind     The requested snap.
 * @param Float         gridStep The executing area's grid snap increment in world units.
 */
internal fun handleObjectSnapRequest(session: EditorSession, kind: SnapKind, gridStep: Float) {
	if (session.mode.value == EditorMode.Pose) {
		handleBonePoseSnapRequest(session, kind, gridStep)

		return
	}

	val model = session.model.value
	val pose = session.pose.value
	val every = transformableTargets(session.selection.value, model) ?: return
	// The items a Grab would move on their own, which are the ones Keep Offset sends.
	val unfollowing = eligibleTransformTargets(session.selection.value, model, MeshOperatorKind.Grab, session.pivotMode.value) ?: return
	// Each drawable's geometry, each warp's lattice, and each bone as the viewport draws it: at the pose, with the
	// pending forms in place, the drawables through the batched capture a transform freezes.  An item with a hidden
	// ancestor is dropped - the rest still snap.
	val stage = session.elementEditStage()
	val geometries = captureDrawableWorlds(model, pose, every.drawableIds, stage.formOverrides)
	val lattices = captureLatticeWorlds(model, every.warpIds, stage)
	val bones = captureBonePoses(model, every.boneIds, stage)
	val owners = geometries + lattices

	if (owners.isEmpty() && bones.isEmpty()) {
		return
	}

	val combined = MeshTransforms.combinedCentroid(owners.map { geometry -> geometry.world } + bones.values.map { bone -> floatArrayOf(bone.headWorldX, bone.headWorldZ) })
	val active = session.selection.value.active
	val activeCentroid = activeObjectCentroid(model, pose, stage, active, owners) ?: activeBoneHead(model, stage, active, bones) ?: combined
	val cursor = session.cursor2dOrWorldOrigin()
	val snap = WholeObjectSnap(kind, model, gridStep, cursor.worldX to cursor.worldZ, activeCentroid, combined)

	if (snap.movedCursor(session)) {
		return
	}

	// The transform's pose-neutral guard: writing a deformed capture back through the warp inverse would
	// corrupt rest meshes.
	if (!isPoseNeutral(model, pose)) {
		session.emitNotice("notice.transform.deformed", NoticePlacement.NearCursor)

		return
	}

	val sent = snap.sent(every, unfollowing)

	// The transform's other guard: an unkeyed pose above an item deforms it as a parameter would.
	if (sent.sitUnderHeldPose(model, stage.formOverrides)) {
		session.emitNotice("notice.transform.underUnkeyedPose", NoticePlacement.NearCursor)

		return
	}

	// An Object-mode snap moves keys, through the parent at rest.  So each item is measured as the default pose
	// draws it from its keys, and lands on its target even when it or the item it is in holds a pose unkeyed; that
	// pose stood in for keys that have now moved, and goes when the move lands.
	val landing = snap.landed(restingObjects(model, sent.targets).centers(), ObjectLanding(model)) { landed, level -> landed.withLevel(level) }

	if (landing.drawableIds.isNotEmpty() || landing.deformerIds.isNotEmpty()) {
		session.commitObjectTransform(MeshChange.TransformObjects(landing.drawableIds, MeshOperatorKind.Grab, landing.deformerIds), landing.model)
	}
}

/**
 * Executes the Shift+S snaps while whole bones are posed, over the heads of the selected bones, each read as the
 * viewport draws it.  A selection snap poses each bone with its head on its target, as a Grab that ended there: one
 * undo step, held unkeyed over whatever pose the bone already held, with the document untouched.
 *
 * @param EditorSession session  The session, in Pose mode with whole bones selected.
 * @param SnapKind      kind     The requested snap.
 * @param Float         gridStep The executing area's grid snap increment in world units.
 */
private fun handleBonePoseSnapRequest(session: EditorSession, kind: SnapKind, gridStep: Float) {
	val model = session.model.value
	val stage = session.elementEditStage()
	val valueOf = model.poseValueLookup(stage.pose)
	val bones = captureBonePoses(model, selectedBonesDrawnAt(session.selection.value, model, valueOf), stage)

	if (bones.isEmpty()) {
		return
	}

	// The bones a Grab would move on their own, which are the ones Keep Offset sends.
	val unfollowing = posedBoneTargets(session.selection.value, model, valueOf, MeshOperatorKind.Grab, session.pivotMode.value).filter { boneId -> boneId in bones }
	val combined = MeshTransforms.combinedCentroid(bones.values.map { bone -> floatArrayOf(bone.headWorldX, bone.headWorldZ) })
	val activeHead = activeBoneHead(model, stage, session.selection.value.active, bones) ?: combined
	val cursor = session.cursor2dOrWorldOrigin()
	val snap = WholeObjectSnap(kind, model, gridStep, cursor.worldX to cursor.worldZ, activeHead, combined)

	if (snap.movedCursor(session)) {
		return
	}

	val heads: Map<SelectionTarget, Pair<Float, Float>> =
		snap.sent<Collection<DeformerId>>(bones.keys, unfollowing).associate { boneId -> bones.getValue(boneId).let { bone -> SelectionTarget.Deformer(boneId) to (bone.headWorldX to bone.headWorldZ) } }
	val pivots = snap.landed<Map<DeformerId, RotationPivotForm>>(heads, emptyMap()) { held, level -> held + pivotsLandingHeads(model, stage, held, level) }

	session.commitPendingDeformerForms(DeformerChange.PoseBone(pivots.keys.toList(), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = pivots))
}

/**
 * The pivots that pose one level's bones with their heads on their targets, for the bones that are not there already.
 *
 * @param PuppetModel                              model The model.
 * @param ElementEditStage                         stage The pose the bones are drawn at, with the forms they already hold.
 * @param Map<DeformerId, RotationPivotForm>       held  The poses the snap has given the bones above this level.
 * @param Map<SelectionTarget, Pair<Float, Float>> level Each bone's target, x and z, in world space.
 * @return Map<DeformerId, RotationPivotForm> The pivot to hold for each bone that moves.
 */
private fun pivotsLandingHeads(
	model: PuppetModel,
	stage: ElementEditStage,
	held: Map<DeformerId, RotationPivotForm>,
	level: Map<SelectionTarget, Pair<Float, Float>>,
): Map<DeformerId, RotationPivotForm> {
	val carried = ElementEditStage.Posed(stage.pose, stage.formOverrides + DeformerFormOverrides(pivots = held))
	val pivots = LinkedHashMap<DeformerId, RotationPivotForm>(level.size)

	for ((boneId, bone) in captureBonePoses(model, level.keys.mapNotNull { item -> (item as? SelectionTarget.Deformer)?.id }, carried)) {
		val (targetX, targetZ) = level.getValue(SelectionTarget.Deformer(boneId))

		// A bone the bone above it carried onto its target needs no pose of its own.
		if (!bone.keepsHeadAt(targetX, targetZ)) {
			bone.posedAt(targetX, targetZ, turnDegrees = 0f, scaleFactor = 1f)?.let { pivot -> pivots[boneId] = pivot }
		}
	}

	return pivots
}

/**
 * Whole objects as the default pose draws them from their keys, with no unkeyed pose in place: what an Object-mode
 * snap measures and writes.
 *
 * @property List<DrawableWorldGeometry> drawables The drawables.
 * @property List<LatticeWorldGeometry>  lattices  The warps' lattices.
 * @property Map<DeformerId, BonePose>   bones     The bones.
 */
private class RestingObjects(val drawables: List<DrawableWorldGeometry>, val lattices: List<LatticeWorldGeometry>, val bones: Map<DeformerId, BonePose>) {
	/**
	 * Each object's center: a drawable's and a lattice's median point, and a bone's head.
	 *
	 * @return Map<SelectionTarget, Pair<Float, Float>> The centers, x and z, in world space.
	 */
	fun centers(): Map<SelectionTarget, Pair<Float, Float>> =
		drawables.associate { geometry -> SelectionTarget.Drawable(geometry.drawableId) to MeshTransforms.medianPivot(geometry.world, geometry.allIndices) } +
			lattices.associate { lattice -> SelectionTarget.Deformer(lattice.deformerId) to MeshTransforms.medianPivot(lattice.world, lattice.allIndices) } +
			bones.entries.associate { (boneId, bone) -> SelectionTarget.Deformer(boneId) to (bone.headWorldX to bone.headWorldZ) }
}

/**
 * Captures [items] at rest in [model]; an item the default pose does not draw is left out.
 *
 * @param PuppetModel                 model The model.
 * @param Collection<SelectionTarget> items The drawables, warps, and bones to capture.
 * @return RestingObjects The captures.
 */
private fun restingObjects(model: PuppetModel, items: Collection<SelectionTarget>): RestingObjects {
	val deformers = items.mapNotNull { item -> (item as? SelectionTarget.Deformer)?.let { target -> model.deformerById[target.id] } }

	return RestingObjects(
		captureDrawableWorlds(model, emptyMap(), items.mapNotNull { item -> (item as? SelectionTarget.Drawable)?.id }),
		captureLatticeWorlds(model, deformers.filterIsInstance<Deformer.Warp>().map { warp -> warp.id }),
		captureBonePoses(model, deformers.filterIsInstance<Deformer.Rotation>().map { bone -> bone.id }),
	)
}

/**
 * An Object-mode selection snap as it lands: the model with the levels landed so far, and what they moved.
 *
 * @property PuppetModel      model       The model so far.
 * @property List<DrawableId> drawableIds The drawables moved so far.
 * @property List<DeformerId> deformerIds The warps and bones moved so far.
 */
private class ObjectLanding(val model: PuppetModel, val drawableIds: List<DrawableId> = emptyList(), val deformerIds: List<DeformerId> = emptyList()) {
	/**
	 * This landing with one more level's items moved onto their targets, each measured in the model the levels above
	 * left.  An item already on its target is not written.
	 *
	 * @param Map<SelectionTarget, Pair<Float, Float>> level Each item's target, x and z, in world space.
	 * @return ObjectLanding The landing with the level in place; this one when nothing in the level moves.
	 */
	fun withLevel(level: Map<SelectionTarget, Pair<Float, Float>>): ObjectLanding {
		val resting = restingObjects(model, level.keys)
		val centers = resting.centers()
		val moveOf = { item: SelectionTarget -> level.getValue(item).let { (targetX, targetZ) -> centers.getValue(item).let { (centerX, centerZ) -> (targetX - centerX) to (targetZ - centerZ) } } }
		val isMove = { move: Pair<Float, Float> -> move.first != 0f || move.second != 0f }
		val restByDrawable = LinkedHashMap<DrawableId, MeshRestPositions>(resting.drawables.size)
		val warpAffines = LinkedHashMap<DeformerId, FloatArray>(resting.lattices.size)
		val boneMoves = LinkedHashMap<DeformerId, BoneMove>(resting.bones.size)

		for (geometry in resting.drawables) {
			val move = moveOf(SelectionTarget.Drawable(geometry.drawableId))

			if (isMove(move)) {
				restByDrawable[geometry.drawableId] = geometry.worldToRest(MeshTransforms.translateVertices(geometry.world, geometry.allIndices, move.first, move.second), geometry.allIndices)
			}
		}

		for (lattice in resting.lattices) {
			val move = moveOf(SelectionTarget.Deformer(lattice.deformerId))

			if (isMove(move)) {
				warpAffines[lattice.deformerId] = translationAffine(move.first, move.second)
			}
		}

		for ((boneId, bone) in resting.bones) {
			val move = moveOf(SelectionTarget.Deformer(boneId))

			if (isMove(move)) {
				boneMoves[boneId] = BoneMove(bone, translationAffine(move.first, move.second), turnDegrees = 0f, scaleFactor = 1f)
			}
		}

		if (restByDrawable.isEmpty() && warpAffines.isEmpty() && boneMoves.isEmpty()) {
			return this
		}

		return ObjectLanding(
			model.withMeshPositions(restByDrawable).withWarpsTransformed(warpAffines).withBonesTransformed(boneMoves),
			drawableIds + restByDrawable.keys,
			buildList {
				addAll(this@ObjectLanding.deformerIds)
				addAll(warpAffines.keys)
				addAll(boneMoves.keys)
			},
		)
	}
}

/**
 * One Shift+S snap over whole objects, in Object mode or over posed bones: where it sends the cursor or each selected
 * item, which items it sends, and the order they land in.  Each mode measures its own items and lands them its own
 * way; the rule is here alone, so the modes cannot differ in it.
 *
 * @property SnapKind           kind         The requested snap.
 * @property PuppetModel        model        The model, whose grid a grid snap rounds to and whose deformers nest the items.
 * @property Float              gridStep     The executing area's grid snap increment in world units.
 * @property Pair<Float, Float> cursor       The 2D cursor in world space.
 * @property Pair<Float, Float> activeCenter The active item's center, or the selection's with nothing active.
 * @property Pair<Float, Float> combined     The selection's center, over every selected item.
 */
private class WholeObjectSnap(
	val kind: SnapKind,
	val model: PuppetModel,
	val gridStep: Float,
	val cursor: Pair<Float, Float>,
	val activeCenter: Pair<Float, Float>,
	val combined: Pair<Float, Float>,
) {
	private val parentByDrawable: Map<DrawableId, DeformerId?> by lazy { model.drawables.associate { drawable -> drawable.id to drawable.parentDeformerId } }

	/**
	 * Runs the snap when it is one that moves the 2D cursor, to the selection's center or the active item's.
	 *
	 * @param EditorSession session The session whose cursor moves.
	 * @return Boolean True when the snap was a cursor snap, false when it is one that moves the selection.
	 */
	fun movedCursor(session: EditorSession): Boolean =
		when (kind) {
			SnapKind.CursorToSelected -> {
				session.setCursor2d(combined.first, combined.second)

				true
			}

			SnapKind.CursorToActive -> {
				session.setCursor2d(activeCenter.first, activeCenter.second)

				true
			}

			SnapKind.SelectionToCursor, SnapKind.SelectionToCursorOffset, SnapKind.SelectionToGrid, SnapKind.SelectionToActive -> {
				false
			}
		}

	/**
	 * The items a selection snap sends to a target.  Nothing selected is tied to the item it is in or on, so each
	 * selected item goes to a target of its own.  Keep Offset alone moves the selection as one piece: it sends the
	 * items that move on their own, and they carry the rest.
	 *
	 * @param Items every       Every selected item the mode can move.
	 * @param Items unfollowing Those that move on their own, with no selected item above them.
	 * @return Items The items the snap sends.
	 */
	fun <Items> sent(every: Items, unfollowing: Items): Items = if (kind == SnapKind.SelectionToCursorOffset) unfollowing else every

	/**
	 * Where a selection snap sends an item.
	 *
	 * @param Pair<Float, Float> center The item's center before anything moves.
	 * @return Pair<Float, Float> Its target, x and z, in world space.
	 */
	fun targetOf(center: Pair<Float, Float>): Pair<Float, Float> =
		when (kind) {
			// Each item's center lands ON the target (Blender's pile-up semantics)...
			SnapKind.SelectionToCursor -> {
				cursor
			}

			SnapKind.SelectionToActive -> {
				activeCenter
			}

			SnapKind.SelectionToGrid -> {
				model.snapToWorldGrid(center.first, center.second, gridStep)
			}

			// ...while Keep Offset translates the whole selection rigidly by one shared delta.
			SnapKind.SelectionToCursorOffset -> {
				(center.first + cursor.first - combined.first) to (center.second + cursor.second - combined.second)
			}

			// The cursor moves send no item anywhere.
			SnapKind.CursorToSelected, SnapKind.CursorToActive -> {
				center
			}
		}

	/**
	 * Lands the items of a selection snap.  Each item's target comes from its center before anything moves.  An item
	 * carries what is in it or on it, so the items land from the outermost in, a level at a time, each level measured
	 * by [landLevel] after the levels above it have landed.
	 *
	 * @param Map<SelectionTarget, Pair<Float, Float>> centers   Each sent item's center before anything moves.
	 * @param State                                    initial   What has landed before the first level: nothing.
	 * @param Function                                 landLevel Lands one level's items onto their targets over what has landed so far.
	 * @return State Everything landed.
	 */
	fun <State> landed(centers: Map<SelectionTarget, Pair<Float, Float>>, initial: State, landLevel: (State, Map<SelectionTarget, Pair<Float, Float>>) -> State): State {
		val levels = centers.entries.groupBy({ (item, _) -> depthOf(item) }, { (item, center) -> item to targetOf(center) })

		return levels.entries.sortedBy { (depth, _) -> depth }.fold(initial) { state, (_, level) -> landLevel(state, level.toMap()) }
	}

	/**
	 * How deep an item sits: how many deformers it is under, itself counted.
	 *
	 * @param SelectionTarget item The item.
	 * @return Int The depth; an item under a deformer is deeper than that deformer.
	 */
	private fun depthOf(item: SelectionTarget): Int =
		when (item) {
			is SelectionTarget.Deformer -> model.deformerChain(item.id).size
			is SelectionTarget.Drawable -> (parentByDrawable[item.id]?.let { parentId -> model.deformerChain(parentId).size } ?: 0) + 1
			is SelectionTarget.Part -> 0
		}
}