package org.umamo.ui.workspace

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/**
 * The shell's hovered-surface tracker, or null outside an editor shell (previews, tests).  Every leaf
 * stamps it; the shell's command tables resolve it at dispatch through CommandRouting.
 */
internal val LocalHoveredSurfaceTracker = staticCompositionLocalOf<HoveredSurfaceTracker?> { null }

/**
 * An editor surface, pairing a workspace-leaf area id with its current [SpaceKind]: the one the pointer last touched,
 * or the one a toolbar button belongs to and passes to its command.
 *
 * @property String    areaId The leaf's area id.
 * @property SpaceKind kind   The space kind that leaf hosts.
 */
internal data class HoveredSurface(val areaId: String, val kind: SpaceKind)

/**
 * Tracks the last-touched editor surface across the shell.
 *
 * Read [lastTouched] at dispatch time only; it is a non-reactive var.  Leaving an area does not clear
 * it, so shortcuts keep working over menus and bars, while closing an area calls [releaseArea] and
 * switching its space calls [restampKind].
 *
 * [lastTouchedStripHost] and [lastTouchedViewport] keep the last strip host and 2D viewport for
 * document-wide operations and Export Image.  [observedKind] is the sole reactive read, exposing only
 * the kind so composition code (such as the status bar) cannot gate overlays on an active area id.
 */
internal class HoveredSurfaceTracker {
	/** The surface the pointer last touched, or null before any was touched (or after that area died). */
	var lastTouched: HoveredSurface? = null
		set(value) {
			field = value
			observedKind = value?.kind
		}

	/**
	 * The kind of [lastTouched] as snapshot state for display chrome.  Updated only through [lastTouched].
	 */
	var observedKind: SpaceKind? by mutableStateOf(null)
		private set

	/**
	 * The strip-hosting surface the pointer last touched, or null before any was (or after it died or
	 * stopped hosting a strip).
	 */
	var lastTouchedStripHost: HoveredSurface? = null

	/**
	 * The 2D viewport the pointer last touched, or null before any was (or after it died or stopped hosting
	 * a 2D viewport).
	 */
	var lastTouchedViewport: HoveredSurface? = null

	/**
	 * Releases [areaId]'s kind-specific claims (strip host and last viewport) when its space changes.
	 *
	 * @param String areaId The leaf whose space changed.
	 */
	fun releaseKindClaims(areaId: String) {
		if (lastTouchedStripHost?.areaId == areaId) {
			lastTouchedStripHost = null
		}

		if (lastTouchedViewport?.areaId == areaId) {
			lastTouchedViewport = null
		}
	}

	/**
	 * Takes up the kind-specific claims [stamp]'s kind makes, as a pointer event over that area does.
	 *
	 * @param HoveredSurface stamp The surface the pointer is over.
	 */
	fun claimKind(stamp: HoveredSurface) {
		if (stamp.kind.hostsOperationStrip) {
			lastTouchedStripHost = stamp
		}

		if (stamp.kind == SpaceKind.Viewport2D) {
			lastTouchedViewport = stamp
		}
	}

	/**
	 * Re-stamps [areaId] under [kind] if it is currently the last-touched surface, and updates
	 * kind-specific claims.
	 *
	 * @param String    areaId The leaf whose space changed.
	 * @param SpaceKind kind   The space that leaf hosts now.
	 */
	fun restampKind(areaId: String, kind: SpaceKind) {
		val current = lastTouched

		if (current == null || current.areaId != areaId || current.kind == kind) {
			return
		}

		val stamp = HoveredSurface(areaId, kind)
		lastTouched = stamp
		claimKind(stamp)
	}

	/**
	 * Releases [areaId]'s pointer claims if it holds any, leaving other areas' stamps intact.
	 *
	 * @param String areaId The disposing leaf's area id.
	 */
	fun releaseArea(areaId: String) {
		if (lastTouched?.areaId == areaId) {
			lastTouched = null
		}

		if (lastTouchedStripHost?.areaId == areaId) {
			lastTouchedStripHost = null
		}

		if (lastTouchedViewport?.areaId == areaId) {
			lastTouchedViewport = null
		}
	}
}

/**
 * Stamps [tracker] with this node's area on pointer events in the Initial pass without consuming them.
 * Exit events are ignored to preserve the last-touched area.
 *
 * @param HoveredSurfaceTracker? tracker The shell's tracker, or null outside a shell (previews, tests).
 * @param String                 areaId  The hosting leaf's area id.
 * @param SpaceKind              kind    The space that leaf currently hosts.
 * @return Modifier This modifier with the observer attached, or unchanged when there is no tracker.
 * @warning [kind] must stay in the pointerInput key set so changing an area's space type updates the stamp.
 */
internal fun Modifier.stampsHoveredSurface(tracker: HoveredSurfaceTracker?, areaId: String, kind: SpaceKind): Modifier {
	if (tracker == null) {
		return this
	}

	return pointerInput(tracker, areaId, kind) {
		val stamp = HoveredSurface(areaId, kind)
		awaitPointerEventScope {
			while (true) {
				val event = awaitPointerEvent(PointerEventPass.Initial)

				// Every pointer move over every leaf reaches here, so re-stamping an unchanged value would
				// be the common case; compare first and leave the field alone when nothing moved areas.
				if (event.type != PointerEventType.Exit && tracker.lastTouched != stamp) {
					tracker.lastTouched = stamp
					tracker.claimKind(stamp)
				}
			}
		}
	}
}