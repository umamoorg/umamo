package org.umamo.ui.viewport.uv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshSelection
import org.umamo.edit.transform.UvEditFrame
import org.umamo.render.ViewportCamera
import org.umamo.ui.model.LocalPuppetRenderSync
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.hiddenPointerIcon
import org.umamo.ui.theme.selectionOverlayStyle
import org.umamo.ui.viewport.LocalAreaOverlays
import org.umamo.ui.viewport.LocalBrushSettings
import org.umamo.ui.viewport.gizmo.BrushStrokeController
import org.umamo.ui.viewport.gizmo.BrushStrokeEffects
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry
import org.umamo.ui.viewport.gizmo.ModalDriveEffect
import org.umamo.ui.viewport.gizmo.collectAxisLockChanges
import org.umamo.ui.viewport.gizmo.collectModalConfirmRequests
import org.umamo.ui.viewport.gizmo.meshMarquee
import org.umamo.ui.viewport.rememberShownBrush

/*
 * UV editor Edit-mode gizmo overlay wiring: state collection, guards, effect ordering, and chrome layer.
 * The wireframe itself is rendered by the render service from UvSceneOverlay.kt.
 * Parts: UvModalTransform.kt, UvEditModalTransform.kt, UvBrushTarget.kt, UvEditGizmoRequests.kt,
 * UvEditGizmoPointerInput.kt, UvEditGizmoSelection.kt, UvEditGizmoDraw.kt.
 */

/**
 * The UV editor's Edit-mode gizmo overlay over the texture underlay (an atlas page or source layer):
 * handles idle element selection, modal G / S / R, and brush strokes over texture coordinates.
 * Self-gates to Edit mode with a camera, complementing [UvObjectGizmoOverlay].
 *
 * @param String                       areaId                         The UV editor area this overlay covers.
 * @param EditorSession                session                        The session owning the selection and UV operator latch.
 * @param List<GizmoMeshGeometry>      geometries                     The shown meshes' display-space gizmo geometry.
 * @param UvEditFrame                  frame                          The shown surface's texel size and mapping to stored texture coordinates.
 * @param ViewportCamera?              camera                         The area camera; null hides the overlay.
 * @param Int                          widthPx                        The area width in pixels.
 * @param Int                          heightPx                       The area height in pixels.
 * @param State                        areaPointer                    Host-tracked pointer position so requests resolve even when the pointer loop is unmounted.
 * @param MutableState<Float?>         proportionalRadiusDisplayState Host-owned proportional radius in display (texel) units.
 * @param MutableState<MeshSelection?> circleStrokeState              Host-owned live circle stroke written per move and cleared on end.
 * @param Modifier                     modifier                       The layout modifier.
 */
