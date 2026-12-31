package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.ProportionalFalloff
import org.umamo.runtime.model.WarpLatticeLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What each point is averaged with under the Relax brush, and what its dabs make of a mesh or lattice. */
class BrushRelaxingTest {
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

	/** A held stroke of [dabCount] dabs over everything near the origin, with one and the same strength at every point. */
	private fun evenStroke(dabCount: Int = 1, strength: Float = 1f, lockBorders: Boolean = false, method: RelaxMethod = RelaxMethod.Laplacian): BrushStroke =
		BrushStroke(List(dabCount) { dabIndex -> BrushSample(0f, 0f, 1000f, isHeld = dabIndex > 0) }, strength, ProportionalFalloff.Constant, lockBorders = lockBorders, relaxMethod = method)

	private fun BrushStroke.relaxedWhole(mesh: BrushMesh): BrushMesh = meshAfter(BrushKind.Relax, mesh, dabs())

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

	/** The same points and faces, following [shape] with the Geometry method. */
	private fun BrushMesh.following(shape: FloatArray): BrushMesh = BrushMesh(positions, topology, canMove) { shape }

	/** [positions] turned, resized by [scaleX] and [scaleY], and moved. */
	private fun placedElsewhere(positions: FloatArray, scaleX: Float, scaleY: Float): FloatArray =
		FloatArray(positions.size) { slot ->
			val x = positions[slot / 2 * 2] * scaleX
			val y = positions[slot / 2 * 2 + 1] * scaleY

			if (slot % 2 == 0) 0.6f * x - 0.8f * y + 70f else 0.8f * x + 0.6f * y - 20f
		}

	/** The longest way from any point of [expected] to the same one of [actual]. */
	private fun farthestApart(expected: FloatArray, actual: FloatArray): Float =
		(0 until expected.size / 2).maxOf { pointIndex -> hypot(expected[pointIndex * 2] - actual[pointIndex * 2], expected[pointIndex * 2 + 1] - actual[pointIndex * 2 + 1]) }

	/** The area that the triangles of [mesh] cover. */
	private fun areaOf(mesh: BrushMesh): Float =
		mesh.topology.faceCorners.toList().chunked(3).map { corners -> corners.map { corner -> mesh.positions.point(corner) } }.map { (first, second, third) ->
			abs((second.first - first.first) * (third.second - first.second) - (second.second - first.second) * (third.first - first.first)) / 2f
		}.sum()

	/** A round mesh 100 across: a middle point and [rings] rings around it, of [around] points each. */
	private fun roundMesh(rings: Int = 5, around: Int = 48): BrushMesh {
		val positions =
			FloatArray((1 + rings * around) * 2) { slot ->
				val ring = if (slot < 2) 0 else (slot / 2 - 1) / around + 1
				val angle = (slot / 2 - 1).mod(around) * 2.0 * PI / around
				(ring * 50.0 / rings * if (slot % 2 == 0) cos(angle) else sin(angle)).toFloat()
			}
		val pointAt = { ring: Int, place: Int -> if (ring == 0) 0 else 1 + (ring - 1) * around + place % around }
		val triangles =
			(1..rings).flatMap { ring ->
				(0 until around).flatMap { place ->
					val outer = listOf(pointAt(ring - 1, place), pointAt(ring, place), pointAt(ring, place + 1))

					if (ring == 1) outer else outer + listOf(pointAt(ring - 1, place), pointAt(ring, place + 1), pointAt(ring - 1, place + 1))
				}
			}

		return BrushMesh(positions, ElementTopology.ofTriangles(positions.size / 2, triangles.toIntArray()))
	}

