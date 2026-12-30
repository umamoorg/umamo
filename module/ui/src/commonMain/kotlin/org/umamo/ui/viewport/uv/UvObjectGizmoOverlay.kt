package org.umamo.ui.viewport.uv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.transform.UvEditFrame
import org.umamo.render.ViewportCamera
import org.umamo.ui.model.LocalSessionAtlasPages
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.hiddenPointerIcon
import org.umamo.ui.theme.selectionOverlayStyle
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.ViewportColorSetting
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry
import org.umamo.ui.viewport.gizmo.LocalModalDriveDispatcher
import org.umamo.ui.viewport.gizmo.ModalDriveEffect
import org.umamo.ui.viewport.gizmo.collectAxisLockChanges
import org.umamo.ui.viewport.gizmo.collectModalConfirmRequests
import org.umamo.ui.viewport.rememberViewportColor

/*
 * The UV editor's Object-mode gizmo overlay.  This file is the wiring: what the overlay collects, its guard,
 * what it holds per area and for how long, the effects in the order they launch, and the chrome layer it
 * draws.  The islands and the placement drag's preview are the render service's, drawn into the area's frame
 * from the scene the host publishes (UvSceneOverlay.kt).  Its parts:
 *   - UvModalTransform.kt: the commit side both UV overlays share (the latch ownership rule, cancel, end,
 *     abandon).
 *   - UvPlacementModalTransform.kt: this overlay's placement gesture over the shown atlas page (the
 *     off-thread capture, drive, confirm, the landing's ghost crops and notices) - the ModalTransformTarget
 *     the pointer loop hands a gesture's events to.
 *   - UvObjectGizmoSelection.kt: the marquee and the click pick over whole islands.
 *   - UvObjectGizmoPointerInput.kt: the pointer loop (placement gesture, idle pick and box).
 *   - UvObjectGizmoDraw.kt: the gesture chrome.
 *   - UvPlacementDraw.kt: the collision outlines.
 *   - UvPlacementScene.kt: the drag's and the landing's share of the area's scene, which the gesture writes.
 * The placement model and its evaluation are in UvPlacementGesture.kt, the strip registration in
 * UvPlacementAdjust.kt, and the UV cursor helpers both overlays use in UvCursorOverlay.kt.
 */

/**
 * The UV editor's Object-mode gizmo overlay, complementing [UvEditGizmoOverlay].  In Pose mode neither
 * mounts.  Routes island picking into the shared session selection, and over an atlas page runs the
 * placement gesture (G / S / R) as one undo step.  Posed from the frame camera so it stays aligned with
 * the GL image during pan and zoom.
 *
 * @param String                             areaId                   The UV editor area this overlay covers.
 * @param EditorSession                      session                  The session owning object selection, model, and latches.
 * @param List<GizmoMeshGeometry>            geometries               The shown islands' display-space gizmo geometry.
 * @param UvIslandPickController             islandPick               The shown surface's island picker.
 * @param UvEditFrame                        frame                    The shown surface's texel size and mapping to stored texture coordinates.
 * @param ViewportCamera?                    camera                   The displayed frame's camera; null hides the overlay.
 * @param Int                                widthPx                  The area width in pixels.
 * @param Int                                heightPx                 The area height in pixels.
 * @param UvPlacementSurface?                placementSurface         The atlas page and source-art store, or null over a source layer.
 * @param MutableState<PlacementDragStatus?> placementDragStatusState Host-owned drag readout updated per pointer frame.
 * @param UvPlacementSceneState              placementSceneState      Host-owned placement scene written per drive and at landing.
 * @param Function                           onOverlapRequest         Opens the overlap picker for an Alt click with 2+ candidates.
 * @param Modifier                           modifier                 The layout modifier.
 */
