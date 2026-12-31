package org.umamo.render.pick

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies what a brush of one circle or many touches: points by distance, edges anywhere along them, faces by their center. */
class CirclePickTest {
	// A square of side 10 as two triangles, and its five edges in the order the assertions name them.
	private val positions = floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f, 10f, 10f)
	private val triangleIndices = intArrayOf(0, 1, 2, 1, 3, 2)
	private val edgeEndpoints = intArrayOf(0, 1, 1, 2, 0, 2, 1, 3, 2, 3)

	/** One circle covers points by distance, edges by overlap, and faces by their center. */
	@Test
	fun oneCirclePerDomain() {
		val atVertexOne = CircleRegion(floatArrayOf(10f, 0f, 6f))
		assertEquals(setOf(1), verticesInCircles(positions, atVertexOne))
		assertEquals(setOf(0, 1, 3), edgesInCircles(positions, edgeEndpoints, atVertexOne), "every edge that ends there")
		assertEquals(setOf(0), facesInCircles(positions, triangleIndices, 3, CircleRegion(floatArrayOf(3.3f, 3.3f, 3f))), "a face by its center, though its corners are outside")
		assertEquals(setOf(0), facesInCircles(positions, intArrayOf(0, 1, 3, 2), 4, CircleRegion(floatArrayOf(5f, 5f, 1f))), "and a cell by the mean of its four")
		assertEquals(setOf(0), edgesInCircles(positions, edgeEndpoints, CircleRegion(floatArrayOf(5f, -2f, 3f))), "an edge touched between its ends")
		assertEquals(emptySet(), verticesInCircles(positions, CircleRegion(floatArrayOf(-150f, 100f, 10f))))
	}

	/** The rim belongs to the circle, and no circles cover nothing. */
	@Test
	fun theRimIsCoveredAndNothingIsNot() {
		assertTrue(CircleRegion(floatArrayOf(0f, 0f, 5f)).contains(3f, 4f))
		assertFalse(CircleRegion(floatArrayOf(0f, 0f, 5f)).contains(3f, 4.01f))
		assertTrue(CircleRegion(floatArrayOf(0f, 0f, 5f)).touches(-9f, 5f, 9f, 5f))
		assertFalse(CircleRegion(floatArrayOf()).contains(0f, 0f))
		assertFalse(CircleRegion(floatArrayOf()).touches(-1f, 0f, 1f, 0f))
	}

	/** An edge or a face that names a missing vertex, and a point that is nowhere, are skipped. */
	@Test
	fun brokenElementsAreSkipped() {
		val everything = CircleRegion(floatArrayOf(5f, 5f, 100f))
		assertEquals(setOf(1), edgesInCircles(positions, intArrayOf(0, 9, 0, 1), everything))
		assertEquals(setOf(1), facesInCircles(positions, intArrayOf(0, 1, 9, 0, 1, 2), 3, everything))
		assertEquals(setOf(1), verticesInCircles(floatArrayOf(Float.NaN, 0f, 1f, 1f), everything))
	}

	/** Many circles touch exactly what each of them touches alone, along a stroke and scattered alike. */
	@Test
	fun manyCirclesTouchWhatEachTouchesAlone() {
		val random = Random(20)

		repeat(60) { round ->
			val cloud = FloatArray(2 * 120) { random.nextFloat() * 200f - 100f }
			val edges = IntArray(2 * 150) { random.nextInt(120) }
			val faces = IntArray(3 * 90) { random.nextInt(120) }
			val circleCount = random.nextInt(1, 40)
			val isStroke = round % 2 == 0
			val stepX = random.nextFloat() * 12f - 6f
			val stepY = random.nextFloat() * 12f - 6f
			val circles =
				List(circleCount) { circleIndex ->
					if (isStroke) {
						floatArrayOf(-80f + stepX * circleIndex, 60f + stepY * circleIndex, 2f + round * 0.2f)
					} else {
						floatArrayOf(random.nextFloat() * 240f - 120f, random.nextFloat() * 240f - 120f, random.nextFloat() * 15f)
					}
				}
			val region = CircleRegion(circles.flatMap { circle -> circle.toList() }.toFloatArray())

			// Measured from every circle in turn, with none of the region's shortcuts.
			fun covered(x: Float, y: Float): Boolean = circles.any { (centerX, centerY, radius) -> (x - centerX) * (x - centerX) + (y - centerY) * (y - centerY) <= radius * radius }

			fun touched(from: Int, to: Int): Boolean =
				circles.any { (centerX, centerY, radius) -> distanceToSegment(centerX, centerY, cloud[from * 2], cloud[from * 2 + 1], cloud[to * 2], cloud[to * 2 + 1]) <= radius }

			fun centerOf(face: Int, axis: Int): Float = (cloud[faces[face * 3] * 2 + axis] + cloud[faces[face * 3 + 1] * 2 + axis] + cloud[faces[face * 3 + 2] * 2 + axis]) / 3

			assertEquals((0 until 120).filter { vertex -> covered(cloud[vertex * 2], cloud[vertex * 2 + 1]) }.toSet(), verticesInCircles(cloud, region), "points, round $round")
			assertEquals((0 until 150).filter { edge -> touched(edges[edge * 2], edges[edge * 2 + 1]) }.toSet(), edgesInCircles(cloud, edges, region), "edges, round $round")
			assertEquals((0 until 90).filter { face -> covered(centerOf(face, 0), centerOf(face, 1)) }.toSet(), facesInCircles(cloud, faces, 3, region), "faces, round $round")
		}
	}
}