package org.umamo.ui.viewport.uv

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.umamo.edit.ActiveOperator
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.NoticePlacement
import org.umamo.edit.Selection
import org.umamo.edit.SelectionTarget
import org.umamo.edit.atlas.setAtlasPlacements
import org.umamo.edit.transform.UvEditFrame
import org.umamo.render.ViewportCamera
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry
import org.umamo.ui.viewport.gizmo.ModalDriveWorker
import org.umamo.ui.viewport.gizmo.TransformGestureFrame

/**
 * Commit side of the UV Object overlay's placement gesture (G / S / R).  Moves the selected drawables'
 * atlas tiles and publishes a ghost of the crops until the recomposed atlas pages arrive.
 *
 * @param String                                    areaId     The UV editor area the overlay covers; only an operator latched here drives.
 * @param EditorSession                             session    The session owning the object selection, the model, and the UV latch.
 * @param State<SessionAtlasPages?>                 atlasPages The session's page resolver, or null without one (no ghost is
 *                                                             ever published then, since no pages would come to retire it).
 * @param State<MutableState<PlacementDragStatus?>> dragStatus The host's drag readout for this area.
 * @param State<UvPlacementSceneState>              sceneState The host's placement scene for this area.
 */
internal class UvPlacementModalTransform(
	areaId: String,
	session: EditorSession,
	private val atlasPages: State<SessionAtlasPages?>,
	private val dragStatus: State<MutableState<PlacementDragStatus?>>,
	private val sceneState: State<UvPlacementSceneState>,
) : UvModalTransform<PlacementGesture>(areaId, session) {
	/**
	 * Drive worker evaluating placement requests off the UI thread and publishing results back on it.
	 */
	val drive =
		ModalDriveWorker<PlacementDriveRequest, PlacementDriveResult>(
			gesture = gesture,
			computeSequential = ::computePlacementDrive,
			publish = { request, result -> publishDrive(request, result) },
		)

	/** Takes the last landing's ghost down when its atlas is no longer committed or the overlay is leaving. */
	fun dismissGhost() {
		sceneState.value.ghost = null
	}

	/**
	 * Begins a placement gesture by building the capture off the UI thread.
	 *
	 * @param ActiveOperator          operator        The latched operator.
	 * @param UvPlacementSurface?     surface         The shown page and the source-art store, or null over a source layer.
	 * @param List<GizmoMeshGeometry> shownGeometries The shown islands' display geometry.
	 * @param Selection               selection       The object selection.
	 * @param UvEditFrame             frame           The shown surface's frame (the UV cursor's display position).
	 * @param CoroutineDispatcher     buildDispatcher Where the capture builds: the drive dispatcher in the
	 *                                                overlay's scope, so a test that holds the drive holds the build too.
	 */
	suspend fun begin(
		operator: ActiveOperator,
		surface: UvPlacementSurface?,
		shownGeometries: List<GizmoMeshGeometry>,
		selection: Selection,
		frame: UvEditFrame,
		buildDispatcher: CoroutineDispatcher,
	) {
		if (surface == null) {
			session.emitNotice("notice.uv.placement.pageViewOnly", NoticePlacement.NearCursor)
			session.clearUvOperator()

			return
		}

		val model = session.model.value
		val pivotMode = session.pivotMode.value
		val activeDrawableId = (selection.active as? SelectionTarget.Drawable)?.id
		val cursorDisplay = uvCursorDisplay(session, frame)
		val build =
			withContext(buildDispatcher) {
				buildPlacementGesture(model, surface, selection, shownGeometries, pivotMode, activeDrawableId, cursorDisplay, operator.kind)
			}

		// Compare by value: clearing and re-latching the same operator before recomposition does not restart the effect.
		if (session.activeUvOperator.value != operator) {
			return
		}

		when (build) {
			PlacementGestureBuild.NotOnPage -> {
				session.emitNotice("notice.uv.placement.notOnPage", NoticePlacement.NearCursor)
				session.clearUvOperator()
			}

			PlacementGestureBuild.NotDerivable -> {
				session.emitNotice("notice.uv.placement.notDerivable", NoticePlacement.NearCursor)
				session.clearUvOperator()
			}

			// The gesture measures from wherever the pointer is as the capture lands.
			is PlacementGestureBuild.Ready -> {
				gesture.begin(build.gesture, gesture.lastPointer)
			}
		}
	}

	/**
	 * Ends the gesture and clears the drag readout and scene, leaving any landing ghost in place.
	 *
	 * @return Boolean True when this area owned a gesture.
	 */
	override fun end(): Boolean {
		val ended = super.end()
		dragStatus.value.value = null
		sceneState.value.drag = null

		return ended
	}

	/**
	 * Commits the placement gesture as one undo step and clears the UV operator.
	 */
	override fun confirm() {
		drive.settle()
		val gestureData = gesture.capture
		val result = gestureData?.result

		if (gestureData != null && result != null) {
			val changed = changedPlacements(gestureData.movers, result)

			if (changed.isNotEmpty()) {
				session.setAtlasPlacements(changed, gestureData.transform.operatorKind)
				publishLanding(gestureData, result)
				registerPlacementAdjustment(session, areaId, gestureData, result) { landed -> publishLanding(gestureData, landed) }
			}
		}

		session.clearUvOperator()
	}

	/**
	 * Resolves and submits a drive request for one pointer frame on the UI thread.
	 *
	 * @param MeshOperatorKind operator       The latched operator.
	 * @param Offset           virtualPointer The wrap-continuous pointer.
	 * @param ViewportCamera   camera         The area camera.
	 * @param IntSize          size           The area size in pixels.
	 * @return Boolean False before the capture has landed (it builds off-thread).
	 */
	override fun submitDrive(operator: MeshOperatorKind, virtualPointer: Offset, camera: ViewportCamera, size: IntSize): Boolean {
		val start = gesture.gestureStart ?: return false
		val gestureData = gesture.capture ?: return false
		val constraint = session.axisConstraint.value
		val pointerFrame = TransformGestureFrame(gestureData.transform.anchor, start, virtualPointer, constraint, camera, size)
		val parameters = placementGestureParameters(operator, pointerFrame, gestureData.transform.rotationTracker)
		drive.submit(PlacementDriveRequest(operator, parameters, gestureData))

		return true
	}

	/**
	 * Publishes a drive result to the gesture, drag readout, and area scene on the UI thread.
	 *
	 * @param PlacementDriveRequest request The request.
	 * @param PlacementDriveResult  result  Its result.
	 */
	private fun publishDrive(request: PlacementDriveRequest, result: PlacementDriveResult) {
		val gestureData = request.gesture
		gestureData.result = result.evaluation
		gesture.preview = result.preview
		dragStatus.value.value = result.evaluation.status
		sceneState.value.drag = PlacementDragView(gestureData, result.evaluation, result.preview)
	}

	/**
	 * Publishes ghost crops and any collision or off-page notice for a landed placement evaluation.
	 *
	 * @param PlacementGesture    gestureData The frozen gesture.
	 * @param PlacementDragResult result      The evaluation that landed.
	 */
	private fun publishLanding(gestureData: PlacementGesture, result: PlacementDragResult) {
		val crops =
			gestureData.movers.mapNotNull { mover ->
				val crop = mover.crop ?: return@mapNotNull null
				GhostCrop(mover.tileId, crop, mover.trim, result.placementByTile.getValue(mover.tileId))
			}

		if (atlasPages.value != null && crops.isNotEmpty()) {
			sceneState.value.ghost = PlacementGhost(session.model.value.atlas, gestureData.pageHeight, crops)
		}

		if (result.overlappingTileIds.isNotEmpty()) {
			session.emitNotice("notice.uv.placement.overlap", NoticePlacement.NearCursor)
		} else if (result.offPageTileIds.isNotEmpty()) {
			session.emitNotice("notice.uv.placement.offPage", NoticePlacement.NearCursor)
		}
	}
}