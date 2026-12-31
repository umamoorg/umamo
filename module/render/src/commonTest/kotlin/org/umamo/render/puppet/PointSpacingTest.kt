package org.umamo.render.puppet

import org.umamo.runtime.model.LatticeDepth
import org.umamo.runtime.model.WarpLatticeLayout
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins how far apart a mesh's dotted points are said to sit: a grid by its closer direction, a mesh by what most of
 * its points have for a nearest neighbor, and only by the dotted points and the edges between them.
 */
class PointSpacingTest {
	/**
	 * A lattice of [layout] whose points sit [columnGap] apart along each row and [rowGap] apart along each column.
	 *
	 * @param WarpLatticeLayout layout    The layout.
	 * @param Float             columnGap The gap between neighbors along a row.
	 * @param Float             rowGap    The gap between neighbors along a column.
	 * @return FloatArray The points, interleaved.
	 */
	private fun gridPoints(layout: WarpLatticeLayout, columnGap: Float, rowGap: Float): FloatArray =
		FloatArray(layout.pointCount * 2) { componentIndex ->
			val pointIndex = componentIndex / 2

			if (componentIndex % 2 == 0) (pointIndex % layout.pointsPerRow) * columnGap else (pointIndex / layout.pointsPerRow) * rowGap
		}

	@Test
	fun aGridsSpacingIsItsCloserDirections() {
		val wide = WarpLatticeLayout(2, 4)
		assertEquals(10f, pointSpacing(gridPoints(wide, columnGap = 10f, rowGap = 50f), wide.edgeEndpoints, wide.pointCount), 1e-4f, "closer along the rows")

		val tall = WarpLatticeLayout(4, 2)
		assertEquals(10f, pointSpacing(gridPoints(tall, columnGap = 50f, rowGap = 10f), tall.edgeEndpoints, tall.pointCount), 1e-4f, "closer along the columns")

		val strip = WarpLatticeLayout(0, 3)
		assertEquals(10f, pointSpacing(gridPoints(strip, columnGap = 10f, rowGap = 50f), strip.edgeEndpoints, strip.pointCount), 1e-4f, "one row of points has the one direction")
	}

	/** Five points 10 apart in a row, then one 160 further on, joined in a chain. */
	@Test
	fun aLongEdgeOrAPinchedPairDoesNotStandForTheRest() {
		val chain = intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5)
		val points = floatArrayOf(0f, 0f, 10f, 0f, 20f, 0f, 30f, 0f, 40f, 0f, 200f, 0f)
		assertEquals(10f, pointSpacing(points, chain, 6), 1e-4f, "the one far point is not what most of them have for a neighbor")

		points[2] = 0f
		assertEquals(10f, pointSpacing(points, chain, 6), 1e-4f, "nor are the two points pulled onto each other")
	}

	/** A lattice of one row and four columns, its points 10 apart, turned about its first column. */
	@Test
	fun aFoldInDepthKeepsTheSpacing() {
		val layout = WarpLatticeLayout(1, 4)
		val folded = gridPoints(layout, columnGap = 0f, rowGap = 10f)
		val foldedDepth = LatticeDepth.PerPoint(FloatArray(layout.pointCount) { pointIndex -> (pointIndex % layout.pointsPerRow) * 10f })
		assertEquals(10f, pointSpacing(folded, layout.edgeEndpoints, layout.pointCount, foldedDepth), 1e-4f, "every column draws on the first and sits 10 behind the one before it")
		assertEquals(0f, pointSpacing(folded, layout.edgeEndpoints, layout.pointCount), 1e-4f, "with no depth to tell them apart they are in one place")

		val turned = gridPoints(layout, columnGap = 6f, rowGap = 10f)
		val turnedDepth = LatticeDepth.PerPoint(FloatArray(layout.pointCount) { pointIndex -> (pointIndex % layout.pointsPerRow) * 8f })
		assertEquals(10f, pointSpacing(turned, layout.edgeEndpoints, layout.pointCount, turnedDepth), 1e-4f, "part of the way round, the 6 across and the 8 back are 10 along the lattice")
	}

	@Test
	fun onlyTheDottedPointsAndTheEdgesBetweenThemCount() {
		// The third point sits 5 from the first and is not dotted, so the two dotted ones are 30 apart.
		val points = floatArrayOf(0f, 0f, 30f, 0f, 5f, 0f, 90f, 0f)
		assertEquals(30f, pointSpacing(points, intArrayOf(0, 1, 0, 2, 1, 2), 2), 1e-4f)
		assertEquals(Float.POSITIVE_INFINITY, pointSpacing(points, intArrayOf(0, 2, 1, 2), 2), "no edge joins the two dotted points")

		// Two joined points among six: the four no edge reaches outnumber them and still do not count.
		val scattered = floatArrayOf(0f, 0f, 30f, 0f, 5f, 0f, 90f, 0f, 7f, 7f, 9f, 9f)
		assertEquals(30f, pointSpacing(scattered, intArrayOf(0, 1), 6), 1e-4f, "a point no edge reaches has no neighbor, and is passed over")
		assertEquals(Float.POSITIVE_INFINITY, pointSpacing(points, intArrayOf(0, 1), 0), "and no dotted point at all has no spacing")
	}
}