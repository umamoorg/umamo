package org.umamo.ui.viewport

/**
 * A work-surface area's grid geometry, defining major spacing and subdivisions per major cell for drawing and
 * grid snapping (docs/format/UMA.md § 7.3 gridGeometry).  Scale is in world units on a 2D viewport and texels
 * on a UV editor.
 *
 * @property Float scale        The major grid line spacing, in world units on a 2D viewport and texels on a UV editor.
 * @property Int   subdivisions The minor lines per major cell (must be at least 1).
 */
data class GridConfig(
	val scale: Float = ViewportSettings.GRID_SCALE_DEFAULT.toFloat(),
	val subdivisions: Int = ViewportSettings.GRID_SUBDIVISIONS_DEFAULT,
) {
	/**
	 * The grid snap increment in the scale's unit, equal to the finest visible spacing (major / subdivisions), so
	 * Selection- and Cursor-to-Grid round to the minor grid lines the backdrop draws.  Subdivisions is
	 * clamped to at least 1 so the step is always a positive, finite value.
	 */
	val snapStep: Float
		get() = scale / subdivisions.coerceAtLeast(1)

	companion object {
		/**
		 * The application grid a surface follows before any setting is read: the bundled defaults of the pair of
		 * keys [ViewportSettings.gridScaleKey] and [ViewportSettings.gridSubdivisionsKey] name for it, so an area
		 * with no settings behind it shows the same grid a fresh install does.
		 *
		 * @param OverlaySurface surface The work surface.
		 * @return GridConfig The surface's default grid.
		 */
		fun applicationDefault(surface: OverlaySurface): GridConfig =
			when (surface) {
				OverlaySurface.Viewport2D -> GridConfig(ViewportSettings.GRID_SCALE_DEFAULT.toFloat(), ViewportSettings.GRID_SUBDIVISIONS_DEFAULT)
				OverlaySurface.UvEditor -> GridConfig(ViewportSettings.UV_GRID_SCALE_DEFAULT.toFloat(), ViewportSettings.UV_GRID_SUBDIVISIONS_DEFAULT)
			}
	}
}