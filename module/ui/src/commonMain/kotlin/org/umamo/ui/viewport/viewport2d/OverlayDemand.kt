package org.umamo.ui.viewport.viewport2d

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.umamo.ui.viewport.OverlaySurface
import org.umamo.ui.viewport.OverlayToggle
import org.umamo.ui.viewport.ViewportOverlayState

/**
 * Tracks which overlays any 2D viewport area of a document shows, so what an overlay needs is derived and uploaded only
 * while at least one area shows it.  Each area still controls whether it draws the overlay per frame via its own render
 * options.  Updated on the UI thread by [OverlayDemandPublisher] and read by the publish coroutines through [wanted].
 */
internal class OverlayDemand {
	private val shownByArea = HashMap<String, Set<OverlayToggle>>()
	private val shownAnywhere = MutableStateFlow<Set<OverlayToggle>>(emptySet())

	/**
	 * Whether any registered area shows an overlay, now and as that changes.
	 *
	 * @param OverlayToggle toggle The overlay's toggle.
	 * @return Flow<Boolean> The current answer, then each change of it.
	 */
	fun wanted(toggle: OverlayToggle): Flow<Boolean> = shownAnywhere.map { shown -> toggle in shown }.distinctUntilChanged()

	/**
	 * Records the overlays one area shows.
	 *
	 * @param String             areaId The area.
	 * @param Set<OverlayToggle> shown  The overlays it shows.
	 */
	fun set(areaId: String, shown: Set<OverlayToggle>) {
		shownByArea[areaId] = shown
		shownAnywhere.value = shownByArea.values.flatten().toSet()
	}

	/**
	 * Drops one area (it died or switched space).
	 *
	 * @param String areaId The area.
	 */
	fun remove(areaId: String) {
		shownByArea.remove(areaId)
		shownAnywhere.value = shownByArea.values.flatten().toSet()
	}
}

/**
 * Reports the overlays this 2D viewport area shows, withdrawing them on dispose.  Non-2D areas and null states report
 * none.
 *
 * @param OverlayDemand         demand The document's demand tracker.
 * @param String                areaId The area id.
 * @param ViewportOverlayState? state  The area's overlay state, or null for none.
 */
@Composable
internal fun OverlayDemandPublisher(demand: OverlayDemand, areaId: String, state: ViewportOverlayState?) {
	val shown =
		if (state?.surface == OverlaySurface.Viewport2D) {
			OverlayToggle.entries.filter { toggle -> state.shows(toggle) }.toSet()
		} else {
			emptySet()
		}
	LaunchedEffect(demand, areaId, shown) {
		demand.set(areaId, shown)
	}
	DisposableEffect(demand, areaId) {
		onDispose { demand.remove(areaId) }
	}
}