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
import org.umamo.edit.eligibleTransformTargets
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.MeshTopologyOps
import org.umamo.edit.mesh.commitMeshTopology
import org.umamo.edit.posedBoneTargets
import org.umamo.edit.structure.selectableOf
import org.umamo.edit.switchEditOwner
import org.umamo.edit.switchOwnerTo
import org.umamo.edit.transform.MeshTransforms
import org.umamo.edit.transform.beginMeshOperator
import org.umamo.edit.transform.isPoseNeutral
import org.umamo.edit.transform.snapToWorldGrid
import org.umamo.render.ViewportCamera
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
import org.umamo.ui.transform.commitObjectMove
import org.umamo.ui.transform.coveredMedian
import org.umamo.ui.transform.coveredVerticesOf
import org.umamo.ui.transform.elementEditStage
import org.umamo.ui.transform.foldDrive
import org.umamo.ui.transform.outcomeOf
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
 * @param EditorSession session The session owning the mesh selection.
 * @param PuppetViewportService service The render service (the GPU pick).
 * @param String areaId The requesting overlay's area (the pick target).
 * @param Offset pointer The pointer in area-local pixels.
 * @param Function onOverlapRequest Opens the overlap-picker popup for 2+ stacked candidates.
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
 * @param EditorSession session The session.
 * @param PuppetViewportService service The render service (the art pick).
 * @param String areaId The requesting area.
 * @param Offset pointer The pointer in area-local pixels.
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
 * @param EditorSession session The session owning the mesh selection and topology commits.
 * @param List<EditMeshGeometry> geometries The session meshes' live geometry.
 * @param String areaId The collecting overlay's area id - the rip runs under this viewport's
 *   pointer, so its auto-grab latches with it as the initiating area.
 * @param Offset pointer The pointer in area-local pixels.
 * @param ViewportCamera camera The area camera.
 * @param IntSize size The area size in pixels.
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
 * @param EditorSession session The session owning the selection, cursor, and commits.
 * @param List<EditOwnerGeometry> geometries The session owners' live geometry.
 * @param ElementEditStage stage Where [geometries] were captured.
 * @param SnapKind kind The requested snap.
 * @param Float gridStep The executing area's grid snap increment in world units.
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
 * @param SnapKind kind The requested selection snap.
 * @param FloatArray world The owner's world shape.
 * @param Set<Int> covered The vertices the snap moves.
 * @param Pair<Float, Float> cursor The 2D cursor, x and z.
 * @param Pair<Float, Float> median The whole selection's median, x and z.
 * @param Pair<Float, Float>? activeMedian The active element's median, or null with nothing active.
 * @param PuppetModel model The model, whose grid a grid snap rounds to.
 * @param Float gridStep The executing area's grid snap increment in world units.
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
 * Executes the geometry-dependent Shift+S snaps over whole objects.  In Object mode they run over the centroids of the
 * items an Object-mode transform moves ([eligibleTransformTargets]), a bone read and moved by its head, and a
 * selection move lands in the document as one undo step.  While bones are posed they run over the posed bones
 * instead, and a selection move is a pose ([handleBonePoseSnapRequest]).  The grid snap rounds to the executing
 * area's own grid, the lines that area draws.
 *
 * @param EditorSession session The session owning the selection, cursor, and commits.
 * @param SnapKind kind The requested snap.
 * @param Float gridStep The executing area's grid snap increment in world units.
 */