	@Test
	fun eachPointOfAMeshGoesHalfWayToTheAverageOfItsOwnNeighbors() {
		val before = meshWithStrand.positions
		val after = evenStroke().relaxedWhole(meshWithStrand).positions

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
		val after = evenStroke(lockBorders = true).relaxedWhole(meshWithStrand).positions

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

		assertPoint(halfwayToAverage(mesh.positions, 5, 6, 9), evenStroke().relaxedWhole(mesh).positions.point(5), "along the hole")
		assertSame(mesh, evenStroke(lockBorders = true).relaxedWhole(mesh), "every point is on one outline or the other")
	}

	@Test
	fun aLatticeKeepsItsCorners() {
		val mesh = BrushMesh(shaken(gridPositions(4)), ElementTopology.ofLattice(WarpLatticeLayout(3, 3)))
		val before = mesh.positions
		val after = evenStroke().relaxedWhole(mesh).positions
		val locked = evenStroke(lockBorders = true).relaxedWhole(mesh).positions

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
		for (method in RelaxMethod.entries) {
			for ((step, origin) in listOf(10f to 0f, 0.1f to 0.3f, 12.7f to -431.9f)) {
				val positions = FloatArray(162) { slot -> origin + step * if (slot % 2 == 0) slot / 2 % 9 else slot / 2 / 9 }
				val mesh = BrushMesh(positions, ElementTopology.ofLattice(WarpLatticeLayout(8, 8))) { positions }
				val stroke = BrushStroke(List(20) { sampleIndex -> BrushSample(origin + step * sampleIndex * 0.4f, origin, step * 3f) }, 1f, ProportionalFalloff.Smooth, relaxMethod = method)

				assertSame(mesh, stroke.relaxedWhole(mesh), "$method, cells of $step from $origin")
			}
		}
	}

	@Test
	fun hcGoesHalfOfWhatSetsAPointApartFromItsNeighbors() {
		val before = meshWithStrand.positions
		val after = evenStroke(method = RelaxMethod.Hc).relaxedWhole(meshWithStrand).positions

		/** The way from [pointIndex] to the average of [neighbors]. */
		fun wayToAverage(pointIndex: Int, vararg neighbors: Int): Pair<Float, Float> {
			val halfway = halfwayToAverage(before, pointIndex, *neighbors)

			return (halfway.first - before[pointIndex * 2]) * 2f to (halfway.second - before[pointIndex * 2 + 1]) * 2f
		}

		/** Where a point lands whose own way is [own] and whose neighbors' ways are [others]. */
		fun landing(pointIndex: Int, own: Pair<Float, Float>, others: List<Pair<Float, Float>>): Pair<Float, Float> =
			before[pointIndex * 2] + (own.first - others.map { way -> way.first }.average().toFloat()) / 4f to
				before[pointIndex * 2 + 1] + (own.second - others.map { way -> way.second }.average().toFloat()) / 4f

		val corner = wayToAverage(0, 1, 3)
		val top = wayToAverage(1, 0, 2)
		val otherCorner = wayToAverage(2, 1, 5)
		val outline = listOf(corner, top, wayToAverage(3, 0, 6), wayToAverage(5, 2, 8), wayToAverage(7, 6, 8), wayToAverage(8, 5, 7))

		assertPoint(landing(4, wayToAverage(4, 0, 1, 3, 5, 7, 8), outline), after.point(4), "inside")
		assertPoint(landing(1, top, listOf(corner, otherCorner)), after.point(1), "on the outline, by the outline alone")
		assertEquals(before.point(10), after.point(10), "the end of the strand")
	}

	@Test
	fun hcDoesNotDrawAMeshIn() {
		val round = roundMesh()
		val areaLeft = { method: RelaxMethod -> areaOf(evenStroke(100, method = method).relaxedWhole(round)) / areaOf(round) }

		assertTrue(areaLeft(RelaxMethod.Laplacian) < 0.7f, "fixture: averaging alone draws it in, to ${areaLeft(RelaxMethod.Laplacian)}")
		assertTrue(areaLeft(RelaxMethod.Hc) in 0.99f..1.01f, "got ${areaLeft(RelaxMethod.Hc)}")
	}

