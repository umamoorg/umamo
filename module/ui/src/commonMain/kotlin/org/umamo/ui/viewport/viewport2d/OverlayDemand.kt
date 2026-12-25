package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.ViewportOverlayState

/**
 * Which 2D viewport areas of one document show one optional part of the mesh overlay - the wireframe, or the vertex
 * group weights - reduced to the one fact the overlay publish needs: whether any does.  The mesh overlay is one value
 * for every area, so that part is derived and uploaded while at least one area shows it and not at all otherwise;
 * each area then draws it or not per frame through its own render options.  Written from the UI thread by
 * [OverlayDemandPublisher], read by the publish coroutine through [wanted].
 */
internal class OverlayDemand {
	private val wantingAreas = HashSet<String>()

	/** Whether any registered area shows it. */
	val wanted: StateFlow<Boolean>
		field = MutableStateFlow(false)

	/**
	 * Records whether one area shows it.
	 *
	 * @param String  areaId The area.
	 * @param Boolean wanted Whether the area shows it.
	 */
	fun set(areaId: String, wanted: Boolean) {
		if (wanted) {
			wantingAreas.add(areaId)
		} else {
			wantingAreas.remove(areaId)
		}

		this.wanted.value = wantingAreas.isNotEmpty()
	}

	/**
	 * Drops one area (it died or switched space).
	 *
	 * @param String areaId The area.
	 */
	fun remove(areaId: String) {
		set(areaId, false)
	}
}

/**
 * Keeps [demand] told whether this area shows its part of the mesh overlay: the effective flag [isShown] reads off
 * the area's overlay state (the row under the Show Overlays master), re-sent on a flip, and withdrawn as the area
 * leaves.  Only a 2D viewport counts, as only it draws these; a null state (a standalone shell) shows neither, both
 * rows' default being off.
 *
 * @param OverlayDemand         demand  The document's demand register for the part.
 * @param String                areaId  The area.
 * @param ViewportOverlayState? state   The area's overlay state, or null for none.
 * @param Function              isShown Whether a state shows the part.
 */
@Composable
internal fun OverlayDemandPublisher(demand: OverlayDemand, areaId: String, state: ViewportOverlayState?, isShown: (ViewportOverlayState) -> Boolean) {
	val wanted = state != null && state.surface == OverlaySurface.Viewport2D && isShown(state)
	LaunchedEffect(demand, areaId, wanted) {
		demand.set(areaId, wanted)
	}
	DisposableEffect(demand, areaId) {
		onDispose { demand.remove(areaId) }
	}
}