internal fun handleObjectSnapRequest(session: EditorSession, kind: SnapKind, gridStep: Float) {
	if (session.mode.value == EditorMode.Pose) {
		handleBonePoseSnapRequest(session, kind, gridStep)

		return
	}

	val model = session.model.value
	val pose = session.pose.value
	// A snap moves each item once, as a Grab does.
	val targets = eligibleTransformTargets(session.selection.value, model, MeshOperatorKind.Grab, session.pivotMode.value) ?: return
	// Each drawable's geometry, each warp's lattice, and each bone as the viewport draws it: at the pose, with the
	// pending forms in place, the drawables through the batched capture a transform freezes.  An item with a hidden
	// ancestor is dropped - the rest still snap.
	val stage = session.elementEditStage()
	val geometries = captureDrawableWorlds(model, pose, targets.drawableIds, stage.formOverrides)
	val lattices = captureLatticeWorlds(model, targets.warpIds, stage)
	val bones = captureBonePoses(model, targets.boneIds, stage)
	val owners = geometries + lattices

	if (owners.isEmpty() && bones.isEmpty()) {
		return
	}

	val combined = MeshTransforms.combinedCentroid(owners.map { geometry -> geometry.world } + bones.values.map { bone -> floatArrayOf(bone.headWorldX, bone.headWorldZ) })
	val active = session.selection.value.active
	val activeCentroid = activeObjectCentroid(model, pose, stage, active, owners) ?: activeBoneHead(model, stage, active, bones) ?: combined
	val cursor = session.cursor2dOrWorldOrigin()

	when (kind) {
		SnapKind.CursorToSelected -> {
			session.setCursor2d(combined.first, combined.second)
		}

		SnapKind.CursorToActive -> {
			session.setCursor2d(activeCentroid.first, activeCentroid.second)
		}

		else -> {
			// The transform's pose-neutral guard: writing a deformed capture back through the warp inverse would
			// corrupt rest meshes.
			if (!isPoseNeutral(model, pose)) {
				session.emitNotice("notice.transform.deformed", NoticePlacement.NearCursor)

				return
			}

			// The transform's other guard: an unkeyed pose above an item deforms it as a parameter would.  Past it no
			// held form sits over a drawable, so each capture above reads the keys alone and inverts exactly.
			if (targets.sitUnderHeldPose(model, stage.formOverrides)) {
				session.emitNotice("notice.transform.underUnkeyedPose", NoticePlacement.NearCursor)

				return
			}

			val snap = ObjectSnap(kind, model, gridStep, cursor.worldX to cursor.worldZ, activeCentroid, combined)
			val restByDrawable = LinkedHashMap<DrawableId, MeshRestPositions>(geometries.size)

			for (geometry in geometries) {
				val world = geometry.world
				val allIndices = geometry.allIndices
				val (deltaX, deltaY) = snap.deltaFrom(MeshTransforms.medianPivot(world, allIndices))

				if (deltaX == 0f && deltaY == 0f) {
					continue
				}

				val transformedWorld = MeshTransforms.translateVertices(world, allIndices, deltaX, deltaY)
				restByDrawable[geometry.drawableId] = geometry.worldToRest(transformedWorld, allIndices)
			}

			// A warp's and a bone's keys are what an Object-mode snap moves, through the parent at rest.  So each is
			// measured as the default pose draws it, and the keyed item lands on the target even when it holds a pose
			// unkeyed; that pose stood in for keys that have now moved, and goes when the move lands.
			val warpAffines = LinkedHashMap<DeformerId, FloatArray>(lattices.size)

			for (lattice in captureLatticeWorlds(model, lattices.map { captured -> captured.deformerId })) {
				val (deltaX, deltaY) = snap.deltaFrom(MeshTransforms.medianPivot(lattice.world, lattice.allIndices))

				if (deltaX != 0f || deltaY != 0f) {
					warpAffines[lattice.deformerId] = translationAffine(deltaX, deltaY)
				}
			}

			val restBones = captureBonePoses(model, bones.keys)
			val boneMoves = LinkedHashMap<DeformerId, BoneMove>(restBones.size)

			for ((boneId, rest) in restBones) {
				val (deltaX, deltaY) = snap.deltaFrom(rest.headWorldX to rest.headWorldZ)

				if (deltaX != 0f || deltaY != 0f) {
					boneMoves[boneId] = BoneMove(rest, translationAffine(deltaX, deltaY), turnDegrees = 0f, scaleFactor = 1f)
				}
			}

			session.commitObjectMove(restByDrawable.keys.toList(), restByDrawable, warpAffines, boneMoves, MeshOperatorKind.Grab)
		}
	}
}

/**
 * Executes the Shift+S snaps while whole bones are posed, over the heads of the bones a Pose-mode Grab would move
 * ([posedBoneTargets]), each read as the viewport draws it.  A selection snap poses each bone with its head on the
 * target, as a Grab that ended there: one undo step, held unkeyed over whatever pose the bone already held, with the
 * document untouched.
 *
 * @param EditorSession session The session, in Pose mode with whole bones selected.
 * @param SnapKind kind The requested snap.
 * @param Float gridStep The executing area's grid snap increment in world units.
 */