	/** An uneven layout, so that no point is at the average of its neighbors. */
	private val unevenLayout = shaken(gridPositions(7), seed = 9)

	@Test
	fun geometryBringsAMeshBackToTheProportionsItFollows() {
		val topology = ElementTopology.ofTriangles(49, gridTriangles(7))
		val isOnEdge = { pointIndex: Int -> pointIndex % 7 == 0 || pointIndex % 7 == 6 || pointIndex / 7 == 0 || pointIndex / 7 == 6 }
		// Pushed to one side in the middle, as a brush leaves it.
		val distorted =
			FloatArray(98) { slot ->
				val (x, y) = unevenLayout.point(slot / 2)
				unevenLayout[slot] + if (isOnEdge(slot / 2)) 0f else 12f * exp(-(hypot(x - 30f, y - 30f) / 15f).pow(2)) * (if (slot % 2 == 0) 1f else 0.5f)
			}
		assertTrue(farthestApart(unevenLayout, distorted) > 8f, "fixture: it is distorted")
		val relaxed = { method: RelaxMethod -> evenStroke(300, lockBorders = true, method = method).relaxedWhole(BrushMesh(distorted, topology) { unevenLayout }).positions }

		assertTrue(farthestApart(unevenLayout, relaxed(RelaxMethod.Geometry)) < 0.01f, "got ${farthestApart(unevenLayout, relaxed(RelaxMethod.Geometry))}")
		assertTrue(farthestApart(unevenLayout, relaxed(RelaxMethod.Laplacian)) > 1f, "fixture: averaging alone does not")
	}

	/** Its outline too, where it is straight, however unevenly the points are spaced along it. */
	@Test
	fun geometryLeavesAMatchingMeshAsItIs() {
		val columns = floatArrayOf(0f, 4f, 18f, 25f, 60f)
		val rows = floatArrayOf(0f, 11f, 14f, 40f, 43f)
		val positions = FloatArray(50) { slot -> if (slot % 2 == 0) columns[slot / 2 % 5] else rows[slot / 2 / 5] }

		val follow = { topology: ElementTopology -> BrushMesh(positions, topology) { placedElsewhere(positions, 3f, 3f) } }
		val lattice = follow(ElementTopology.ofLattice(WarpLatticeLayout(4, 4)))
		assertTrue(farthestApart(positions, evenStroke(50, method = RelaxMethod.Geometry).relaxedWhole(lattice).positions) < 1e-3f, "a lattice")
		assertTrue(farthestApart(positions, evenStroke(50).relaxedWhole(lattice).positions) > 1f, "fixture: averaging alone does not")

		// Only a lattice's corners hold still, so one dab is all a mesh's leave to look at.
		val mesh = follow(ElementTopology.ofTriangles(25, gridTriangles(5)))
		val after = evenStroke(method = RelaxMethod.Geometry).relaxedWhole(mesh).positions
		assertEquals(setOf(0, 4, 20, 24), (0 until 25).filterTo(HashSet()) { pointIndex -> hypot(after[pointIndex * 2] - positions[pointIndex * 2], after[pointIndex * 2 + 1] - positions[pointIndex * 2 + 1]) > 1e-3f }, "a mesh")
		assertTrue(farthestApart(positions, evenStroke(50, lockBorders = true, method = RelaxMethod.Geometry).relaxedWhole(mesh).positions) < 1e-3f, "a mesh with its borders locked")
	}

