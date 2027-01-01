package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.UvSnapKind
import org.umamo.edit.transform.UvEditFrame
import org.umamo.edit.transform.brushArmedIn
import org.umamo.edit.transform.mirrorSelectedUvs
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry
import org.umamo.ui.viewport.gizmo.editableGeometryOrNotice
import org.umamo.ui.viewport.gizmo.handleSelectLinkedRequest

/**
 * Collects UV Edit keymap requests (Mirror U/V, Select Linked, and Shift+S snaps) for [areaId].
 * Only the dispatched area executes each request, reading changing inputs through State holders.
 *
 * @param String                         areaId      The overlay's area.
 * @param EditorSession                  session     The session whose request flows to collect.
 * @param State<List<GizmoMeshGeometry>> geometries  The shown meshes' display geometry.
 * @param State<UvEditFrame>             frame       The shown surface's frame.
 * @param State<ViewportCamera>          camera      The area camera.
 * @param State<IntSize>                 size        The area size in pixels.
 * @param State<Offset>                  areaPointer Where the pointer last was in the area, tracked by the host.
 * @param ViewportOverlayState?          overlays    The area's overlay state for grid snaps, or null for the default grid.
 */
internal suspend fun collectUvEditGizmoRequests(
	areaId: String,
	session: EditorSession,
	geometries: State<List<GizmoMeshGeometry>>,
	frame: State<UvEditFrame>,
	camera: State<ViewportCamera>,
	size: State<IntSize>,
	areaPointer: State<Offset>,
	overlays: ViewportOverlayState?,
) {
	coroutineScope {
		// Mirror routes through the overlay because the reflection axis depends on the shown surface.
		launch {
			session.uvMirrorRequests.collect { request ->
				if (session.mode.value != EditorMode.Edit || request.areaId != areaId) {
					return@collect
				}

				val editable = editableGeometryOrNotice(session, geometries.value, "notice.uv.noEditableGeometry") ?: return@collect
				session.mirrorSelectedUvs(request.mirrorU, frame.value.asUvFrame(), editable.mapNotNullTo(HashSet()) { geometry -> geometry.drawableId })
			}
		}
		// UV islands match topology islands because UVs share vertex indices.
		launch {
			session.selectLinkedRequests.collect { request ->
				if (session.mode.value != EditorMode.Edit || request.areaId != areaId) {
					return@collect
				}

				val editable = editableGeometryOrNotice(session, geometries.value, "notice.uv.noEditableGeometry") ?: return@collect
				handleSelectLinkedRequest(session, editable, request.fromSelection, areaPointer.value, camera.value, size.value)
			}
		}
		launch {
			session.uvSnapRequests.collect { request ->
				if (session.mode.value != EditorMode.Edit || request.areaId != areaId) {
					return@collect
				}

				val editable =
					if (request.kind.readsShownMeshes()) {
						editableGeometryOrNotice(session, geometries.value, "notice.uv.noEditableGeometry") ?: return@collect
					} else {
						geometries.value
					}
				handleUvSnapRequest(session, editable, frame.value, request.kind, overlays?.grid ?: GridConfig.applicationDefault(OverlaySurface.UvEditor))
			}
		}
	}
}

/**
 * Whether a snap reads the shown meshes, so has nothing to act on over a surface holding none of them.  The
 * cursor-to-pixels and cursor-to-grid snaps round the UV cursor over the shown surface alone.
 *
 * @return Boolean True when the snap needs the shown meshes.
 */
private fun UvSnapKind.readsShownMeshes(): Boolean =
	when (this) {
		UvSnapKind.CursorToPixels, UvSnapKind.CursorToGrid -> false

		UvSnapKind.CursorToSelected,
		UvSnapKind.SelectionToPixels,
		UvSnapKind.SelectionToCursor,
		UvSnapKind.SelectionToCursorOffset,
		UvSnapKind.SelectionToGrid,
		-> true
	}

/**
 * Drops a UV operator latched in [areaId], or a select tool or brush armed there, while the area's surface holds none
 * of the edit's meshes, with the notice the requests answer with.  The overlay parts that would resolve them
 * are not mounted over such a surface, so left in place they would hold the area's pan and zoom off until
 * Escape.
 *
 * @param String        areaId  The overlay's area.
 * @param EditorSession session The session owning the latches.
 */
internal fun dropUvEditLatchesWithNothingToEdit(areaId: String, session: EditorSession) {
	if (session.mode.value != EditorMode.Edit) {
		return
	}

	val operatorHere = session.activeUvOperator.value?.areaId == areaId
	val toolHere = session.activeSelectTool.value?.areaId == areaId
	val brushHere = session.brushArmedIn(areaId)

	if (!operatorHere && !toolHere && !brushHere) {
		return
	}

	if (operatorHere) {
		session.clearUvOperator()
	}

	if (toolHere) {
		session.clearSelectTool()
	}

	if (brushHere) {
		session.clearBrush()
	}

	session.emitNotice("notice.uv.noEditableGeometry", NoticePlacement.NearCursor)
}