package org.umamo.render

/**
 * Colors of the viewport grid backdrop as 0..1 linear RGB triples, plus a UV scene's surround,
 * border color, and border width.  Stored as plain floats so `:render` has no UI dependency.
 * [Classic] provides a neutral grey default.
 *
 * @property Float backgroundRed   Red of the flat canvas fill.
 * @property Float backgroundGreen Green of the flat canvas fill.
 * @property Float backgroundBlue  Blue of the flat canvas fill.
 * @property Float majorRed        Red of the major grid line.
 * @property Float majorGreen      Green of the major grid line.
 * @property Float majorBlue       Blue of the major grid line.
 * @property Float minorRed        Red of the minor (subdivision) grid line.
 * @property Float minorGreen      Green of the minor grid line.
 * @property Float minorBlue       Blue of the minor grid line.
 * @property Float surroundRed     Red of what a UV scene paints outside its shown surface (the panel
 *                                 behind the page); the canvas fill by default.
 * @property Float surroundGreen   Green of the surround.
 * @property Float surroundBlue    Blue of the surround.
 * @property Float frameRed        Red of the border a UV scene draws around its shown surface; the major
 *                                 line color by default.
 * @property Float frameGreen      Green of the border.
 * @property Float frameBlue       Blue of the border.
 * @property Float frameWidthPx    The border's width in display pixels; the renderer scales it by the
 *                                 render scale, as it does the grid lines.
 */
data class GridColors(
	val backgroundRed: Float,
	val backgroundGreen: Float,
	val backgroundBlue: Float,
	val majorRed: Float,
	val majorGreen: Float,
	val majorBlue: Float,
	val minorRed: Float,
	val minorGreen: Float,
	val minorBlue: Float,
	val surroundRed: Float = backgroundRed,
	val surroundGreen: Float = backgroundGreen,
	val surroundBlue: Float = backgroundBlue,
	val frameRed: Float = majorRed,
	val frameGreen: Float = majorGreen,
	val frameBlue: Float = majorBlue,
	val frameWidthPx: Float = 1f,
) {
	/**
	 * Returns a copy with major and minor lines set to the background color, keeping surround and frame.
	 *
	 * @return GridColors The flat variant.
	 */
	fun withoutLines(): GridColors =
		copy(
			majorRed = backgroundRed,
			majorGreen = backgroundGreen,
			majorBlue = backgroundBlue,
			minorRed = backgroundRed,
			minorGreen = backgroundGreen,
			minorBlue = backgroundBlue,
		)

	companion object {
		/** A neutral dark-grey grid. */
		val Classic: GridColors =
			GridColors(
				0.204f,
				0.204f,
				0.204f,
				0.317f,
				0.317f,
				0.317f,
				0.270f,
				0.270f,
				0.270f,
			)
	}
}

/**
 * World-axis colors as 0..1 linear RGB triples: X (horizontal), Z (vertical, up), and Y (depth,
 * used by depth-rotation chrome).  Stored as plain floats so `:render` has no UI dependency.
 *
 * @property Float xRed   Red of the horizontal X axis line.
 * @property Float xGreen Green of the horizontal X axis line.
 * @property Float xBlue  Blue of the horizontal X axis line.
 * @property Float zRed   Red of the vertical Z axis line.
 * @property Float zGreen Green of the vertical Z axis line.
 * @property Float zBlue  Blue of the vertical Z axis line.
 * @property Float yRed   Red of the Y (depth) axis.
 * @property Float yGreen Green of the Y (depth) axis.
 * @property Float yBlue  Blue of the Y (depth) axis.
 */
data class WorldAxisColors(
	val xRed: Float,
	val xGreen: Float,
	val xBlue: Float,
	val zRed: Float,
	val zGreen: Float,
	val zBlue: Float,
	val yRed: Float,
	val yGreen: Float,
	val yBlue: Float,
) {
	companion object {
		/** Muted red X, blue Z, and green Y axis colors. */
		val Classic: WorldAxisColors = WorldAxisColors(0.84f, 0.31f, 0.36f, 0.31f, 0.44f, 0.85f, 0.47f, 0.71f, 0.27f)
	}
}