	@Test
	fun onlyTheProportionsOfTheFollowedShapeCount() {
		val mesh = BrushMesh(shaken(gridPositions(7)), ElementTopology.ofTriangles(49, gridTriangles(7)))
		val stroke = evenStroke(10, method = RelaxMethod.Geometry)
		val after = stroke.relaxedWhole(mesh.following(unevenLayout)).positions
		assertTrue(farthestApart(mesh.positions, after) > 1f, "fixture: the stroke moves something")

		for ((name, scale) in listOf("turned" to (1f to 1f), "larger" to (40f to 40f), "smaller" to (0.01f to 0.01f), "mirrored" to (-1f to 1f))) {
			assertTrue(farthestApart(after, stroke.relaxedWhole(mesh.following(placedElsewhere(unevenLayout, scale.first, scale.second))).positions) < 1e-2f, name)
		}

		assertTrue(farthestApart(after, stroke.relaxedWhole(mesh.following(placedElsewhere(unevenLayout, 2f, 1f))).positions) > 1f, "twice as wide is another shape")
	}

	/** The points of a lattice cell are held across it as well as along its sides, or a slanted lattice would pull itself straight. */
	@Test
	fun geometryBringsALatticeBackToASlantedForm() {
		val form = FloatArray(50) { slot -> gridPositions(5)[slot] + if (slot % 2 == 0) slot / 2 / 5 * 7f + (slot / 2 / 5) * (slot / 2 % 5) * 2f else 0f }
		val shaped = shaken(form).also { shaken -> (0 until 25).filter { pointIndex -> pointIndex % 5 == 0 || pointIndex % 5 == 4 || pointIndex / 5 == 0 || pointIndex / 5 == 4 }.forEach { pointIndex -> form.copyInto(shaken, pointIndex * 2, pointIndex * 2, pointIndex * 2 + 2) } }
		val lattice = BrushMesh(shaped, ElementTopology.ofLattice(WarpLatticeLayout(4, 4))) { form }

		assertTrue(farthestApart(form, evenStroke(200, lockBorders = true, method = RelaxMethod.Geometry).relaxedWhole(lattice).positions) < 1e-2f)
	}

	/** An even form asks for even spacing, which is what averaging gives. */
	@Test
	fun geometryOverAnEvenLatticeIsAveraging() {
		val lattice = BrushMesh(shaken(gridPositions(5)), ElementTopology.ofLattice(WarpLatticeLayout(4, 4))) { gridPositions(5) }

		assertTrue(farthestApart(evenStroke(5).relaxedWhole(lattice).positions, evenStroke(5, method = RelaxMethod.Geometry).relaxedWhole(lattice).positions) < 1e-3f)
	}

	/** The angles across from the outline of a mesh with a thin outer row are obtuse, which must not drive its points apart. */
	@Test
	fun geometrySettlesOverThinTrianglesAlongTheOutline() {
		val length = 10
		val layout =
			FloatArray((length * 2 + 1) * 2) { slot ->
				val pointIndex = slot / 2
				val isOuter = pointIndex <= length

				if (slot % 2 == 0) {
					(if (isOuter) pointIndex * 10f else (pointIndex - length) * 10f - 5f)
				} else if (isOuter) {
					0f
				} else {
					-3f
				}
			}
		val triangles = (0 until length).flatMap { column -> listOf(column, column + 1, length + 1 + column) } + (0 until length - 1).flatMap { column -> listOf(column + 1, length + 2 + column, length + 1 + column) }
		val mesh = BrushMesh(shaken(layout), ElementTopology.ofTriangles(length * 2 + 1, triangles.toIntArray())) { layout }
		val after = evenStroke(100, method = RelaxMethod.Geometry).relaxedWhole(mesh).positions

		assertTrue(farthestApart(layout, after) < 60f, "got ${farthestApart(layout, after)}")
	}

	@Test
	fun geometryWithoutAShapeToFollowMovesNothing() {
		val positions = meshWithStrand.positions.copyOfRange(0, 18)
		val topology = ElementTopology.ofTriangles(9, gridTriangles(3))
		val shapes =
			mapOf<String, FloatArray?>(
				"none" to null,
				"of another size" to FloatArray(6),
				"all in one place" to FloatArray(18) { 5f },
				"in one line" to FloatArray(18) { slot -> positions[slot / 2 * 2] },
				"without places" to FloatArray(18) { Float.NaN },
			)

		for ((name, shape) in shapes) {
			val mesh = BrushMesh(positions, topology) { shape }
			assertSame(mesh, evenStroke(3, method = RelaxMethod.Geometry).relaxedWhole(mesh), name)
		}
	}

