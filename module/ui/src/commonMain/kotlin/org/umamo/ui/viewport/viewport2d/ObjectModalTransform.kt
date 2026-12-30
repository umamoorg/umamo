package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.change.DeformerChange
import org.umamo.edit.eligibleTransformTargets
import org.umamo.edit.mesh.MeshRestPositions
import org.umamo.edit.mesh.withMeshPositions
import org.umamo.edit.posedBoneTargets
import org.umamo.edit.transform.IndividualOriginScope
import org.umamo.edit.transform.ModalTransformCapture
import org.umamo.edit.transform.buildModalTransformCapture
import org.umamo.render.ViewportCamera
import org.umamo.render.eval.BonePose
import org.umamo.runtime.eval.poseValueLookup
import org.umamo.runtime.model.DeformerFormOverrides
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.ElementOwner
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.RotationPivotForm
import org.umamo.runtime.model.WarpLatticeForm
import org.umamo.ui.transform.BoneLanding
import org.umamo.ui.transform.DrawableWorldGeometry
import org.umamo.ui.transform.ElementEditStage
import org.umamo.ui.transform.MeshDriveRequest
import org.umamo.ui.transform.ObjectDriveRequest
import org.umamo.ui.transform.ObjectDriveResult
import org.umamo.ui.transform.activeBoneHead
import org.umamo.ui.transform.activeObjectCentroid
import org.umamo.ui.transform.boneHeadSources
import org.umamo.ui.transform.boneMovesOf
import org.umamo.ui.transform.captureBonePoses
import org.umamo.ui.transform.captureDrawableWorlds
import org.umamo.ui.transform.captureLatticeWorlds
import org.umamo.ui.transform.commitObjectMove
import org.umamo.ui.transform.computeObjectDrive
import org.umamo.ui.transform.elementEditStage
import org.umamo.ui.transform.meshDriveJobs
import org.umamo.ui.transform.registerBonePoseAdjustment
import org.umamo.ui.transform.registerObjectTransformAdjustment
import org.umamo.ui.transform.warpAffinesOf
import org.umamo.ui.viewport.gizmo.ModalDriveWorker
import org.umamo.ui.viewport.gizmo.ModalGestureState
import org.umamo.ui.viewport.gizmo.ModalTransformTarget
import org.umamo.ui.viewport.gizmo.TransformGestureFrame
import org.umamo.ui.viewport.gizmo.gestureParameters

/**
 * The captured state of an in-flight whole-object transform: the shared [ModalTransformCapture] plus the
 * per-drawable [DrawableWorldGeometry] the drive loop needs to invert a transformed world shape back onto the rest
 * arrays.  The geometry is held in a map keyed on the drawable's owner, looked up by
 * [org.umamo.edit.transform.ModalCaptureEntry], so nothing stays index-aligned with the capture's entry
 * list.  A moving warp is a capture entry too, with no geometry here: it moves as a whole by the gesture's
 * affine, mapped through its parent from the model as it is.  A moving bone is an entry of one point, its head, with
 * the bone as it was drawn when the gesture began kept in [bonePoses].
 *
 * @property ModalTransformCapture                    transform       The shared gesture capture (entries, groups, anchor, kind).
 * @property Map<ElementOwner, DrawableWorldGeometry> geometryByOwner Each captured drawable's world geometry.
 * @property Map<DeformerId, BonePose>                bonePoses       Each moving bone as it was drawn when the gesture began: at the
 *                                                                    session's pose for a Pose-mode gesture, at the default pose for an Object-mode one.
 * @property BoneLanding                              boneLanding     What the gesture's bones land as: pending pivots for a Pose-mode gesture, the
 *                                                                    whole bones in the model for an Object-mode one.
 */
internal class ObjectGesture(
	val transform: ModalTransformCapture,
	val geometryByOwner: Map<ElementOwner, DrawableWorldGeometry>,
	val bonePoses: Map<DeformerId, BonePose>,
	val boneLanding: BoneLanding,
)

