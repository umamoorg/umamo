package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.selectsObjects
import org.umamo.ui.viewport.GridConfig
import org.umamo.ui.viewport.ObjectPickCandidate
import org.umamo.ui.viewport.PuppetViewportService
import org.umamo.ui.viewport.ViewportOverlayState

/**
 * Collects the keymap commands the whole-object overlay executes for its area: the Shift+S snaps over the selected
 * items in Object mode and over the posed bones in Pose mode, and Alt+Q while bones are posed, which switches to the
 * lattice or bone under the pointer.  Only the pointer's own area executes, since every open 2D viewport collects
 * the same flows and an ungated request would run once per viewport.
 *
 * Runs until its caller's effect is cancelled.
 *
 * @param String                areaId                 The overlay's area.
 * @param EditorSession         session                The session whose request flows to collect.
 * @param PuppetViewportService service                The render service (the deformer and art picks Alt+Q reads).
 * @param ViewportOverlayState? overlays               The area's overlay state, whose grid a grid snap rounds to; null (no
 *                                                     area state, a standalone shell) rounds to the built-in grid.
 * @param State<Offset>         areaPointer            Where the pointer last was in this area, tracked by the host.
 * @param Function              onSwitchOverlapRequest Opens the overlap picker for an Alt+Q over 2+ stacked deformers.
 */
internal suspend fun collectObjectGizmoRequests(
	areaId: String,
	session: EditorSession,
	service: PuppetViewportService,
	overlays: ViewportOverlayState?,
	areaPointer: State<Offset>,
	onSwitchOverlapRequest: (Offset, List<ObjectPickCandidate>) -> Unit,
) {
	coroutineScope {
		launch {
			session.snapRequests.collect { request ->
				// Whole objects are what this overlay's modes select: Object mode's items, and the bones Pose mode
				// poses.  A posed lattice's points are the element overlay's.
				if (!session.selectsObjects || request.areaId != areaId) {
					return@collect
				}

				handleObjectSnapRequest(session, request.kind, (overlays?.grid ?: GridConfig()).snapStep)
			}
		}
		// Alt+Q while bones are posed: the element overlay, which runs it over a posed lattice, is not composed, so
		// this one does.  Object mode has no owner to switch, so the request is left alone there.
		launch {
			session.switchObjectRequests.collect { requestedAreaId ->
				if (session.mode.value != EditorMode.Pose || requestedAreaId != areaId) {
					return@collect
				}

				handleSwitchEditOwnerRequest(session, service, areaId, areaPointer.value, onSwitchOverlapRequest)
			}
		}
	}
}