package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.ProportionalFalloff
import org.umamo.runtime.model.WarpLatticeLayout
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What each point is averaged with under the Smooth brush, and what its dabs make of a mesh or lattice. */
class BrushSmoothingTest {
	/** A square of points 10 apart, [side] of them each way, row by row. */
	private fun gridPositions(side: Int): FloatArray = FloatArray(side * side * 2) { slot -> (if (slot % 2 == 0) slot / 2 % side else slot / 2 / side) * 10f }

	/** The triangles of such a square, two per cell, leaving out [holes]. */
	private fun gridTriangles(side: Int, holes: Set<Int> = emptySet()): IntArray =
		(0 until (side - 1) * (side - 1))
			.filter { cell -> cell !in holes }
			.flatMap { cell ->
				val corner = cell / (side - 1) * side + cell % (side - 1)
				listOf(corner, corner + 1, corner + side + 1, corner, corner + side + 1, corner + side)
			}.toIntArray()

	/** A held stroke of [dabCount] dabs over everything near ([x], [y]), with one and the same strength at every point. */
	private fun evenStroke(dabCount: Int = 1, strength: Float = 1f, lockBorders: Boolean = false, x: Float = 0f, y: Float = 0f): BrushStroke =
		BrushStroke(List(dabCount) { dabIndex -> BrushSample(x, y, 1000f, isHeld = dabIndex > 0) }, strength, ProportionalFalloff.Constant, lockBorders = lockBorders)

	private fun BrushStroke.smoothedWhole(mesh: BrushMesh): BrushMesh = meshAfter(BrushKind.Smooth, mesh, dabs())

	private fun FloatArray.point(pointIndex: Int): Pair<Float, Float> = this[pointIndex * 2] to this[pointIndex * 2 + 1]

	/** The point halfway between where [pointIndex] is in [positions] and the average of [neighbors] there. */
	private fun halfwayToAverage(positions: FloatArray, pointIndex: Int, vararg neighbors: Int): Pair<Float, Float> {
		val (x, y) = positions.point(pointIndex)
		val averageX = neighbors.map { neighbor -> positions.point(neighbor).first }.average().toFloat()
		val averageY = neighbors.map { neighbor -> positions.point(neighbor).second }.average().toFloat()

		return (x + averageX) / 2f to (y + averageY) / 2f
	}

	private fun assertPoint(expected: Pair<Float, Float>, actual: Pair<Float, Float>, message: String) {
		assertEquals(expected.first, actual.first, 1e-4f, "$message, x")
		assertEquals(expected.second, actual.second, 1e-4f, "$message, y")
	}

	/** Moves every point of [positions] by up to 3 each way. */
	private fun shaken(positions: FloatArray, seed: Int = 1): FloatArray = Random(seed).let { random -> FloatArray(positions.size) { slot -> positions[slot] + random.nextFloat() * 6f - 3f } }

	//   0 - 1 - 2
	//   | \ | \ |
	//   3 - 4 - 5     and a strand of loose edges 5 - 9 - 10, with 11 alone
	//   | \ | \ |
	//   6 - 7 - 8
	private val meshWithStrand =
		BrushMesh(
			shaken(gridPositions(3)) + floatArrayOf(31f, 12f, 38f, 19f, 60f, 60f),
			ElementTopology(12, gridTriangles(3), 3, intArrayOf(5, 9, 9, 10)),
		)

	@Test
	fun eachPointOfAMeshGoesHalfWayToTheAverageOfItsOwnNeighbors() {
		val before = meshWithStrand.positions
		val after = evenStroke().smoothedWhole(meshWithStrand).positions

		assertPoint(halfwayToAverage(before, 4, 0, 1, 3, 5, 7, 8), after.point(4), "inside, by its face sides")
		assertPoint(halfwayToAverage(before, 1, 0, 2), after.point(1), "on the outline, along it")
		assertPoint(halfwayToAverage(before, 0, 1, 3), after.point(0), "at a mesh's corner, along the outline")
		assertPoint(halfwayToAverage(before, 5, 2, 8), after.point(5), "where a strand hangs from the outline, without the strand")
		assertPoint(halfwayToAverage(before, 9, 5, 10), after.point(9), "on the strand")
		assertEquals(before.point(10), after.point(10), "the end of the strand")
		assertEquals(before.point(11), after.point(11), "a point alone")
	}

	@Test
	fun lockBordersHoldsTheOutlineAndNothingElse() {
		val before = meshWithStrand.positions
		val after = evenStroke(lockBorders = true).smoothedWhole(meshWithStrand).positions

		for (pointIndex in listOf(0, 1, 2, 3, 5, 6, 7, 8, 10, 11)) {
			assertEquals(before.point(pointIndex), after.point(pointIndex), "point $pointIndex")
		}

		assertPoint(halfwayToAverage(before, 4, 0, 1, 3, 5, 7, 8), after.point(4), "inside")
		assertPoint(halfwayToAverage(before, 9, 5, 10), after.point(9), "a strand is no border")
	}

