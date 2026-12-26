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
 * What the 2D viewport and the UV editor draw OVER the rigger's art, per area: ViewportOverlayColors.kt
 * holds the colors those overlays draw in, OverlayCatalog.kt declares the settings an area has for them, and
 * this file holds an area's values of those settings and the grid geometry it draws and snaps to.  The state
 * is an area's (two viewports may show different overlays and different grids, as in Blender), parked on the
 * hosting AreaScope by the space body, written into the document's editor state as the `overlays` member of
 * the area block's `viewport` or `uv` member (docs/format/UMA.md § 7.3), and read by the overlays themselves
 * through LocalAreaOverlays.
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
 * One area's overlay settings and grid: the Show Overlays master, a value for each setting its surface offers
 * ([overlaySettingsFor]), and the grid geometry the area draws and snaps to.  The master gates every overlay's EFFECT
 * while leaving each toggle as the rigger set it, so switching it back on restores the set they had (Blender's overlays
 * toggle).  What draws asks [shows], never a toggle's own value, so nothing downstream has to know a master exists.
 * The grid is the area's own once edited, else the application's, resolved through [grid].
 *
 * @param OverlaySurface surface The work surface this state belongs to.
 */
class ViewportOverlayState(val surface: OverlaySurface) {
	/** The Show Overlays master: false hides every overlay of the area at once. */
	var showOverlays by mutableStateOf(true)

	/** The value of each setting the surface offers. */
	private val values: Map<OverlaySetting<*>, MutableState<Any>> = overlaySettingsFor(surface).associateWith { setting -> mutableStateOf(setting.default) }

	/**
	 * The area's own grid geometry, or null while the area follows the application's grid for its surface (the
	 * viewport.grid.* setting on a 2D viewport, viewport.uvGrid.* on a UV editor).  The first edit of a grid field
	 * in the overlays popover gives the area its own; the reset beside the fields takes it back.  Saved as the
	 * `gridGeometry` key on both surfaces: the scale is world units on a 2D viewport and texels on a UV editor, one
	 * grid model read in each surface's unit.
	 */
	var gridGeometry by mutableStateOf<GridConfig?>(null)

	/**
	 * The application's grid for this surface as [ApplicationGridMirror] last mirrored it from the settings;
	 * never saved.  Mirrored here so every reader of the area - the snap handlers, the hovered-area commands,
	 * the popover's fields - resolves the one grid the renderer draws through [grid] without reaching for the
	 * settings themselves.  Seeded with the surface's bundled default, so an area with no mirror behind it
	 * shows the grid a fresh install does.
	 */
	var applicationGrid by mutableStateOf(GridConfig.applicationDefault(surface))

	/** The grid this area draws and snaps to: its own over the application's (see [gridOver]). */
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
	 * Whether the area draws an overlay: its toggle under the master, and false where the surface does not offer it.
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
 * Keeps [state]'s mirror of the application's grid current from the settings of its surface, for the area's
 * readers that resolve its grid through [ViewportOverlayState.grid]: the popover's fields, the snap commands,
 * and the gizmo overlays' snap handlers.  Mounted by the space body that owns the state, with or without a
 * renderer behind the area, so a platform with no render host resolves the setting too and never the
 * built-in default.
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