package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.umamo.edit.AdjustableOperation
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.TargetShape
import org.umamo.edit.transform.brushArmedIn
import org.umamo.render.ViewportCamera
import org.umamo.ui.transform.ElementEditStage
import org.umamo.ui.transform.runToShape
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.gizmo.editableGeometryOrNotice
import org.umamo.ui.viewport.gizmo.handleSelectLinkedRequest

/**
 * Collects the keymap commands the Edit overlay executes for its area: Select Linked, Alt+Q switch
 * object, Rip, the Shift+S snaps, and To Shape.  Area gating runs before the empty-geometry notice so
 * an empty-geometry request answers once from the asking area.
 *
 * @param String                         areaId           The overlay's area.
 * @param EditorSession                  session          The session whose request flows to collect.
 * @param PuppetViewportService          service          The render service (the Alt+Q pick).
 * @param State<List<EditOwnerGeometry>> geometries       The session owners' live geometry.
 * @param State<ElementEditStage>        stage            The stage [geometries] were captured at.
 * @param State<ViewportCamera>          camera           The area camera.
 * @param State<IntSize>                 size             The area size in pixels.
 * @param State<Offset>                  areaPointer      Where the pointer last was in the area, tracked by the host.
 * @param Function                       onOverlapRequest Opens the overlap-picker popup for an Alt+Q over 2+ stacked candidates.
 * @param ViewportOverlayState?          overlays         The area's overlay state, or null in a standalone shell.
 */
internal suspend fun collectEditGizmoRequests(
	areaId: String,
	session: EditorSession,
	service: PuppetViewportService,
	geometries: State<List<EditOwnerGeometry>>,
	stage: State<ElementEditStage>,
	camera: State<ViewportCamera>,
	size: State<IntSize>,
	areaPointer: State<Offset>,
	onOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
	overlays: ViewportOverlayState?,
) {
	coroutineScope {
		// Select Linked (L / Ctrl+L).
		launch {
			session.selectLinkedRequests.collect { request ->
				if (request.areaId != areaId) {
					return@collect
				}

				val editable = editableGeometryOrNotice(session, geometries.value, "notice.edit.noEditableGeometry") ?: return@collect
				// The flood starts where a click at the pointer would land, so it takes what faces away as the area does.
				val pick = overlays.backFacingPick()
				handleSelectLinkedRequest(
					session,
					editable.map { geometry -> geometry.gizmoFor(pick) },
					request.fromSelection,
					areaPointer.value,
					camera.value,
					size.value,
				)
			}
		}
		// Alt+Q: needs only the pointer, so it still works when geometry is empty.
		launch {
			session.switchObjectRequests.collect { requestedAreaId ->
				if (requestedAreaId != areaId) {
					return@collect
				}

				handleSwitchEditOwnerRequest(session, service, areaId, areaPointer.value, onOverlapRequest)
			}
		}
		// Rip (V): duplicate covered vertices, re-point pointer-side triangles, auto-grab.
		launch {
			session.ripRequests.collect { requestedAreaId ->
				if (requestedAreaId != areaId) {
					return@collect
				}

				val editable = editableGeometryOrNotice(session, geometries.value, "notice.edit.noEditableGeometry") ?: return@collect
				handleRipRequest(session, editable.filterIsInstance<EditMeshGeometry>(), areaId, areaPointer.value, camera.value, size.value)
			}
		}
		// Area-gated so only one viewport commits the model snap.
		launch {
			session.snapRequests.collect { request ->
				if (request.areaId != areaId) {
					return@collect
				}

				val editable = editableGeometryOrNotice(session, geometries.value, "notice.edit.noEditableGeometry") ?: return@collect
				handleEditSnapRequest(session, editable, stage.value, request.kind, (overlays?.grid ?: GridConfig()).snapStep)
			}
		}
		// To Shape over the selected points, area-gated so one viewport commits it.
		launch {
			session.toShapeRequests.collect { request ->
				if (request.areaId != areaId) {
					return@collect
				}

				val editable = editableGeometryOrNotice(session, geometries.value, "notice.edit.noEditableGeometry") ?: return@collect
				handleToShapeRequest(session, editable, stage.value, request.shape, areaId)
			}
		}
	}
}

/**
 * Puts down a brush armed in [areaId] while nothing the session edits is drawn, with the notice the requests answer
 * with.  The overlay that would paint with it is not mounted then, so an armed brush would only keep the wheel from
 * zooming.
 *
 * @param String        areaId  The overlay's area.
 * @param EditorSession session The session holding the brush.
 */
internal fun putDownBrushWithNothingToEdit(areaId: String, session: EditorSession) {
	if (!session.brushArmedIn(areaId)) {
		return
	}

	session.clearBrush()
	session.emitNotice("notice.edit.noEditableGeometry", NoticePlacement.NearCursor)
}

/**
 * Runs a To Shape over [geometries] ([runToShape]), handing it the overlay's owners as plain world geometry and their
 * topologies.
 *
 * @param EditorSession           session    The session owning the selection and the commits.
 * @param List<EditOwnerGeometry> geometries The session owners' live geometry.
 * @param ElementEditStage        stage      Where [geometries] were captured.
 * @param TargetShape             shape      The surface the command named.
 * @param String                  areaId     The viewport that executes, where the strip shows.
 * @return AdjustableOperation? The registered record, or null when nothing was recorded.
 */
internal fun handleToShapeRequest(
	session: EditorSession,
	geometries: List<EditOwnerGeometry>,
	stage: ElementEditStage,
	shape: TargetShape,
	areaId: String,
): AdjustableOperation? =
	runToShape(
		session,
		geometries.map { geometry -> geometry.worldGeometry },
		geometries.associate { geometry -> geometry.owner to geometry.topology },
		stage,
		shape,
		areaId,
	)