@Composable
internal fun UvObjectGizmoOverlay(
	areaId: String,
	session: EditorSession,
	geometries: List<GizmoMeshGeometry>,
	islandPick: UvIslandPickController,
	frame: UvEditFrame,
	camera: ViewportCamera?,
	widthPx: Int,
	heightPx: Int,
	placementSurface: UvPlacementSurface?,
	placementDragStatusState: MutableState<PlacementDragStatus?>,
	placementSceneState: UvPlacementSceneState,
	onOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
	modifier: Modifier = Modifier,
) {
	val mode by session.mode.collectAsState()

	// Object mode only: Edit mode mounts the Edit sibling, and the UV editor is view-only in Pose mode.
	if (mode != EditorMode.Object || camera == null) {
		return
	}

	val activeOperator by session.activeUvOperator.collectAsState()
	// Held as State, not read here: the HUD reads it only while drawing a gesture this area owns.
	val axisConstraintState = session.axisConstraint.collectAsState()
	val committedModel by session.model.collectAsState()
	val sessionAtlasPages = LocalSessionAtlasPages.current
	val warningColor = rememberViewportColor(ViewportColorSetting.Warning)
	val overlayColors = LocalUmamoColors.current
	val overlayStyle = selectionOverlayStyle(overlayColors)

	// Live values the areaId-keyed pointer loop, the per-area holders, and the latch effect read, so a
	// pan / resize / shown-surface change mid-gesture is seen without re-keying.
	val liveCamera = rememberUpdatedState(camera)
	val liveSize = rememberUpdatedState(IntSize(widthPx, heightPx))
	val liveGeometries = rememberUpdatedState(geometries)
	val liveIslandPick = rememberUpdatedState(islandPick)
	val liveFrame = rememberUpdatedState(frame)
	val liveSurface = rememberUpdatedState(placementSurface)
	val liveAtlasPages = rememberUpdatedState(sessionAtlasPages)
	val liveDragStatus = rememberUpdatedState(placementDragStatusState)
	val liveSceneState = rememberUpdatedState(placementSceneState)
	// The host's overlap callback closes over its render service, which can change while the area lives.
	val liveOverlapRequest = rememberUpdatedState(onOverlapRequest)

	// The placement gesture's commit side, one per area: the pointer loop and the collectors below keep the
	// instance they started with (see UvPlacementModalTransform).  Its gesture state is what the Box, the
	// pointer loop, and the chrome read.
	val modalTransform = remember(areaId) { UvPlacementModalTransform(areaId, session, liveAtlasPages, liveDragStatus, liveSceneState) }
	// The placement capture builds on the drive dispatcher too, so whatever holds the drive holds the build.
	val driveDispatcher = LocalModalDriveDispatcher.current
	val gesture = modalTransform.gesture

	// The drive's worker, alive exactly as long as the transform: each pointer event submits a drive and the
	// result publishes back on the UI thread (see ModalDriveWorker).
	ModalDriveEffect(modalTransform.drive)

	// A committed move's crops linger at their new spots while its atlas is the committed one; an undo or a
	// newer commit takes them down here.  When its pages have landed is the engine's call, and a resolver that
	// never publishes (no page resolver at all) never gets a ghost.
	val ghost = placementSceneState.ghost
	val committedAtlas = committedModel.atlas
	LaunchedEffect(ghost, committedAtlas) {
		if (ghost != null && activePlacementGhost(ghost, committedAtlas) == null) {
			modalTransform.dismissGhost()
		}
	}

	// The box machinery over whole islands, one per area (see uvObjectMarquee).
	val marquee = remember(areaId) { uvObjectMarquee(session, liveGeometries) }

	// The idle click-pick / un-armed box flow bound to the island domain, one per area (see uvObjectPick).
	val objectPick =
		remember(areaId) {
			uvObjectPick(session, marquee, liveIslandPick, liveFrame, liveCamera, liveSize) { position, candidates ->
				liveOverlapRequest.value(position, candidates)
			}
		}

	// On unmount mid-gesture, dispose cancels the latch effect without running its teardown; clear the
	// latch, scene, ghost, and any in-flight box here so nothing stale survives.
	DisposableEffect(modalTransform) {
		onDispose {
			marquee.discard()
			objectPick.cancel()
			modalTransform.abandon()
			modalTransform.dismissGhost()
		}
	}

	// Abandon any in-flight box on select-gesture cancel without touching the selection.
	// The gesture-active flag routes Escape here before the Object-mode selection-clear branch.
	LaunchedEffect(session) {
		session.meshGestureCancelRequests.collect {
			marquee.cancel()
			objectPick.cancel()
		}
	}

	// Gated to the initiating area via the UV latch; Edit overlay is unmounted in Object mode.
	LaunchedEffect(session) {
		collectModalConfirmRequests(session, { session.activeUvOperator.value?.areaId == areaId }) {
			modalTransform.confirm()
		}
	}

	// An axis lock toggled mid-gesture re-drives immediately so the lock displays and a confirm lands it.
	LaunchedEffect(session) {
		collectAxisLockChanges(session, modalTransform, liveCamera, liveSize)
	}

	// The Shift+S snaps in Object mode (the pie and the header's snap menu), gated to this area: they move or
	// read placed art tiles on the shown page, decoding their art on the drive dispatcher like the capture.
	val areaOverlays = LocalAreaOverlays.current
	LaunchedEffect(session, areaId, areaOverlays) {
		collectUvObjectGizmoRequests(areaId, session, liveSurface, liveGeometries, liveFrame, areaOverlays, driveDispatcher)
	}

	// Start the placement gesture as a UV operator latches IN THIS AREA; tear it down (clearing the host's
	// readout) as it clears.  The capture builds off-thread (see UvPlacementModalTransform.begin) from the
	// surface, the shown geometry, the selection, and the frame as they are when the effect runs.
	LaunchedEffect(activeOperator) {
		val operator = activeOperator?.takeIf { latched -> latched.areaId == areaId }

		if (operator == null) {
			modalTransform.end()
		} else {
			modalTransform.begin(operator, liveSurface.value, liveGeometries.value, session.selection.value, liveFrame.value, driveDispatcher)
		}
	}

	val ownsGesture = activeOperator?.areaId == areaId
	Box(
		modifier =
			modifier
				.fillMaxSize()
				.onGloballyPositioned { coordinates -> gesture.areaScreenOrigin = coordinates.positionOnScreen() }
				.pointerInput(areaId) {
					uvObjectGizmoPointerLoop(areaId, session, modalTransform, objectPick, liveCamera, liveSize)
				}
				// Hide the OS cursor while this area owns a placement gesture.
				// Placed after pointerInput so toggling the modifier does not re-route Compose's hit path.
				.then(
					if (ownsGesture) {
						Modifier.pointerHoverIcon(hiddenPointerIcon(), overrideDescendants = true)
					} else {
						Modifier
					},
				),
	) {
		// The chrome (the collision outlines, the rubber band, the modal HUD) in a small layer of its own: it reads
		// the pointer and the drive's result in the draw phase, so a move redraws this layer and nothing else.
		Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
			val capture = gesture.capture
			drawPlacementCollisions(capture, capture?.result, warningColor, camera, IntSize(widthPx, heightPx))
			drawUvObjectGizmoChrome(
				marquee = marquee,
				gesture = gesture,
				owned = ownsGesture,
				axisConstraint = axisConstraintState,
				camera = camera,
				size = IntSize(widthPx, heightPx),
				style = overlayStyle,
				lineColor = overlayColors.viewportMarquee,
			)
		}
	}
}