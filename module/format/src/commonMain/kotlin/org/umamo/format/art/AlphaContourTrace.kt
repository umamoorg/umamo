package org.umamo.format.art

/**
 * Bit-packed row-major opacity mask; out-of-range coordinates read as transparent.
 *
 * @param Int       width  Mask width in pixels.
 * @param Int       height Mask height in pixels.
 * @param LongArray words  Packed bits at bit index (rowIndex * width + columnIndex).
 */
internal class AlphaMask(
	val width: Int,
	val height: Int,
	private val words: LongArray,
) {
	/**
	 * Whether the pixel at the given coordinates is opaque; out-of-range is transparent.
	 *
	 * @param Int columnIndex Pixel column, any value.
	 * @param Int rowIndex    Pixel row, any value.
	 * @return Boolean True when in range and the mask bit is set.
	 */
	fun isOpaque(columnIndex: Int, rowIndex: Int): Boolean {
		if (columnIndex < 0 || columnIndex >= width || rowIndex < 0 || rowIndex >= height) {
			return false
		}

		val pixelIndex = rowIndex * width + columnIndex

		return (words[pixelIndex ushr 6] and (1L shl (pixelIndex and 63))) != 0L
	}
}

/** Growable flat (x, y) IntArray accumulator for contour tracing. */
private class ContourPointBuffer {
	private var storage = IntArray(INITIAL_CAPACITY)
	private var size = 0

	/**
	 * Appends one point.
	 *
	 * @param Int x Lattice corner x.
	 * @param Int y Lattice corner y.
	 */
	fun add(x: Int, y: Int) {
		if (size + 2 > storage.size) {
			storage = storage.copyOf(storage.size * 2)
		}

		storage[size] = x
		storage[size + 1] = y
		size += 2
	}

	/**
	 * The accumulated points as a right-sized flat array.
	 *
	 * @return IntArray The points, in a copy sized to fit.
	 */
	fun toArray(): IntArray = storage.copyOf(size)

	private companion object {
		const val INITIAL_CAPACITY = 32
	}
}

/**
 * Twice the signed shoelace area of a closed flat-point ring (y-down).
 *
 * Outer contours are positive, holes are negative, and all contours of a mask sum to twice the
 * opaque pixel count.  Uses Long to avoid overflow on full-canvas rings.
 *
 * @param IntArray points Flattened x0, y0, x1, y1, ... ring; last point connects to the first.
 * @return Long Twice the signed area.
 */
internal fun signedAreaTwice(points: IntArray): Long {
	var doubledArea = 0L
	val pointCount = points.size / 2

	for (pointIndex in 0 until pointCount) {
		val nextIndex = if (pointIndex + 1 == pointCount) 0 else pointIndex + 1
		val x = points[pointIndex * 2].toLong()
		val y = points[pointIndex * 2 + 1].toLong()
		val nextX = points[nextIndex * 2].toLong()
		val nextY = points[nextIndex * 2 + 1].toLong()
		doubledArea += x * nextY - nextX * y
	}

	return doubledArea
}

/**
 * Traces all closed boundary contours (outer boundaries and holes) as exact pixel-corner lattice
 * rings in deterministic row-major discovery order.
 *
 * Every loop contains at least one eastward north edge (opaque below, transparent above), so
 * marking walked north edges discovers each loop once.
 *
 * @param AlphaMask   mask         The thresholded pixel mask; must contain at least one opaque pixel.
 * @param LayerBounds opaqueBounds The pixel-tight trimmed bounds of the mask's opaque pixels.
 * @return List The traced contours; never empty, at least one non-hole.
 */
internal fun traceAlphaContours(mask: AlphaMask, opaqueBounds: LayerBounds): List<AlphaContour> {
	val contours = mutableListOf<AlphaContour>()
	// Bit per pixel marking whether its north edge has been walked.
	val northEdgeVisited = LongArray(((mask.width * mask.height) + 63) ushr 6)

	for (rowIndex in opaqueBounds.top until opaqueBounds.top + opaqueBounds.height) {
		for (columnIndex in opaqueBounds.left until opaqueBounds.left + opaqueBounds.width) {
			if (!mask.isOpaque(columnIndex, rowIndex)) {
				continue
			}

			if (mask.isOpaque(columnIndex, rowIndex - 1)) {
				continue
			}

			val edgeIndex = rowIndex * mask.width + columnIndex

			if ((northEdgeVisited[edgeIndex ushr 6] and (1L shl (edgeIndex and 63))) != 0L) {
				continue
			}

			contours.add(traceLoop(mask, northEdgeVisited, columnIndex, rowIndex))
		}
	}

	return contours
}

/**
 * Walks one closed boundary loop eastward from the north edge of the given opaque pixel, keeping
 * opaque pixels on the right (y-down).
 *
 * Stops when returning to the starting directed edge, since a weakly simple loop can revisit the
 * start corner with a different heading.
 *
 * @param AlphaMask mask             The thresholded pixel mask.
 * @param LongArray northEdgeVisited Bit per pixel, set here for every eastward edge walked.
 * @param Int       startColumn      Column of the opaque pixel whose north edge starts the loop.
 * @param Int       startRow         Row of the opaque pixel whose north edge starts the loop.
 * @return AlphaContour The traced ring.
 */
private fun traceLoop(
	mask: AlphaMask,
	northEdgeVisited: LongArray,
	startColumn: Int,
	startRow: Int,
): AlphaContour {
	val points = ContourPointBuffer()
	var cornerX = startColumn
	var cornerY = startRow
	var headingX = 1
	var headingY = 0
	// The start corner is always a turn vertex; earlier pixels on the same north edge would have
	// been discovered first in row-major order.
	points.add(cornerX, cornerY)

	while (true) {
		if (headingX == 1) {
			// Eastward edges have the opaque pixel below (cornerX, cornerY).
			val edgeIndex = cornerY * mask.width + cornerX
			northEdgeVisited[edgeIndex ushr 6] = northEdgeVisited[edgeIndex ushr 6] or (1L shl (edgeIndex and 63))
		}

		cornerX += headingX
		cornerY += headingY
		// Flanking pixels ahead; division operands are always -2 or 0, so truncation is exact.
		val leftOpaque =
			mask.isOpaque(
				cornerX + (headingX + headingY - 1) / 2,
				cornerY + (headingY - headingX - 1) / 2,
			)
		val rightOpaque =
			mask.isOpaque(
				cornerX + (headingX - headingY - 1) / 2,
				cornerY + (headingY + headingX - 1) / 2,
			)
		val newHeadingX: Int
		val newHeadingY: Int

		if (leftOpaque && rightOpaque) {
			// Turn left.
			newHeadingX = headingY
			newHeadingY = -headingX
		} else if (rightOpaque) {
			// Straight on.
			newHeadingX = headingX
			newHeadingY = headingY
		} else {
			// Both clear, or diagonal saddle: turn right so diagonal-only contact separates.
			newHeadingX = -headingY
			newHeadingY = headingX
		}

		if (cornerX == startColumn && cornerY == startRow && newHeadingX == 1 && newHeadingY == 0) {
			break
		}

		if (newHeadingX != headingX || newHeadingY != headingY) {
			points.add(cornerX, cornerY)
		}

		headingX = newHeadingX
		headingY = newHeadingY
	}

	val ring = points.toArray()

	return AlphaContour(ring, isHole = signedAreaTwice(ring) < 0L)
}