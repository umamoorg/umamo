package org.umamo.geometry.weight

import org.umamo.geometry.mesh.PlanarTriangleMesh
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Weights by heat: what every result holds to, how far a weight reaches, and that neither a gap nor a hole in the mesh
 * lets a segment heat what lies across it.
 */
class HeatWeightsTest {
	/** Two segments end to end along y = 0, meeting at x = 0. */
	private val endToEnd = listOf(WeightSegment(-12.0, 0.0, 0.0, 0.0), WeightSegment(0.0, 0.0, 12.0, 0.0))

	@Test
	fun everyVertexsWeightsSumToOne() {
		val mesh = sheet(-6.0, -2.0, 6.0, 2.0, 24, 8, jitter = 0.3)
		val segments = listOf(WeightSegment(-5.0, 0.0, -1.0, 0.0), WeightSegment(-1.0, 0.0, 2.0, 1.0), WeightSegment(2.0, 1.0, 5.0, -1.0))
		val heat = mesh.heatWeights(segments)

		assertEquals(emptyList(), heat.unsolvedSegments)
		assertEquals(0, heat.islandsOutOfSight)

		for (vertex in 0 until mesh.vertexCount) {
			val weights = heat.weights.map { weights -> weights[vertex] }
			assertTrue(weights.all { weight -> weight in 0f..1f }, "vertex $vertex holds $weights")
			assertEquals(1f, weights.sum(), 1e-5f, "vertex $vertex")
		}
	}

	@Test
	fun aVertexOnASegmentIsItsAlone() {
		val mesh = sheet(-6.0, -2.0, 6.0, 2.0, 24, 8)
		val heat = mesh.heatWeights(endToEnd)

		assertTrue(heat.weights[0][mesh.vertexAt(-3.0, 0.0)] > 0.999f)
		assertTrue(heat.weights[1][mesh.vertexAt(3.0, 0.0)] > 0.999f)
		assertEquals(0.5f, heat.weights[0][mesh.vertexAt(0.0, 0.0)], 1e-4f, "the joint is shared evenly")
	}

	/**
	 * On a narrow strip at one distance from both segments the heat has one strength throughout, and the equation has a
	 * solution in closed form: the weight falls by a factor of e over the distance divided by the root of the strength.
	 * At a strength of 1 that is what Blender's bone heat does on a flat mesh.
	 */
	@Test
	fun aWeightFadesOverTheDistanceToTheSegments() {
		val distance = 2.0
		val mesh = sheet(-12.0, distance - 0.1, 12.0, distance + 0.1, 240, 2)
		val heat = mesh.heatWeights(endToEnd)

		for (along in listOf(0.5, 1.0, 2.0, 4.0)) {
			val expected = 0.5 * exp(-along / distance)
			assertEquals(expected, heat.weights[0][mesh.vertexAt(along, distance)].toDouble(), 0.003, "at $along past the joint")
		}
	}

	@Test
	fun theSizeAndPlaceOfTheArtChangeNothing() {
		val mesh = sheet(-6.0, -2.0, 6.0, 2.0, 24, 8, jitter = 0.3)
		val scale = 512f
		val moved = PlanarTriangleMesh(FloatArray(mesh.positions.size) { component -> mesh.positions[component] * scale + 1024f }, mesh.triangles, IntArray(0))
		val movedSegments = endToEnd.map { segment -> WeightSegment(segment.startX * scale + 1024.0, segment.startY * scale + 1024.0, segment.endX * scale + 1024.0, segment.endY * scale + 1024.0) }

		assertWeightsEqual(mesh.heatWeights(endToEnd), moved.heatWeights(movedSegments), 1e-3f)
	}

	@Test
	fun theWindingOfATriangleChangesNothing() {
		val mesh = sheet(-6.0, -2.0, 6.0, 2.0, 12, 4)
		val rewound = mesh.triangles.copyOf()

		for (triangle in 0 until mesh.triangleCount step 3) {
			rewound[triangle * 3] = mesh.triangles[triangle * 3 + 1]
			rewound[triangle * 3 + 1] = mesh.triangles[triangle * 3]
		}

		assertWeightsEqual(mesh.heatWeights(endToEnd), PlanarTriangleMesh(mesh.positions, rewound, IntArray(0)).heatWeights(endToEnd), 1e-5f)
	}