	@Test
	fun geometrySpacesAStrandAsInTheShapeItFollows() {
		val strand = BrushMesh(floatArrayOf(0f, 0f, 10f, 0f, 40f, 0f), ElementTopology(3, IntArray(0), 3, intArrayOf(0, 1, 1, 2))) { floatArrayOf(0f, 0f, 0f, 3f, 0f, 4f) }

		assertPoint(30f to 0f, evenStroke(30, method = RelaxMethod.Geometry).relaxedWhole(strand).positions.point(1), "three quarters of the way along")
	}

	/** What holds for the way a stroke is made holds whichever method finds the places. */
	@Test
	fun everyMethodKeepsToTheSamePoints() {
		val shape = shaken(meshWithStrand.positions, seed = 5)
		val free = meshWithStrand.following(shape)
		val held = BrushMesh(free.positions, free.topology, BooleanArray(12) { pointIndex -> pointIndex == 4 }) { shape }
		val movedOf = { before: BrushMesh, after: BrushMesh -> (0 until 12).filter { pointIndex -> before.positions.point(pointIndex) != after.positions.point(pointIndex) } }

		for (method in RelaxMethod.entries) {
			val stroke = evenStroke(method = method)
			val alone = stroke.relaxedWhole(free)
			assertEquals((0..9).toList(), movedOf(free, alone), "$method: all but the strand's end and a point alone")
			assertEquals(listOf(4, 9), movedOf(free, stroke.copy(lockBorders = true).relaxedWhole(free)), "$method: with its borders locked")
			assertEquals(alone.positions.point(4), stroke.copy(lockBorders = true).relaxedWhole(free).positions.point(4), "$method: a locked border changes nothing inside")
			assertEquals(listOf(4), movedOf(held, stroke.relaxedWhole(held)), "$method: with one point free to move")
			assertEquals(alone.positions.point(4), stroke.relaxedWhole(held).positions.point(4), "$method: which goes where it would among free ones")

			val piece = nearestPiece(listOf(free), free.positions[22], free.positions[23])
			assertSame(free, stroke.copy(connectedOnly = true).meshAfter(BrushKind.Relax, free, stroke.dabs(), piece), "$method: a point alone is a piece of its own")
			assertSame(free, stroke.copy(strength = 0f).relaxedWhole(free), "$method: no strength moves nothing")
		}
	}

	@Test
	fun everyMethodPassesOverWhatIsBroken() {
		val triangles = intArrayOf(0, 1, 2, 0, 2, 3, 0, 2, 3, 1, 1, 2, 2, 3, 9)
		val positions = floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 12f)
		val repeated = BrushMesh(positions, ElementTopology.ofTriangles(4, triangles)) { positions }
		val withoutAPlace = meshWithStrand.positions.copyOf().also { broken -> broken[0] = Float.NaN }

