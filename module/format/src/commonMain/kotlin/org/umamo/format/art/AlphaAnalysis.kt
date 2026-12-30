package org.umamo.format.art

/**
 * Default minimum alpha byte for a pixel to count as opaque.
 *
 * 1 keeps antialiased edge pixels inside the trimmed atlas bounds.  Callers wanting a tighter
 * silhouette (such as auto-meshing) pass a higher threshold.
 */
public const val DEFAULT_ALPHA_THRESHOLD: Int = 1

/**
 * Default Douglas-Peucker simplification tolerance for alpha contours, in pixels.
 *
 * 1.0 collapses 45-degree unit staircases (deviation sqrt(2)/2 ≈ 0.707 px) while staying within
 * one pixel of the mask boundary.  0 keeps exact lattice rings.
 */
public const val DEFAULT_CONTOUR_EPSILON: Float = 1.0f

/**
 * Opaque-region description of a raster: pixel-tight trimmed bounds, opaque pixel count, and
 * thresholded alpha-mask boundary contours.
 *
 * Plain class so equality stays by identity instead of deep-comparing contour point arrays.
 */
public class AlphaAnalysis(
	/** Raster-local pixel-tight opaque bounds; use [opaqueBoundsOnCanvas] for canvas space. */
	public val opaqueBounds: LayerBounds,
	/** Number of pixels whose alpha met the threshold. */
	public val opaquePixelCount: Int,
	/**
	 * Raster-local boundary contours: one per opaque island plus one per enclosed hole
	 * ([AlphaContour.isHole]).  Never empty, and contains at least one non-hole contour.
	 */
	public val contours: List<AlphaContour>,
) {
	/** Fraction of the trimmed bounds covered by opaque pixels, in 0.0..1.0. */
	public val boundsCoverage: Float
		get() = opaquePixelCount.toFloat() / (opaqueBounds.width.toFloat() * opaqueBounds.height.toFloat())
}

/**
 * One closed boundary loop of a thresholded alpha mask.
 *
 * Points are raster-local integer pixel-corner lattice coordinates (x in 0..width, y in 0..height,
 * y down): pixel (column, row) occupies [column, column+1] x [row, row+1].  Closure is implicit.
 * Walking the loop keeps opaque pixels on the right, so exact rings have positive shoelace area for
 * outer contours and negative for holes.  [isHole] is computed from the exact ring; do not
 * re-derive it from a simplified ring, which can self-intersect.
 *
 * Plain class so equality stays by identity instead of deep-comparing [points].
 */
public class AlphaContour(
	/** Flattened corner coordinates x0, y0, x1, y1, ...; the final point connects to the first. */
	public val points: IntArray,
	/** True when this loop encloses a transparent hole inside an opaque island. */
	public val isHole: Boolean,
)

/**
 * Computes raster-local trimmed bounds, opaque pixel count, and traced boundary contours for an
 * RGBA8888 straight-alpha raster.  Output is deterministic.
 *
 * Returns null only when no pixel meets [alphaThreshold].
 *
 * @param Int       width          Raster width in pixels; may be 0.
 * @param Int       height         Raster height in pixels; may be 0.
 * @param ByteArray rgba           RGBA8888 straight-alpha pixels, row-major from the top row.
 * @param Int       alphaThreshold Minimum alpha byte value (1..255) for a pixel to count as opaque.
 * @param Float     contourEpsilon Douglas-Peucker tolerance in pixels; 0 keeps exact lattice rings.
 * @return AlphaAnalysis? The raster-local opaque-region description, or null when nothing meets the threshold.
 */