	/** Two legs under a hip, with a bone in one leg and one in the hip.  The other leg is nearer the first leg's bone. */
	@Test
	fun aLegsBoneDoesNotHeatTheOtherLeg() {
		val mesh = sheet(0.0, 0.0, 10.0, 20.0, 20, 40) { x, y -> y > 15.0 || x < 4.0 || x > 6.0 }
		val leg = WeightSegment(3.0, 1.0, 3.0, 14.0)
		val hip = WeightSegment(2.0, 18.0, 8.0, 18.0)
		val heat = mesh.heatWeights(listOf(leg, hip))

		assertTrue(heat.weights[0][mesh.vertexAt(2.0, 5.0)] > 0.9f, "the leg its bone is in")
		assertTrue(heat.weights[1][mesh.vertexAt(7.0, 5.0)] > 0.95f, "the other leg goes to the hip, and has ${heat.weights[1][mesh.vertexAt(7.0, 5.0)]}")
		assertEquals(0, heat.islandsOutOfSight)
	}

	/** A tall frame with one bone low on its left side and one halfway up its right. */
	@Test
	fun aBoneAcrossAHoleDoesNotHeatTheOtherSide() {
		val mesh = sheet(0.0, 0.0, 10.0, 30.0, 20, 60) { x, y -> x !in 2.0..8.0 || y !in 2.0..28.0 }
		val sameSide = WeightSegment(1.0, 0.5, 1.0, 3.0)
		val acrossTheHole = WeightSegment(9.0, 14.0, 9.0, 16.0)
		val heat = mesh.heatWeights(listOf(sameSide, acrossTheHole))

		assertTrue(heat.weights[0][mesh.vertexAt(1.0, 14.0)] > 0.7f, "the left side at the height of the right one's bone has ${heat.weights[0][mesh.vertexAt(1.0, 14.0)]}")
		assertTrue(heat.weights[1][mesh.vertexAt(9.0, 15.0)] > 0.99f)
	}

	@Test
	fun aPieceThatSeesNoBoneTakesItsNearest() {
		// Three squares in a row, with a bone in each of the first two.  From the third, the line to either bone comes back
		// onto the middle square.
		val mesh = joined(sheet(0.0, 0.0, 2.0, 2.0, 4, 4), sheet(3.0, 0.0, 5.0, 2.0, 4, 4), sheet(6.0, 0.0, 8.0, 2.0, 4, 4))
		val first = WeightSegment(1.0, 0.5, 1.0, 1.5)
		val second = WeightSegment(3.5, 0.5, 3.5, 1.5)
		val heat = mesh.heatWeights(listOf(first, second))

		assertEquals(1, heat.islandsOutOfSight)
		assertEquals(1f, heat.weights[1][mesh.vertexAt(7.0, 1.0)], 1e-5f)
		assertEquals(1f, heat.weights[0][mesh.vertexAt(1.0, 1.0)], 1e-5f)
	}

	/** Two pieces that meet along a line without sharing its vertices, as a rip leaves them. */
	@Test
	fun aGapOfNoWidthDoesNotBlock() {
		val mesh = joined(sheet(0.0, 0.0, 2.0, 2.0, 4, 4), sheet(2.0, 0.0, 6.0, 2.0, 8, 4))
		val near = WeightSegment(1.0, 0.5, 1.0, 1.5)
		val far = WeightSegment(5.5, 0.5, 5.5, 1.5)
		val heat = mesh.heatWeights(listOf(near, far))
		val pastTheRip = mesh.vertexCount - (8 + 1) * (4 + 1)

		assertEquals(0, heat.islandsOutOfSight)
		// Blocked, the piece past the rip would see the far bone alone, and this would be 0.
		assertTrue(heat.weights[0][pastTheRip] > 0.5f, "the vertex just past the rip has ${heat.weights[0][pastTheRip]}")
	}