		for (method in RelaxMethod.entries) {
			assertTrue(evenStroke(5, method = method).relaxedWhole(repeated).positions.all { value -> value.isFinite() }, "$method: triangles that repeat")

			// Once in the mesh, and once in the shape it follows.
			for (mesh in listOf(BrushMesh(withoutAPlace, meshWithStrand.topology) { meshWithStrand.positions }, meshWithStrand.following(withoutAPlace))) {
				val after = evenStroke(5, method = method).relaxedWhole(mesh).positions
				assertTrue((1 until 12).all { pointIndex -> after[pointIndex * 2].isFinite() && after[pointIndex * 2 + 1].isFinite() }, "$method: a point without a place")
			}
		}
	}

	@Test
	fun aZigzagSettles() {
		for (method in RelaxMethod.entries) {
			assertAZigzagSettles(method)
		}
	}

	/** Asserts that a zigzag strand of evenly spaced points settles between its two sides with [method]. */
	private fun assertAZigzagSettles(method: RelaxMethod) {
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
		val strand = BrushMesh(positions, ElementTopology(side, IntArray(0), 3, IntArray((side - 1) * 2) { slot -> (slot + 1) / 2 })) { positions }
		val heights = { dabCount: Int -> evenStroke(dabCount, method = method).relaxedWhole(strand).positions.toList().chunked(2).drop(1).dropLast(1).map { (_, y) -> y } }

		assertTrue(heights(1).drop(1).dropLast(1).all { height -> abs(height - 4f) < 1e-4f }, "$method: one dab levels it, got ${heights(1)}")

		for (dabCount in 2..12) {
			assertTrue(heights(dabCount).all { height -> height in 0f..8f }, "$method: it never swings back out, got ${heights(dabCount)}")
		}
	}

	@Test
	fun aPointThatMayNotMoveStillPulls() {
		val free = BrushMesh(meshWithStrand.positions, meshWithStrand.topology)
		val held = BrushMesh(meshWithStrand.positions, meshWithStrand.topology, BooleanArray(12) { pointIndex -> pointIndex == 4 })
		val after = evenStroke().relaxedWhole(held).positions

		assertEquals(evenStroke().relaxedWhole(free).positions.point(4), after.point(4), "the free point goes where it would among free ones")
		assertEquals(listOf(4), (0 until 12).filter { pointIndex -> after.point(pointIndex) != held.positions.point(pointIndex) })
	}

	/** Every point of a strip one cell high is on the outline, and averaging across would draw its two sides together. */
	@Test
	fun aThinStripKeepsItsWidth() {
		val length = 12
		val positions = FloatArray(length * 4) { slot -> if (slot % 2 == 0) slot / 2 % length * 10f else slot / 2 / length * 6f }
		val triangles = (0 until length - 1).flatMap { column -> listOf(column, column + 1, column + length + 1, column, column + length + 1, column + length) }.toIntArray()
		val strip = BrushMesh(positions, ElementTopology.ofTriangles(length * 2, triangles))
		val after = BrushStroke(List(12) { sampleIndex -> BrushSample(40f + sampleIndex * 3f, 3f, 20f) }, 1f, ProportionalFalloff.Smooth).relaxedWhole(strip).positions

		for (column in 1 until length - 1) {
			assertEquals(6f, after[(column + length) * 2 + 1] - after[column * 2 + 1], 1e-4f, "at column $column")
		}
	}

	@Test
	fun strengthAndFalloffScaleTheMove() {
		val before = meshWithStrand.positions
		val full = evenStroke().relaxedWhole(meshWithStrand).positions
		val quarter = evenStroke(strength = 0.25f).relaxedWhole(meshWithStrand).positions
		val fading = BrushStroke(listOf(BrushSample(before[8], before[9] + 25f, 100f)), 1f, ProportionalFalloff.Linear).relaxedWhole(meshWithStrand).positions

		assertEquals((full[8] - before[8]) * 0.25f, quarter[8] - before[8], 1e-4f)
		assertEquals((full[9] - before[9]) * 0.75f, fading[9] - before[9], 1e-4f, "a quarter of the radius out")
		assertSame(meshWithStrand, evenStroke(strength = 0f).relaxedWhole(meshWithStrand), "no strength moves nothing")
	}

	@Test
	fun aNeighborWithoutAPlaceIsPassedOver() {
		val positions = meshWithStrand.positions.copyOf().also { broken -> broken[0] = Float.NaN }
		val mesh = BrushMesh(positions, meshWithStrand.topology)
		val after = evenStroke().relaxedWhole(mesh).positions

		assertPoint(halfwayToAverage(positions, 4, 1, 3, 5, 7, 8), after.point(4), "inside")
		assertPoint(halfwayToAverage(positions, 1, 2), after.point(1), "on the outline")
		assertTrue(after[0].isNaN() && after[1] == positions[1], "nothing reaches the point itself")
	}

	/** Triangles that repeat a point, name one twice, or name none of the mesh's must not break the averages. */
	@Test
	fun brokenTrianglesAreHarmless() {
		val mesh = BrushMesh(floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 12f), ElementTopology.ofTriangles(4, intArrayOf(0, 1, 2, 0, 2, 3, 0, 2, 3, 1, 1, 2, 2, 3, 9)))

		assertTrue(evenStroke(5).relaxedWhole(mesh).positions.all { value -> value.isFinite() })
	}

	@Test
	fun connectedOnlyKeepsToThePieceUnderThePress() {
		val twoStrands = BrushMesh(floatArrayOf(0f, 0f, 10f, 6f, 20f, 0f, 0f, 30f, 10f, 36f, 20f, 30f), ElementTopology(6, IntArray(0), 3, intArrayOf(0, 1, 1, 2, 3, 4, 4, 5)))
		val stroke = evenStroke().copy(connectedOnly = true)
		val piece = nearestPiece(listOf(twoStrands), 0f, 0f)
		val after = stroke.meshAfter(BrushKind.Relax, twoStrands, stroke.dabs(), piece).positions

		assertEquals(10f to 3f, after.point(1))
		assertContentEquals(twoStrands.positions.copyOfRange(6, 12), after.copyOfRange(6, 12))
	}

	@Test
	fun aStrokeEventByEventIsTheSameAsAtOnce() {
		val mesh = BrushMesh(shaken(gridPositions(9), seed = 4), ElementTopology.ofTriangles(81, gridTriangles(9, holes = setOf(20)))) { shaken(gridPositions(9), seed = 6) }

		for (seed in 0 until 12) {
			val method = RelaxMethod.entries[seed % 3]
			val random = Random(seed)
			val samples = List(25) { BrushSample(random.nextFloat() * 80f, random.nextFloat() * 80f, 8f + random.nextFloat() * 30f, isHeld = random.nextInt(4) == 0) }
			var finished = mesh
			var dabCount = 0

			for (sampleCount in 1..samples.size) {
				val stroke = BrushStroke(samples.take(sampleCount), 0.8f, ProportionalFalloff.Smooth, lockBorders = seed % 2 == 0, relaxMethod = method)
				val dabs = stroke.dabs()

				// Some events are skipped, as the drive worker does when a newer one arrives.
				if (sampleCount % 3 != 0) {
					finished = stroke.meshAfter(BrushKind.Relax, finished, dabs.drop(dabCount))
					dabCount = dabs.size
				}

				assertContentEquals(stroke.relaxedWhole(mesh).positions, stroke.meshAfter(BrushKind.Relax, finished, dabs.drop(dabCount)).positions, "$method, seed $seed, $sampleCount samples")
			}

			assertNotEquals(mesh.positions.toList(), finished.positions.toList(), "fixture: seed $seed moved something")
		}
	}

	@Test
	fun whatItWasGivenStaysAsItWas() {
		val given = meshWithStrand.positions.copyOf()
		val after = evenStroke(3).relaxedWhole(meshWithStrand)
		val farAway = BrushStroke(listOf(BrushSample(900f, 900f, 10f)), 1f, ProportionalFalloff.Smooth)

		assertContentEquals(given, meshWithStrand.positions)
		assertNotSame(meshWithStrand, after)
		assertSame(meshWithStrand.topology, after.topology)
		assertSame(meshWithStrand.relaxGuides, after.relaxGuides, "a stroke works its neighbors out once")
		assertSame(meshWithStrand, farAway.relaxedWhole(meshWithStrand))
	}
}