/**
 * The commit side of the Object overlay's modal G / S / R over whole objects: it captures the selected drawables,
 * warps, and bones when an operator latches in its area, or while bones are posed the selected bones alone, drives
 * their previews through [drive], and lands or cancels the step.  An Object-mode gesture lands in the model; a
 * Pose-mode one lands as the bones' pending pivots.  The pointer-side mechanics live in
 * [org.umamo.ui.viewport.gizmo.ModalTransformController], which is handed this as its target.
 *
 * One instance per area, created with `remember(areaId)`: the pointer loop and the session collectors are
 * long-running and keep the instance they started with, so it holds nothing that may change under them.
 * The session and the renderer are fixed for the area's life (the viewport is keyed on its document), and
 * everything else is read from the session when used.
 *
 * @param String        areaId              The viewport area the overlay covers; only an operator latched here drives.
 * @param EditorSession session             The session owning the model, the object selection, and the operator latch.
 * @param Function      pushPreview         Pushes a folded preview model to the renderer.
 * @param Function      pushPosePreview     Publishes the moving deformers' forms to the renderer (empty for none).
 * @param Function      pushDrawablePreview Publishes the moving drawables' world points to the panels that measure them.
 */
internal class ObjectModalTransform(
	private val areaId: String,
	private val session: EditorSession,
	private val pushPreview: (PuppetModel) -> Unit,
	private val pushPosePreview: (DeformerFormOverrides) -> Unit = {},
	private val pushDrawablePreview: (Map<DrawableId, FloatArray>) -> Unit = {},
) : ModalTransformTarget {
	/**
	 * The per-area modal-gesture bookkeeping (last pointer, capture + preview, gesture origin, cursor wrap,
	 * pointer controller); the capture is the whole-object gesture.
	 */
	override val gesture = ModalGestureState<ObjectGesture, MeshRestPositions>()

	/** The moving bones' pivots as the latest drive drew them: what a Pose-mode confirm holds pending. */
	private var posedPivots: Map<DeformerId, RotationPivotForm> = emptyMap()

	/**
	 * Drive worker whose requests are resolved per pointer event, with drawables computed off the UI thread in parallel and
	 * the warps and bones moved beside them, the result published back on it.  The overlay runs it
	 * (ModalDriveEffect); with no worker running, a request computes inline.
	 */
	val drive =
		ModalDriveWorker<ObjectDriveRequest, ObjectDriveResult>(
			gesture = gesture,
			computeSequential = ::computeObjectDrive,
			computeOffThread = { request -> computeObjectDriveParallel(request) },
			publish = { request, result -> publishDrive(request, result) },
		)

	/**
	 * Starts the gesture as an operator latches in this area, freezing each moving drawable's world geometry at the
	 * current pose, and each moving warp's lattice and each moving bone at the default pose.  Only the selected items
	 * that move on their own are captured ([eligibleTransformTargets]).  In Pose mode the gesture is over the posed
	 * bones instead ([beginBonePose]).
	 *
	 * @param MeshOperatorKind kind The latched operator.
	 */
	fun begin(kind: MeshOperatorKind) {
		posedPivots = emptyMap()

		if (session.mode.value == EditorMode.Pose) {
			beginBonePose(kind)

			return
		}

		val model = session.model.value
		val pose = session.pose.value
		val targets = eligibleTransformTargets(session.selection.value, model, kind, session.pivotMode.value)

		// A drawable with a hidden ancestor has no world mapping and the batch drops it rather than abort
		// the whole gesture (the others still transform).  One batch: the deformer chain bakes once per latch.
		// The latch refuses an item under an unkeyed pose, so the keys alone are what the viewport draws of each.
		val geometries = captureDrawableWorlds(model, pose, targets?.drawableIds.orEmpty())
		val geometryByOwner = geometries.associateBy { geometry -> geometry.owner }
		val lattices = captureLatticeWorlds(model, targets?.warpIds.orEmpty())
		val bonePoses = captureBonePoses(model, targets?.boneIds.orEmpty())
		val owners = geometries + lattices
		// Object mode moves every vertex of each drawable and every point of each lattice, and a bone by its head.
		val sources = owners.map { geometry -> geometry.wholeObjectSource() } + boneHeadSources(bonePoses)
		// The two per-area anchors the shared builder cannot resolve itself: the active item's own centroid, or its
		// head for a bone, whether or not the active item is one of the items that move, and the 2D cursor.  The
		// builder falls back to the combined median when nothing is active; an unplaced cursor resolves to the world
		// origin, like the snap commands.
		val active = session.selection.value.active
		val activeAnchor = activeObjectCentroid(model, pose, ElementEditStage.Rest, active, owners) ?: activeBoneHead(model, ElementEditStage.Rest, active, bonePoses)
		val cursorAnchor = session.cursor2dOrWorldOrigin().let { cursor -> cursor.worldX to cursor.worldZ }
		val transform =
			buildModalTransformCapture(
				sources = sources,
				pivotMode = session.pivotMode.value,
				// Object mode's Individual Origins turns each whole object about its own centroid, a bone about its head.
				individualOriginScope = IndividualOriginScope.WholeMesh,
				operatorKind = kind,
				activeAnchor = activeAnchor,
				cursorAnchor = cursorAnchor,
			)

		if (transform == null) {
			// Nothing transformable survived (all hidden, or the selection changed): drop the operator.
			session.clearObjectOperator()
		} else {
			gesture.begin(ObjectGesture(transform, geometryByOwner, bonePoses, BoneLanding.Object), gesture.lastPointer)
		}
	}

	/**
	 * Starts a Pose-mode gesture over the selected bones the pose draws ([posedBoneTargets]), each captured where the
	 * pose and the pending forms put it, as one point: its head.  So the Median Point is the median of the heads, and
	 * Individual Origins turns each bone about its own.
	 *
	 * @param MeshOperatorKind kind The latched operator.
	 */
	private fun beginBonePose(kind: MeshOperatorKind) {
		val model = session.model.value
		val stage = session.elementEditStage()
		val boneIds = posedBoneTargets(session.selection.value, model, model.poseValueLookup(stage.pose), kind, session.pivotMode.value)
		val bonePoses = captureBonePoses(model, boneIds, stage)
		val cursorAnchor = session.cursor2dOrWorldOrigin().let { cursor -> cursor.worldX to cursor.worldZ }
		val transform =
			buildModalTransformCapture(
				sources = boneHeadSources(bonePoses),
				pivotMode = session.pivotMode.value,
				individualOriginScope = IndividualOriginScope.WholeMesh,
				operatorKind = kind,
				activeAnchor = activeBoneHead(model, stage, session.selection.value.active, bonePoses),
				cursorAnchor = cursorAnchor,
			)

		if (transform == null) {
			session.clearObjectOperator()
		} else {
			gesture.begin(ObjectGesture(transform, emptyMap(), bonePoses, BoneLanding.Pose), gesture.lastPointer)
		}
	}

	/**
	 * Tears the gesture down as the operator clears.
	 *
	 * @return Boolean True when this area owned a gesture, so the caller resyncs the renderer to the
	 *                 committed model, discarding any throwaway preview; a bystander teardown (at mount, or another area's
	 *                 latch) must not, or it would stomp the initiating area's live preview.
	 */
	fun end(): Boolean = gesture.end()

	/**
	 * Ends the gesture because the overlay is leaving composition mid-gesture, standing in for the teardown its
	 * cancelled latch effect never runs.  A latch still this area's is cleared, so no gesture is left latched to an
	 * overlay that cannot drive it.
	 *
	 * @return Boolean True when a gesture was in flight, so the caller resyncs the renderer to the
	 *                 committed model rather than leave it on the uncommitted preview.
	 */
	fun abandon(): Boolean {
		if (session.activeObjectOperator.value?.areaId == areaId) {
			session.clearObjectOperator()
		}

		return gesture.end()
	}

	/**
	 * Submits a drive for one virtual-pointer position, when the latched operator is this area's.
	 *
	 * @param Offset         virtualPointer The wrap-continuous pointer.
	 * @param ViewportCamera camera         The area camera.
	 * @param IntSize        size           The area size in pixels.
	 * @return Boolean True when a drive was submitted.
	 */
	override fun drivePreview(virtualPointer: Offset, camera: ViewportCamera, size: IntSize): Boolean {
		// Defensive ownership check (the pointer loop already gates): only the initiating area drives.
		val operator = session.activeObjectOperator.value?.takeIf { it.areaId == areaId } ?: return false

		return submitDrive(operator.kind, virtualPointer, camera, size)
	}

	/**
	 * Confirms the in-flight object transform at the latest pointer, committing every moved drawable, warp, and bone
	 * as one undo step registered on the operation settings strip, then clears the operator (its teardown resyncs the
	 * renderer).  A Pose-mode gesture commits its bones' pivots as one pending step instead, registered the same way.
	 */
	override fun confirm() {
		drive.settle()
		val committed = gesture.preview
		val gestureData = gesture.capture
		val parameters = gesture.lastParameters

		if (gestureData != null && parameters != null && gestureData.boneLanding == BoneLanding.Pose) {
			val transform = gestureData.transform
			val pendingBefore = session.pendingDeformerForms.value
			session.commitPendingDeformerForms(DeformerChange.PoseBone(posedPivots.keys.toList(), transform.operatorKind), DeformerFormOverrides(pivots = posedPivots))

			// A commit that recorded nothing has no step of its own to amend, so it registers nothing.
			if (session.pendingDeformerForms.value !== pendingBefore) {
				registerBonePoseAdjustment(session, areaId, transform, gestureData.bonePoses, parameters)
			}
		} else if (committed != null && gestureData != null && parameters != null) {
			val transform = gestureData.transform
			val kind = transform.operatorKind
			val modelBefore = session.model.value
			session.commitObjectMove(
				transform.entries.mapNotNull { entry -> entry.drawableId },
				committed,
				warpAffinesOf(transform, kind, parameters),
				boneMovesOf(transform, kind, parameters, gestureData.bonePoses),
				kind,
			)

			// A commit that recorded nothing (everything landed where it started) has no step of its own to
			// amend, so it registers nothing.
			if (session.model.value !== modelBefore) {
				registerObjectTransformAdjustment(session, areaId, transform, gestureData.geometryByOwner, parameters, gestureData.bonePoses)
			}
		}

		session.clearObjectOperator()
	}

	/** Cancels the in-flight gesture; the teardown resyncs the renderer when the operator clears. */
	override fun cancel() {
		session.clearObjectOperator()
	}

	/**
	 * Resolves and submits a drive for one virtual-pointer position, on the UI thread: the pointer frame into
	 * the parameters every object applies about its pivot (once per event: the Rotate branch advances the
	 * accumulator, which must see every step), each warp's affine, each bone's move, and the model to fold onto.
	 *
	 * @param MeshOperatorKind operator       The latched operator.
	 * @param Offset           virtualPointer The wrap-continuous pointer.
	 * @param ViewportCamera   activeCamera   The area camera.
	 * @param IntSize          size           The area size in pixels.
	 * @return Boolean False when the capture has not landed yet.
	 */
	private fun submitDrive(operator: MeshOperatorKind, virtualPointer: Offset, activeCamera: ViewportCamera, size: IntSize): Boolean {
		val start = gesture.gestureStart ?: return false
		val gestureData = gesture.capture ?: return false
		val transform = gestureData.transform
		val frame = TransformGestureFrame(transform.anchor, start, virtualPointer, session.axisConstraint.value, activeCamera, size)
		val parameters = gestureParameters(operator, frame, transform.rotationTracker)
		// Proportional editing is an Edit-mode feature: object mode moves whole drawables, so there are no
		// unselected vertices to weight.
		val jobs = meshDriveJobs(transform, gestureData.geometryByOwner, wholeMeshes = true)

		drive.submit(
			ObjectDriveRequest(
				MeshDriveRequest(operator, parameters, jobs, null, session.model.value),
				warpAffinesOf(transform, operator, parameters),
				boneMovesOf(transform, operator, parameters, gestureData.bonePoses),
				gestureData.boneLanding,
			),
		)

		return true
	}

	/**
	 * Lands one drive on the UI thread: the parameters the confirm hands the strip, the preview, the folded model
	 * pushed to the renderer when a drawable moved - folded again onto the session's model when a commit replaced
	 * the one the request folded onto, so the preview always shows the current model - and the moving warps'
	 * lattices and the moving bones' pivots and base angles published as the renderer's pose preview, which moves their
	 * art with no model push.
	 *
	 * @param ObjectDriveRequest request The request.
	 * @param ObjectDriveResult  result  Its result.
	 */
	private fun publishDrive(request: ObjectDriveRequest, result: ObjectDriveResult) {
		val mesh = result.mesh
		gesture.lastParameters = request.mesh.parameters
		gesture.preview = mesh.preview

		if (mesh.preview.isNotEmpty()) {
			val current = session.model.value
			pushPreview(if (request.mesh.baseModel === current) mesh.folded else current.withMeshPositions(mesh.preview))
			// The pushed model reaches the renderer alone, so the panels are told where the drawables are apart.
			pushDrawablePreview(mesh.meshWorld)
		}

		posedPivots = result.bonePivots

		if (request.warpAffines.isNotEmpty() || request.boneMoves.isNotEmpty()) {
			pushPosePreview(DeformerFormOverrides(lattices = result.previews, pivots = result.bonePivots, baseAngles = result.boneBaseAngles))
		}
	}
}