@Composable
internal fun UvEditGizmoOverlay(
	areaId: String,
	session: EditorSession,
	geometries: List<GizmoMeshGeometry>,
	frame: UvEditFrame,
	camera: ViewportCamera?,
	widthPx: Int,
	heightPx: Int,
	areaPointer: State<Offset>,
	proportionalRadiusDisplayState: MutableState<Float?>,
	circleStrokeState: MutableState<MeshSelection?>,
	modifier: Modifier = Modifier,
) {
	val mode by session.mode.collectAsState()
	val activeOperator by session.activeUvOperator.collectAsState()
	val activeSelectTool by session.activeSelectTool.collectAsState()
	val armedBrush by session.armedBrush.collectAsState()
	// Held as State, not read here: the chrome reads them only while drawing a gesture this area owns.
	val axisConstraintState = session.axisConstraint.collectAsState()
	val proportionalEditState = session.proportionalEdit.collectAsState()
	val renderSync = LocalPuppetRenderSync.current
	val overlayColors = LocalUmamoColors.current
	val brushSettings = LocalBrushSettings.current

	if (mode != EditorMode.Edit || camera == null) {
		return
	}

	val overlayStyle = selectionOverlayStyle(overlayColors)

	// Keyed on areaId / session, so effects and callbacks read current values through these holders.
	val liveCamera = rememberUpdatedState(camera)
	val liveSize = rememberUpdatedState(IntSize(widthPx, heightPx))
	val liveGeometries = rememberUpdatedState(geometries)
	val liveFrame = rememberUpdatedState(frame)
	val liveRenderSync = rememberUpdatedState(renderSync)
	val liveRadiusState = rememberUpdatedState(proportionalRadiusDisplayState)
	val liveStrokeState = rememberUpdatedState(circleStrokeState)

	// Mounted above the empty-surface guard so commands still report a notice when nothing is editable.
	// Uses the host-tracked pointer since the overlay's own pointer loop is unmounted past that guard.
	val overlays = LocalAreaOverlays.current
	LaunchedEffect(session, areaId, overlays) {
		collectUvEditGizmoRequests(areaId, session, liveGeometries, liveFrame, liveCamera, liveSize, areaPointer, overlays)
	}

	if (geometries.isEmpty()) {
		// Drop latches or armed tools when nothing is editable so pan and zoom stay unlocked.
		LaunchedEffect(activeOperator, activeSelectTool, armedBrush) {
			dropUvEditLatchesWithNothingToEdit(areaId, session)
		}

		return
	}

	// The box-select and circle-select machinery over the shared session selection, one per area.  The live
	// stroke goes to the host, whose scene publish draws it over this area alone.
	val marquee =
		remember(areaId) {
			meshMarquee(session, brushSettings, { liveGeometries.value }, previewStroke = { stroke -> liveStrokeState.value.value = stroke })
		}

	// The element pick and box select, armed or not, one per area (see uvEditMeshPick).
	val meshPick = remember(areaId) { uvEditMeshPick(session, marquee, liveGeometries, liveFrame) }

	// The modal transform's commit side, one per area: the pointer loop and the collectors below keep the
	// instance they started with (see UvEditModalTransform).  Its gesture state is what the Box, the pointer
	// loop, and the chrome read.
	val modalTransform =
		remember(areaId) {
			UvEditModalTransform(areaId, session, liveRadiusState) { folded -> liveRenderSync.value?.previewModel(folded) }
		}
	val gesture = modalTransform.gesture

	// The drive's worker, alive exactly as long as the transform: each pointer event submits a drive and the
	// result publishes back on the UI thread (see ModalDriveWorker).
	ModalDriveEffect(modalTransform.drive)

	// The area's brush strokes, with a drive worker of their own.
	val brushStroke =
		remember(areaId) {
			val target =
				UvBrushTarget(
					session = session,
					shownGeometries = { liveGeometries.value },
					shownFrame = { liveFrame.value },
					renderSync = { liveRenderSync.value },
				)

			BrushStrokeController(areaId, session, brushSettings, target)
		}
	val shownBrush = rememberShownBrush(session, areaId)
	BrushStrokeEffects(session, brushStroke, shownBrush)

	// On unmount mid-gesture, dispose cancels the latch effect without running its teardown; abandon here
	// so the renderer does not stay on an uncommitted preview and no stale latch or gesture flag remains.
	DisposableEffect(modalTransform) {
		onDispose {
			if (modalTransform.abandon()) {
				liveRenderSync.value?.resync()
			}

			marquee.discard()
			meshPick.cancel()
		}
	}

	// Keyed on the area-owned tool so another area's re-arm does not interfere.  Backstop for tool switches
	// and unmounts where no signal fires.
	val ownedSelectTool = activeSelectTool?.takeIf { tool -> tool.areaId == areaId }
	LaunchedEffect(ownedSelectTool) {
		marquee.cancel()
		meshPick.cancel()
	}

	// The shell fires this for every Edit-mode select-gesture cancel so an
	// already-suspended collector resumes before the mouse release could commit a cancelled box.
	LaunchedEffect(session) {
		session.meshGestureCancelRequests.collect {
			marquee.cancel()
			meshPick.cancel()
		}
	}

	// Gated to the initiating area via the UV latch (mutually exclusive with mesh and object latches).
	LaunchedEffect(session) {
		collectModalConfirmRequests(session, { session.activeUvOperator.value?.areaId == areaId }) {
			modalTransform.confirm()
		}
	}

	// An axis lock toggled mid-gesture re-drives immediately so the lock displays and a confirm lands it.
	LaunchedEffect(session) {
		collectAxisLockChanges(session, modalTransform, liveCamera, liveSize)
	}

	// A proportional toggle or falloff change MID-GESTURE re-derives the capture's weights from its frozen
	// originals (the keyboard-side complement of the scroll resize).
	LaunchedEffect(session) {
		session.proportionalEdit.collect { state ->
			modalTransform.reapplyProportional(state)
		}
	}

	// Start or tear down the modal gesture when an operator latches/clears in this area.
	LaunchedEffect(activeOperator) {
		val operator = activeOperator?.takeIf { latched -> latched.areaId == areaId }

		if (operator != null) {
			modalTransform.begin(operator.kind, liveGeometries.value, session.meshSelection.value, liveFrame.value)
		} else {
			// Only resync if this overlay owned a gesture; bystander mounts/changes must not stomp another area's preview.
			if (modalTransform.end()) {
				liveRenderSync.value?.resync()
			}
		}
	}

	// clipToBounds: Canvas drawing is not clipped to the layout bounds by default, so chrome near an edge (the
	// HUD's axis line, the brush circle) would otherwise paint over the AreaHeader and neighboring areas.
	Box(
		modifier =
			modifier
				.fillMaxSize()
				.clipToBounds()
				.onGloballyPositioned { coordinates -> gesture.areaScreenOrigin = coordinates.positionOnScreen() },
	) {
		// The gesture chrome (band, affordances, modal HUD) in a layer of its own, which also takes the pointer:
		// it reads gesture.lastPointer, which updates on every pointer event (hover included), so this small
		// layer redraws per move and nothing else does.
		Canvas(
			modifier =
				Modifier
					.fillMaxSize()
					.graphicsLayer()
					.pointerInput(areaId) {
						uvEditGizmoPointerLoop(areaId, session, modalTransform, marquee, meshPick, brushStroke, liveCamera, liveSize)
					}
					// Hide the OS cursor while this area owns a modal transform or an armed select tool or brush.
					// Placed after pointerInput so toggling the modifier does not re-route Compose's hit path.
					.then(
						if (activeOperator?.areaId == areaId || ownedSelectTool != null || shownBrush != null) {
							Modifier.pointerHoverIcon(hiddenPointerIcon(), overrideDescendants = true)
						} else {
							Modifier
						},
					),
		) {
			drawUvEditGizmoChrome(
				marquee = marquee,
				gesture = gesture,
				ownedSelectTool = ownedSelectTool,
				shownBrush = shownBrush,
				brushStroke = brushStroke,
				brushSettings = brushSettings,
				hudOperator = activeOperator,
				axisConstraint = axisConstraintState,
				proportionalEdit = proportionalEditState,
				camera = camera,
				size = IntSize(widthPx, heightPx),
				style = overlayStyle,
				lineColor = overlayColors.viewportMarquee,
			)
		}
	}
}