	@Test
	fun aBoneBesideTheArtIsSeen() {
		val mesh = sheet(0.0, 0.0, 4.0, 2.0, 8, 4)
		val heat = mesh.heatWeights(listOf(WeightSegment(0.0, 3.0, 1.5, 3.0), WeightSegment(2.5, 3.0, 4.0, 3.0)))

		assertEquals(0, heat.islandsOutOfSight)
		assertTrue(heat.weights[0][mesh.vertexAt(0.5, 2.0)] > 0.7f)
		assertTrue(heat.weights[1][mesh.vertexAt(3.5, 2.0)] > 0.7f)
	}

	@Test
	fun oneSegmentTakesEverything() {
		// The second piece stands behind the first, but with one segment there is nothing for sight to choose between.
		val heat = joined(sheet(0.0, 0.0, 4.0, 2.0, 8, 4), sheet(5.0, 0.0, 6.0, 2.0, 2, 4)).heatWeights(listOf(WeightSegment(1.0, 1.0, 1.0, 1.0)))

		assertTrue(heat.weights.single().all { weight -> weight == 1f })
		assertEquals(0, heat.islandsOutOfSight)
	}

	@Test
	fun noSegmentsIsNoWeights() {
		val heat = sheet(0.0, 0.0, 4.0, 2.0, 2, 2).heatWeights(emptyList())

		assertEquals(0, heat.weights.size)
		assertEquals(0, heat.islandsOutOfSight)
	}

	/** Vertices in no triangle, a triangle with no area, a doubled point, and a segment of no length. */
	@Test
	fun brokenMeshesGetWholeWeights() {
		val positions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 2f, 0f, 3f, 0f, 3f, 0f, 9f, 9f)
		val mesh = PlanarTriangleMesh(positions, intArrayOf(0, 1, 2, 1, 3, 4, 4, 5, 3), IntArray(0))
		val heat = mesh.heatWeights(listOf(WeightSegment(0.0, 0.0, 0.0, 0.0), WeightSegment(9.0, 9.0, 10.0, 9.0)))

		assertEquals(emptyList(), heat.unsolvedSegments)

		for (vertex in 0 until mesh.vertexCount) {
			assertEquals(1f, heat.weights[0][vertex] + heat.weights[1][vertex], 1e-6f, "vertex $vertex")
		}

		assertEquals(1f, heat.weights[1][6], "a loose vertex is its nearest segment's alone")
		assertEquals(1f, heat.weights[0][0])
	}

	@Test
	fun aPositionThatIsNotANumberHoldsNothingAndSpoilsNothing() {
		val sheet = sheet(-6.0, -2.0, 6.0, 2.0, 12, 4)
		val positions = sheet.positions.copyOf()
		val spoiled = sheet.vertexAt(-6.0, -2.0)
		positions[spoiled * 2] = Float.NaN
		val heat = PlanarTriangleMesh(positions, sheet.triangles, IntArray(0)).heatWeights(endToEnd)

		assertEquals(emptyList(), heat.unsolvedSegments)
		assertEquals(0f, heat.weights[0][spoiled] + heat.weights[1][spoiled])

		for (vertex in 0 until sheet.vertexCount) {
			if (vertex != spoiled) {
				assertEquals(1f, heat.weights[0][vertex] + heat.weights[1][vertex], 1e-5f, "vertex $vertex")
			}
		}
	}

	@Test
	fun aSegmentWithNoSolutionIsReportedAndTheOthersCarryOn() {
		val mesh = sheet(-6.0, -2.0, 6.0, 2.0, 24, 8)
		// The last one is nowhere the nearest, so it holds nothing and there is nothing to solve.
		val heat = mesh.heatWeights(endToEnd + WeightSegment(0.0, 90.0, 0.0, 91.0), maximumIterations = 0)

		assertEquals(listOf(0, 1), heat.unsolvedSegments)
		assertTrue(heat.weights.all { weights -> weights.all { weight -> weight == 0f } })
	}

	/**
	 * Asserts that two results hold the same weights.
	 *
	 * @param HeatWeights expected  The first.
	 * @param HeatWeights actual    The second.
	 * @param Float       tolerance The largest difference allowed.
	 */
	private fun assertWeightsEqual(expected: HeatWeights, actual: HeatWeights, tolerance: Float) {
		for (segmentIndex in expected.weights.indices) {
			for (vertex in expected.weights[segmentIndex].indices) {
				assertEquals(expected.weights[segmentIndex][vertex], actual.weights[segmentIndex][vertex], tolerance, "segment $segmentIndex, vertex $vertex")
			}
		}
	}
}