public fun analyzeAlpha(
	width: Int,
	height: Int,
	rgba: ByteArray,
	alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
	contourEpsilon: Float = DEFAULT_CONTOUR_EPSILON,
): AlphaAnalysis? {
	require(width >= 0 && height >= 0) { "raster dimensions must be non-negative: $width x $height" }
	require(rgba.size.toLong() == width.toLong() * height.toLong() * 4L) {
		"rgba size ${rgba.size} does not match $width x $height x 4"
	}
	require(alphaThreshold in 1..255) {
		"alphaThreshold must be in 1..255 (0 marks everything opaque, 256 nothing): $alphaThreshold"
	}
	require(contourEpsilon >= 0f) { "contourEpsilon must be non-negative: $contourEpsilon" }

	// Bit-packed mask keeps memory manageable on large layers (8192^2 is ~8.4 MB packed vs 67 MB boolean).
	val pixelCount = width * height
	val maskWords = LongArray((pixelCount + 63) ushr 6)
	var opaquePixelCount = 0
	var minRow = Int.MAX_VALUE
	var maxRow = -1
	var minColumn = Int.MAX_VALUE
	var maxColumn = -1
	var pixelIndex = 0

	for (rowIndex in 0 until height) {
		for (columnIndex in 0 until width) {
			// Unsigned conversion: Byte is signed, so 128..255 would compare negative otherwise.
			val alpha = rgba[pixelIndex * 4 + 3].toInt() and 0xFF

			if (alpha >= alphaThreshold) {
				opaquePixelCount++
				maskWords[pixelIndex ushr 6] = maskWords[pixelIndex ushr 6] or (1L shl (pixelIndex and 63))

				if (rowIndex < minRow) {
					minRow = rowIndex
				}

				if (rowIndex > maxRow) {
					maxRow = rowIndex
				}

				if (columnIndex < minColumn) {
					minColumn = columnIndex
				}

				if (columnIndex > maxColumn) {
					maxColumn = columnIndex
				}
			}

			pixelIndex++
		}
	}

	if (opaquePixelCount == 0) {
		return null
	}

	val opaqueBounds =
		LayerBounds(
			left = minColumn,
			top = minRow,
			width = maxColumn - minColumn + 1,
			height = maxRow - minRow + 1,
		)
	val mask = AlphaMask(width, height, maskWords)
	val exactContours = traceAlphaContours(mask, opaqueBounds)
	val contours =
		if (contourEpsilon > 0f) {
			exactContours.map { contour ->
				// Reuse the original contour object when simplification dropped nothing.
				val simplifiedPoints = simplifyClosedRing(contour.points, contourEpsilon)

				if (simplifiedPoints === contour.points) {
					contour
				} else {
					AlphaContour(simplifiedPoints, contour.isHole)
				}
			}
		} else {
			exactContours
		}

	return AlphaAnalysis(opaqueBounds, opaquePixelCount, contours)
}

/**
 * Analyzes this layer raster's opaque region.  See the positional [analyzeAlpha] for the full
 * contract.
 *
 * @param Int   alphaThreshold Minimum alpha byte value (1..255) for a pixel to count as opaque.
 * @param Float contourEpsilon Douglas-Peucker tolerance in pixels; 0 keeps exact lattice rings.
 * @return AlphaAnalysis? The opaque-region description, or null when nothing meets the threshold.
 */
public fun LayerRaster.analyzeAlpha(
	alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
	contourEpsilon: Float = DEFAULT_CONTOUR_EPSILON,
): AlphaAnalysis? = analyzeAlpha(width, height, rgba, alphaThreshold, contourEpsilon)

/**
 * Analyzes this layer's opaque region from its stored raster pixels, ignoring compositing
 * properties (opacity, visibility, blend mode, and channel mask).
 *
 * Results are raster-local; use [opaqueBoundsOnCanvas] with [SourceLayer.bounds] for canvas space.
 *
 * @param Int   alphaThreshold Minimum alpha byte value (1..255) for a pixel to count as opaque.
 * @param Float contourEpsilon Douglas-Peucker tolerance in pixels; 0 keeps exact lattice rings.
 * @return AlphaAnalysis? The opaque-region description, or null when nothing meets the threshold.
 */
public fun SourceLayer.analyzeAlpha(
	alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
	contourEpsilon: Float = DEFAULT_CONTOUR_EPSILON,
): AlphaAnalysis? = raster.analyzeAlpha(alphaThreshold, contourEpsilon)

/**
 * Converts the raster-local trimmed bounds to source-canvas space by offsetting with the
 * layer's canvas position ([SourceLayer.bounds] left/top).
 *
 * @param LayerBounds layerBounds The layer's position on the source canvas.
 * @return LayerBounds The trimmed opaque bounds in source-canvas space.
 */
public fun AlphaAnalysis.opaqueBoundsOnCanvas(layerBounds: LayerBounds): LayerBounds =
	LayerBounds(
		left = layerBounds.left + opaqueBounds.left,
		top = layerBounds.top + opaqueBounds.top,
		width = opaqueBounds.width,
		height = opaqueBounds.height,
	)