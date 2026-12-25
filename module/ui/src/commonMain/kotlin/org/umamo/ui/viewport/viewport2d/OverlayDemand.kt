package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.ViewportOverlayState

/**
 * Tracks whether any 2D viewport area of a document shows an optional mesh overlay part (wireframe or vertex group
 * weights), so the shared overlay only derives and uploads it while at least one area needs it.  Each area still
 * controls whether it draws the part per frame via its own render options.  Updated on the UI thread by
 * [OverlayDemandPublisher] and read by the publish coroutine through [wanted].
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
 * Registers whether this 2D viewport area shows the overlay part selected by [isShown], withdrawing it on dispose.
 * Non-2D areas and null states never report demand.
 *
 * @param OverlayDemand         demand  The document's demand tracker for this overlay part.
 * @param String                areaId  The area id.
 * @param ViewportOverlayState? state   The area's overlay state, or null for none.
 * @param Function              isShown Returns whether [state] shows the part.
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