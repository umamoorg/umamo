package org.umamo.ui.viewport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import org.umamo.ui.rememberDoubleSetting
import org.umamo.ui.rememberIntSetting

/*
 * Per-area overlay settings and grid geometry for the 2D viewport and UV editor (docs/format/UMA.md § 7.3),
 * provided to overlays through LocalAreaOverlays.
 */

/**
 * The hosting area's overlay state, provided by the space body around its overlay stack; null outside an
 * area (a standalone shell, previews, tests), where every overlay shows.  Static: the instance is the
 * area's for its life and is never swapped, and its flags are Compose state, so a flip recomposes its readers.
 */
val LocalAreaOverlays = staticCompositionLocalOf<ViewportOverlayState?> { null }

/** Which work surface an overlay state belongs to; decides which overlays exist for it (a UV editor has no world axes). */
enum class OverlaySurface {
	Viewport2D,
	UvEditor,
}

/**
 * One area's overlay settings and grid geometry.  Drawing code reads [shows] so overlays respect [showOverlays]
 * without losing individual toggle values.
 *
 * @param OverlaySurface surface The work surface this state belongs to.
 */
class ViewportOverlayState(val surface: OverlaySurface) {
	/** The Show Overlays master: false hides every overlay of the area at once. */
	var showOverlays by mutableStateOf(true)

	/** The value of each setting the surface offers. */
	private val values: Map<OverlaySetting<*>, MutableState<Any>> = overlaySettingsFor(surface).associateWith { setting -> mutableStateOf(setting.default) }

	/**
	 * The area's own grid geometry, or null to follow the application's grid setting.
	 * Saved under `gridGeometry` (world units on a 2D viewport, texels on a UV editor).
	 */
	var gridGeometry by mutableStateOf<GridConfig?>(null)

	/**
	 * The application's grid for this surface as mirrored by [ApplicationGridMirror]; never saved.
	 */
	var applicationGrid by mutableStateOf(GridConfig.applicationDefault(surface))

	/** The grid this area draws and snaps to, preferring its own over the application's (see [gridOver]). */
	val grid: GridConfig
		get() = gridOver(applicationGrid)

	/**
	 * Whether every setting sits at its default and the grid follows the application: what a fresh area shows, and what
	 * a save writes as nothing.
	 */
	val isAtDefaults: Boolean
		get() = showOverlays && gridGeometry == null && values.all { (setting, held) -> held.value == setting.default }

	/**
	 * The area's value of a setting, or the setting's default where the surface does not offer it.
	 *
	 * @param OverlaySetting<Value> setting The setting.
	 * @return Value The value, a toggle's own and not its effect under the master (see [shows]).
	 */
	internal operator fun <Value : Any> get(setting: OverlaySetting<Value>): Value {
		// The map pairs each setting with a value of its own type: it is seeded from the setting's default, and set
		// takes no other type.
		@Suppress("UNCHECKED_CAST")
		return (values[setting]?.value ?: setting.default) as Value
	}

	/**
	 * Sets the area's value of a setting its surface offers.
	 *
	 * @param OverlaySetting<Value> setting The setting.
	 * @param Value                 value   The new value.
	 */
	internal operator fun <Value : Any> set(setting: OverlaySetting<Value>, value: Value) {
		val held = checkNotNull(values[setting]) { "$surface offers no overlay setting ${setting.key}" }
		held.value = value
	}

	/**
	 * Returns whether the area draws an overlay, checking its toggle under the master and false where the surface does not offer it.
	 *
	 * @param OverlayToggle toggle The overlay's toggle.
	 * @return Boolean Whether it draws.
	 */
	internal fun shows(toggle: OverlayToggle): Boolean = showOverlays && surface in toggle.surfaces && this[toggle]

	/**
	 * Flips a toggle, or does nothing where the surface does not offer it: a command reaches whichever area the pointer
	 * is over.
	 *
	 * @param OverlayToggle toggle The toggle.
	 */
	internal fun flip(toggle: OverlayToggle) {
		if (surface in toggle.surfaces) {
			this[toggle] = !this[toggle]
		}
	}

	/**
	 * The grid this area draws and snaps to over a given application grid: its own, else the application's,
	 * whole on both surfaces - a UV editor reads the scale as texels.
	 *
	 * @param GridConfig applicationGrid The application's grid for this surface.
	 * @return GridConfig The area's grid.
	 */
	fun gridOver(applicationGrid: GridConfig): GridConfig = gridGeometry ?: applicationGrid

	/**
	 * Returns every setting to its default and the grid to following the application.
	 */
	fun reset() {
		showOverlays = true
		gridGeometry = null

		for ((setting, held) in values) {
			held.value = setting.default
		}
	}
}

/**
 * The application's grid for a surface, read live from its pair of settings: viewport.grid.* for the 2D
 * viewport, viewport.uvGrid.* for the UV editor.  The one place the grid settings are read, so the mirror
 * and the publisher cannot disagree on which pair a surface follows.
 *
 * @param OverlaySurface surface The work surface.
 * @return GridConfig The current application grid for the surface.
 */
@Composable
fun rememberApplicationGrid(surface: OverlaySurface): GridConfig {
	val default = GridConfig.applicationDefault(surface)
	val gridScale by rememberDoubleSetting(ViewportSettings.gridScaleKey(surface), default.scale.toDouble())
	val gridSubdivisions by rememberIntSetting(ViewportSettings.gridSubdivisionsKey(surface), default.subdivisions)

	return GridConfig(gridScale.toFloat(), gridSubdivisions)
}

/**
 * Mirrors the application's grid settings for [state]'s surface into [state.applicationGrid] so readers
 * without a renderer still resolve the configured grid.
 *
 * @param ViewportOverlayState state The area's overlay state.
 */
@Composable
fun ApplicationGridMirror(state: ViewportOverlayState) {
	val applicationGrid = rememberApplicationGrid(state.surface)
	SideEffect {
		if (state.applicationGrid != applicationGrid) {
			state.applicationGrid = applicationGrid
		}
	}
}