	@Test
	fun theEdgeOfAHoleIsAnOutlineToo() {
		// The middle cell of three by three is open, between points 5, 6, 9, and 10.
		val mesh = BrushMesh(shaken(gridPositions(4)), ElementTopology.ofTriangles(16, gridTriangles(4, holes = setOf(4))))

		assertPoint(halfwayToAverage(mesh.positions, 5, 6, 9), evenStroke().smoothedWhole(mesh).positions.point(5), "along the hole")
		assertSame(mesh, evenStroke(lockBorders = true).smoothedWhole(mesh), "every point is on one outline or the other")
	}

	@Test
	fun aLatticeKeepsItsCorners() {
		val mesh = BrushMesh(shaken(gridPositions(4)), ElementTopology.ofLattice(WarpLatticeLayout(3, 3)))
		val before = mesh.positions
		val after = evenStroke().smoothedWhole(mesh).positions
		val locked = evenStroke(lockBorders = true).smoothedWhole(mesh).positions

		for (corner in listOf(0, 3, 12, 15)) {
			assertEquals(before.point(corner), after.point(corner), "corner $corner")
		}

		assertPoint(halfwayToAverage(before, 1, 0, 2), after.point(1), "on the edge, along it")
		assertPoint(halfwayToAverage(before, 8, 4, 12), after.point(8), "on the edge, along it")
		assertPoint(halfwayToAverage(before, 5, 1, 4, 6, 9), after.point(5), "inside, along the grid lines")
		assertEquals(setOf(5, 6, 9, 10), (0 until 16).filterTo(HashSet()) { pointIndex -> locked.point(pointIndex) != before.point(pointIndex) }, "with its borders locked")
	}

	/** Rounding must not creep in either, or a stroke over an even lattice would record a step that shows nothing. */
	@Test
	fun anEvenLatticeStaysAsItIs() {
		for ((step, origin) in listOf(10f to 0f, 0.1f to 0.3f, 12.7f to -431.9f)) {
			val positions = FloatArray(162) { slot -> origin + step * if (slot % 2 == 0) slot / 2 % 9 else slot / 2 / 9 }
			val mesh = BrushMesh(positions, ElementTopology.ofLattice(WarpLatticeLayout(8, 8)))
			val stroke = BrushStroke(List(20) { sampleIndex -> BrushSample(origin + step * sampleIndex * 0.4f, origin, step * 3f) }, 1f, ProportionalFalloff.Smooth)

			assertSame(mesh, stroke.smoothedWhole(mesh), "cells of $step from $origin")
		}
	}

	@Test
	fun aZigzagSettles() {
		val side = 12
		val positions =
			FloatArray(side * 2) { slot ->
				if (slot % 2 == 0) {
					slot / 2 * 10f
				} else if (slot / 2 % 2 == 0) {
					0f
				} else {
					8f
				}
			}
		val strand = BrushMesh(positions, ElementTopology(side, IntArray(0), 3, IntArray((side - 1) * 2) { slot -> (slot + 1) / 2 }))
		val heights = { dabCount: Int -> evenStroke(dabCount).smoothedWhole(strand).positions.toList().chunked(2).drop(1).dropLast(1).map { (_, y) -> y } }

		assertTrue(heights(1).drop(1).dropLast(1).all { height -> abs(height - 4f) < 1e-4f }, "one dab levels it, got ${heights(1)}")

		for (dabCount in 2..12) {
			assertTrue(heights(dabCount).all { height -> height in 0f..8f }, "it never swings back out, got ${heights(dabCount)}")
		}
	}

	@Test
	fun aPointThatMayNotMoveStillPulls() {
		val free = BrushMesh(meshWithStrand.positions, meshWithStrand.topology)
		val held = BrushMesh(meshWithStrand.positions, meshWithStrand.topology, BooleanArray(12) { pointIndex -> pointIndex == 4 })
		val after = evenStroke().smoothedWhole(held).positions

		assertEquals(evenStroke().smoothedWhole(free).positions.point(4), after.point(4), "the free point goes where it would among free ones")
		assertEquals(listOf(4), (0 until 12).filter { pointIndex -> after.point(pointIndex) != held.positions.point(pointIndex) })
	}

	/** Every point of a strip one cell high is on the outline, and averaging across would draw its two sides together. */
	@Test
	fun aThinStripKeepsItsWidth() {
		val length = 12
		val positions = FloatArray(length * 4) { slot -> if (slot % 2 == 0) slot / 2 % length * 10f else slot / 2 / length * 6f }
		val triangles = (0 until length - 1).flatMap { column -> listOf(column, column + 1, column + length + 1, column, column + length + 1, column + length) }.toIntArray()
		val strip = BrushMesh(positions, ElementTopology.ofTriangles(length * 2, triangles))
		val after = BrushStroke(List(12) { sampleIndex -> BrushSample(40f + sampleIndex * 3f, 3f, 20f) }, 1f, ProportionalFalloff.Smooth).smoothedWhole(strip).positions

		for (column in 1 until length - 1) {
			assertEquals(6f, after[(column + length) * 2 + 1] - after[column * 2 + 1], 1e-4f, "at column $column")
		}
	}