/**
 * A rectangle of triangles, two to a cell, with diagonals that alternate from cell to cell.
 *
 * @param Double   left     The left side.
 * @param Double   bottom   The bottom.
 * @param Double   right    The right side.
 * @param Double   top      The top.
 * @param Int      columns  The cells across.
 * @param Int      rows     The cells up.
 * @param Double   jitter   How far an inner vertex is moved, as a share of a cell.
 * @param Function keepCell Whether to keep the cell around a point (x, y); cells left out are gaps.
 * @return PlanarTriangleMesh The mesh.  Vertices of left-out cells stay, in no triangle.
 */
internal fun sheet(
	left: Double,
	bottom: Double,
	right: Double,
	top: Double,
	columns: Int,
	rows: Int,
	jitter: Double = 0.0,
	keepCell: (Double, Double) -> Boolean = { _, _ -> true },
): PlanarTriangleMesh {
	val cellWidth = (right - left) / columns
	val cellHeight = (top - bottom) / rows
	val positions = FloatArray((columns + 1) * (rows + 1) * 2)

	for (row in 0..rows) {
		for (column in 0..columns) {
			val vertex = row * (columns + 1) + column
			val isInner = row in 1 until rows && column in 1 until columns
			positions[vertex * 2] = (left + column * cellWidth + if (isInner) jitter * cellWidth * sin(vertex * 12.9898) else 0.0).toFloat()
			positions[vertex * 2 + 1] = (bottom + row * cellHeight + if (isInner) jitter * cellHeight * sin(vertex * 78.233) else 0.0).toFloat()
		}
	}

	val triangles = ArrayList<Int>()

	for (row in 0 until rows) {
		for (column in 0 until columns) {
			if (!keepCell(left + (column + 0.5) * cellWidth, bottom + (row + 0.5) * cellHeight)) {
				continue
			}

			val lowLeft = row * (columns + 1) + column
			val lowRight = lowLeft + 1
			val highLeft = lowLeft + columns + 1
			val highRight = highLeft + 1

			if ((row + column) % 2 == 0) {
				triangles.addAll(listOf(lowLeft, lowRight, highRight, lowLeft, highRight, highLeft))
			} else {
				triangles.addAll(listOf(lowLeft, lowRight, highLeft, lowRight, highRight, highLeft))
			}
		}
	}

	return PlanarTriangleMesh(positions, triangles.toIntArray(), IntArray(0))
}

/**
 * Several meshes as one, sharing no vertices.
 *
 * @param PlanarTriangleMesh meshes The meshes.
 * @return PlanarTriangleMesh The one mesh, their vertices in order.
 */
internal fun joined(vararg meshes: PlanarTriangleMesh): PlanarTriangleMesh {
	val positions = ArrayList<Float>()
	val triangles = ArrayList<Int>()

	for (mesh in meshes) {
		val firstVertex = positions.size / 2
		positions.addAll(mesh.positions.toList())
		triangles.addAll(mesh.triangles.map { vertex -> vertex + firstVertex })
	}

	return PlanarTriangleMesh(positions.toFloatArray(), triangles.toIntArray(), IntArray(0))
}

/**
 * The vertex nearest a place.
 *
 * @param Double x The place's x.
 * @param Double y The place's y.
 * @return Int The vertex.
 */
internal fun PlanarTriangleMesh.vertexAt(x: Double, y: Double): Int = (0 until vertexCount).minBy { vertex -> hypot(positions[vertex * 2] - x, positions[vertex * 2 + 1] - y) }