private fun handleBonePoseSnapRequest(session: EditorSession, kind: SnapKind, gridStep: Float) {
	val model = session.model.value
	val stage = session.elementEditStage()
	val boneIds = posedBoneTargets(session.selection.value, model, model.poseValueLookup(stage.pose), MeshOperatorKind.Grab, session.pivotMode.value)
	val bones = captureBonePoses(model, boneIds, stage)

	if (bones.isEmpty()) {
		return
	}

	val combined = MeshTransforms.combinedCentroid(bones.values.map { bone -> floatArrayOf(bone.headWorldX, bone.headWorldZ) })
	val activeHead = activeBoneHead(model, stage, session.selection.value.active, bones) ?: combined
	val cursor = session.cursor2dOrWorldOrigin()

	when (kind) {
		SnapKind.CursorToSelected -> {
			session.setCursor2d(combined.first, combined.second)
		}

		SnapKind.CursorToActive -> {
			session.setCursor2d(activeHead.first, activeHead.second)
		}

		else -> {
			val snap = ObjectSnap(kind, model, gridStep, cursor.worldX to cursor.worldZ, activeHead, combined)
			val pivots = LinkedHashMap<DeformerId, RotationPivotForm>(bones.size)

			for ((boneId, bone) in bones) {
				val (deltaX, deltaZ) = snap.deltaFrom(bone.headWorldX to bone.headWorldZ)

				if (deltaX != 0f || deltaZ != 0f) {
					bone.posedAt(bone.headWorldX + deltaX, bone.headWorldZ + deltaZ, turnDegrees = 0f, scaleFactor = 1f)?.let { pivot -> pivots[boneId] = pivot }
				}
			}

			session.commitPendingDeformerForms(DeformerChange.PoseBone(pivots.keys.toList(), MeshOperatorKind.Grab), DeformerFormOverrides(pivots = pivots))
		}
	}
}

/**
 * One whole-object selection snap's targets, which every item's translation is measured to.
 *
 * @property SnapKind kind The requested selection snap.
 * @property PuppetModel model The model, whose grid a grid snap rounds to.
 * @property Float gridStep The executing area's grid snap increment in world units.
 * @property Pair<Float, Float> cursor The 2D cursor in world space.
 * @property Pair<Float, Float> activeCentroid The active item's centroid, or the combined one with nothing active.
 * @property Pair<Float, Float> combined The selection's combined centroid.
 */
private class ObjectSnap(
	val kind: SnapKind,
	val model: PuppetModel,
	val gridStep: Float,
	val cursor: Pair<Float, Float>,
	val activeCentroid: Pair<Float, Float>,
	val combined: Pair<Float, Float>,
) {
	/**
	 * The translation the snap moves one item by, from its own centroid.
	 *
	 * @param Pair<Float, Float> ownCentroid The item's centroid.
	 * @return Pair<Float, Float> The x and z move.
	 */
	fun deltaFrom(ownCentroid: Pair<Float, Float>): Pair<Float, Float> =
		when (kind) {
			// Each item's centroid lands ON the target (Blender's pile-up semantics)...
			SnapKind.SelectionToCursor -> {
				(cursor.first - ownCentroid.first) to (cursor.second - ownCentroid.second)
			}

			SnapKind.SelectionToActive -> {
				(activeCentroid.first - ownCentroid.first) to (activeCentroid.second - ownCentroid.second)
			}

			SnapKind.SelectionToGrid -> {
				model.snapToWorldGrid(ownCentroid.first, ownCentroid.second, gridStep).let { (snappedX, snappedZ) ->
					(snappedX - ownCentroid.first) to (snappedZ - ownCentroid.second)
				}
			}

			// ...while Keep Offset translates the whole selection rigidly by one shared delta.
			SnapKind.SelectionToCursorOffset -> {
				(cursor.first - combined.first) to (cursor.second - combined.second)
			}

			// The cursor moves never reach a selection snap.
			SnapKind.CursorToSelected, SnapKind.CursorToActive -> {
				0f to 0f
			}
		}
}