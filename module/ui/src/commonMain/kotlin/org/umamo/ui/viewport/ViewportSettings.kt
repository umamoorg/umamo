package org.umamo.ui.viewport

import org.umamo.edit.BrushKind

/**
 * Settings keys and fallback defaults for viewport interaction, chrome visibility, grids, and rendering
 * toggles.  Overlay colors live in [ViewportColorSetting].  Defaults mirror `defaultSettings.json`.  A brush's and
 * Circle select's have no copy here: [brushSettingsOf] and [circleSelectSizeOf] read the bundled ones.
 */
internal object ViewportSettings {
	const val ZOOM_STEP_KEY = "viewport.zoomStepPercent"
	const val ZOOM_STEP_COARSE_KEY = "viewport.zoomStepCoarsePercent"
	const val ZOOM_STEP_SCALES_KEY = "viewport.zoomStepScales"
	const val GRID_SCALE_KEY = "viewport.grid.scale"
	const val GRID_SUBDIVISIONS_KEY = "viewport.grid.subdivisions"
	const val UV_GRID_SCALE_KEY = "viewport.uvGrid.scale"
	const val UV_GRID_SUBDIVISIONS_KEY = "viewport.uvGrid.subdivisions"
	const val SUPERSAMPLE_KEY = "viewport.rendering.supersample"
	const val SUPERSAMPLE_WHILE_RESIZING_KEY = "viewport.rendering.supersampleWhileResizing"
	const val CIRCLE_SELECT_SIZE_KEY = "viewport.circleSelect.size"
	const val SHOW_TOOLBAR_KEY = "viewport.showToolbar"
	const val SHOW_SIDEBAR_KEY = "viewport.showSidebar"

	const val ZOOM_STEP_DEFAULT = 1.0
	const val ZOOM_STEP_COARSE_DEFAULT = 5.0

	/** Both steps grow with the zoom; off keeps them the same at every zoom. */
	const val ZOOM_STEP_SCALES_DEFAULT = true

	/** Default supersampling state; off renders at 1x. */
	const val SUPERSAMPLE_DEFAULT = true

	/** Keeps supersampling active while an area is being resized. */
	const val SUPERSAMPLE_WHILE_RESIZING_DEFAULT = true

	/** The 2D viewport's grid: 100 world units per major cell, 10 minor lines each. */
	const val GRID_SCALE_DEFAULT = 100.0
	const val GRID_SUBDIVISIONS_DEFAULT = 10

	/** The UV editor grid: 256 texels per major cell, 8 minor lines each. */
	const val UV_GRID_SCALE_DEFAULT = 256.0
	const val UV_GRID_SUBDIVISIONS_DEFAULT = 8

	const val SHOW_TOOLBAR_DEFAULT = true
	const val SHOW_SIDEBAR_DEFAULT = true

	/** Commit clamp for zoom-step percentage preferences (0.1% to 100% per notch). */
	val ZOOM_STEP_RANGE = 0.1f..100f

	/** The commit clamp for the grid major spacing (world units on a 2D viewport, texels on a UV editor): 1 up to 100000, so the grid stays finite. */
	val GRID_SCALE_RANGE = 1f..100_000f

	/** The commit clamp for the grid subdivision count: 1 (no minor lines) up to 100 per major cell. */
	val GRID_SUBDIVISIONS_RANGE = 1..100

	/** The commit clamp for a brush's size and Circle select's: the radius of the ring, in screen pixels. */
	val BRUSH_SIZE_RANGE = 5f..500f

	/** How much one wheel notch or key press changes the size, in screen pixels. */
	const val BRUSH_SIZE_STEP = 8f

	/** The commit clamp for a brush's strength, from no effect to its full effect. */
	val BRUSH_STRENGTH_RANGE = 0f..1f

	/** How much one wheel notch changes a brush's strength. */
	const val BRUSH_STRENGTH_STEP = 0.05f

	/**
	 * The key of the application grid scale a surface follows: the 2D viewport's world-unit pair or the UV
	 * editor's texel pair.
	 *
	 * @param OverlaySurface surface The work surface.
	 * @return String The settings key.
	 */
	fun gridScaleKey(surface: OverlaySurface): String =
		when (surface) {
			OverlaySurface.Viewport2D -> GRID_SCALE_KEY
			OverlaySurface.UvEditor -> UV_GRID_SCALE_KEY
		}

	/**
	 * The key of the application grid subdivision count a surface follows.
	 *
	 * @param OverlaySurface surface The work surface.
	 * @return String The settings key.
	 */
	fun gridSubdivisionsKey(surface: OverlaySurface): String =
		when (surface) {
			OverlaySurface.Viewport2D -> GRID_SUBDIVISIONS_KEY
			OverlaySurface.UvEditor -> UV_GRID_SUBDIVISIONS_KEY
		}

	/**
	 * The key one of [brush]'s settings is stored under.
	 *
	 * @param BrushKind brush   The brush.
	 * @param String    setting The setting's own name, such as `size`.
	 * @return String The settings key.
	 */
	fun brushKey(brush: BrushKind, setting: String): String {
		val brushName =
			when (brush) {
				BrushKind.Grab -> "grab"
				BrushKind.Push -> "push"
				BrushKind.Smooth -> "smooth"
				BrushKind.Pinch -> "pinch"
			}

		return "viewport.brush.$brushName.$setting"
	}
}