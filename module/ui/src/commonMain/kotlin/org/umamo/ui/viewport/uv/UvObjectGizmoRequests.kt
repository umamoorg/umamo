package org.umamo.ui.viewport.uv

import androidx.compose.runtime.State
import kotlinx.coroutines.CoroutineDispatcher
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.transform.UvEditFrame
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.ViewportOverlayState
import org.umamo.ui.viewport.gizmo.GizmoMeshGeometry

/**
 * Collects Shift+S snap requests dispatched to this UV area in Object mode.  Mutable inputs are read from
 * their State holders per request so each snap sees the document left by the previous one.
 *
 * @param String                         areaId            The overlay's area.
 * @param EditorSession                  session           The session whose request flow to collect.
 * @param State<UvPlacementSurface?>     surface           The shown atlas page, or null over a source layer.
 * @param State<List<GizmoMeshGeometry>> geometries        The shown islands' display geometry.
 * @param State<UvEditFrame>             frame             The shown surface's frame.
 * @param ViewportOverlayState?          overlays          The area's overlay state, whose grid a grid snap rounds to; null (no
 *                                                         area state) rounds to the UV editor's built-in grid.
 * @param CoroutineDispatcher            computeDispatcher Where a snap decodes the tiles' art, off the UI thread.
 */
internal suspend fun collectUvObjectGizmoRequests(
	areaId: String,
	session: EditorSession,
	surface: State<UvPlacementSurface?>,
	geometries: State<List<GizmoMeshGeometry>>,
	frame: State<UvEditFrame>,
	overlays: ViewportOverlayState?,
	computeDispatcher: CoroutineDispatcher,
) {
	session.uvSnapRequests.collect { request ->
		if (session.mode.value != EditorMode.Object || request.areaId != areaId) {
			return@collect
		}

		handleUvObjectSnapRequest(
			session = session,
			surface = surface.value,
			geometries = geometries.value,
			frame = frame.value,
			kind = request.kind,
			grid = overlays?.grid ?: GridConfig.applicationDefault(OverlaySurface.UvEditor),
			computeDispatcher = computeDispatcher,
		)
	}
}