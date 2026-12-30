package org.umamo.ui.workspace.spaces.uv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Which surface a UV editor's proportional radius belongs to.  The radius is in display texels, so it
 * means one thing per texel size: two pages of the same size share one, and a source layer keeps its own.
 *
 * @property Int     displayWidth  The shown surface's width in texels.
 * @property Int     displayHeight The shown surface's height in texels.
 * @property String? layerKey      The shown source layer, or null over an atlas page.
 */
internal data class UvRadiusSurfaceKey(
	val displayWidth: Int,
	val displayHeight: Int,
	val layerKey: String?,
)

/**
 * Holds a UV editor area's per-surface proportional influence radii in display texels, shared between its
 * header and body.  Each surface size keeps its own radius because the session's world-space radius is
 * unrelated to texel scale.  Not persisted.
 */
internal class UvProportionalRadii {
	private val radiusBySurface = HashMap<UvRadiusSurfaceKey, MutableState<Float?>>()

	/** The surface the area's body shows, or null while it shows none; written by the body. */
	var shownSurface by mutableStateOf<UvRadiusSurfaceKey?>(null)

	/**
	 * A surface's radius state, null until the gesture machinery or the header row seeds it from the
	 * surface's size, and the same state each time the surface is asked for.
	 *
	 * @param UvRadiusSurfaceKey surface The surface.
	 * @return MutableState<Float?> The surface's radius state.
	 */
	fun stateFor(surface: UvRadiusSurfaceKey): MutableState<Float?> = radiusBySurface.getOrPut(surface) { mutableStateOf(null) }
}

/**
 * The UV editor's proportional influence radius for the shown surface, in display (texel) units: null
 * until the gesture machinery seeds it from the surface's size (see [UvProportionalRadii]).
 *
 * @param UvProportionalRadii radii   The area's radii.
 * @param UvRadiusSurfaceKey  surface The shown surface.
 * @return MutableState<Float?> The surface's radius state, the same one each time the surface is shown.
 */
@Composable
internal fun rememberUvProportionalRadius(radii: UvProportionalRadii, surface: UvRadiusSurfaceKey): MutableState<Float?> =
	remember(radii, surface) { radii.stateFor(surface) }