	@Test
	fun strengthAndFalloffScaleTheMove() {
		val before = meshWithStrand.positions
		val full = evenStroke().smoothedWhole(meshWithStrand).positions
		val quarter = evenStroke(strength = 0.25f).smoothedWhole(meshWithStrand).positions
		val fading = BrushStroke(listOf(BrushSample(before[8], before[9] + 25f, 100f)), 1f, ProportionalFalloff.Linear).smoothedWhole(meshWithStrand).positions

		assertEquals((full[8] - before[8]) * 0.25f, quarter[8] - before[8], 1e-4f)
		assertEquals((full[9] - before[9]) * 0.75f, fading[9] - before[9], 1e-4f, "a quarter of the radius out")
		assertSame(meshWithStrand, evenStroke(strength = 0f).smoothedWhole(meshWithStrand), "no strength moves nothing")
	}

	@Test
	fun aNeighborWithoutAPlaceIsPassedOver() {
		val positions = meshWithStrand.positions.copyOf().also { broken -> broken[0] = Float.NaN }
		val mesh = BrushMesh(positions, meshWithStrand.topology)
		val after = evenStroke().smoothedWhole(mesh).positions

		assertPoint(halfwayToAverage(positions, 4, 1, 3, 5, 7, 8), after.point(4), "inside")
		assertPoint(halfwayToAverage(positions, 1, 2), after.point(1), "on the outline")
		assertTrue(after[0].isNaN() && after[1] == positions[1], "nothing reaches the point itself")
	}

	/** Triangles that repeat a point, name one twice, or name none of the mesh's must not break the averages. */
	@Test
	fun brokenTrianglesAreHarmless() {
		val mesh = BrushMesh(floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 12f), ElementTopology.ofTriangles(4, intArrayOf(0, 1, 2, 0, 2, 3, 0, 2, 3, 1, 1, 2, 2, 3, 9)))

		assertTrue(evenStroke(5).smoothedWhole(mesh).positions.all { value -> value.isFinite() })
	}

	@Test
	fun connectedOnlyKeepsToThePieceUnderThePress() {
		val twoStrands = BrushMesh(floatArrayOf(0f, 0f, 10f, 6f, 20f, 0f, 0f, 30f, 10f, 36f, 20f, 30f), ElementTopology(6, IntArray(0), 3, intArrayOf(0, 1, 1, 2, 3, 4, 4, 5)))
		val stroke = evenStroke().copy(connectedOnly = true)
		val piece = nearestPiece(listOf(twoStrands), 0f, 0f)
		val after = stroke.meshAfter(BrushKind.Smooth, twoStrands, stroke.dabs(), piece).positions

		assertEquals(10f to 3f, after.point(1))
		assertContentEquals(twoStrands.positions.copyOfRange(6, 12), after.copyOfRange(6, 12))
	}

	@Test
	fun aStrokeEventByEventIsTheSameAsAtOnce() {
		val mesh = BrushMesh(shaken(gridPositions(9), seed = 4), ElementTopology.ofTriangles(81, gridTriangles(9, holes = setOf(20))))

		for (seed in 0 until 8) {
			val random = Random(seed)
			val samples = List(25) { BrushSample(random.nextFloat() * 80f, random.nextFloat() * 80f, 8f + random.nextFloat() * 30f, isHeld = random.nextInt(4) == 0) }
			var finished = mesh
			var dabCount = 0

			for (sampleCount in 1..samples.size) {
				val stroke = BrushStroke(samples.take(sampleCount), 0.8f, ProportionalFalloff.Smooth, lockBorders = seed % 2 == 0)
				val dabs = stroke.dabs()

				// Some events are skipped, as the drive worker does when a newer one arrives.
				if (sampleCount % 3 != 0) {
					finished = stroke.meshAfter(BrushKind.Smooth, finished, dabs.drop(dabCount))
					dabCount = dabs.size
				}

				assertContentEquals(stroke.smoothedWhole(mesh).positions, stroke.meshAfter(BrushKind.Smooth, finished, dabs.drop(dabCount)).positions, "seed $seed, $sampleCount samples")
			}

			assertNotEquals(mesh.positions.toList(), finished.positions.toList(), "fixture: seed $seed moved something")
		}
	}

	@Test
	fun whatItWasGivenStaysAsItWas() {
		val given = meshWithStrand.positions.copyOf()
		val after = evenStroke(3).smoothedWhole(meshWithStrand)
		val farAway = BrushStroke(listOf(BrushSample(900f, 900f, 10f)), 1f, ProportionalFalloff.Smooth)

		assertContentEquals(given, meshWithStrand.positions)
		assertNotSame(meshWithStrand, after)
		assertSame(meshWithStrand.topology, after.topology)
		assertSame(meshWithStrand.smoothingNeighbors, after.smoothingNeighbors, "a stroke works its neighbors out once")
		assertSame(meshWithStrand, farAway.smoothedWhole(meshWithStrand))
	}
}