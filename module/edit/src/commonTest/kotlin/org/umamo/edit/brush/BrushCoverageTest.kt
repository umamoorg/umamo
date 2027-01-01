package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.proportionalWeight
import org.umamo.runtime.model.WarpLatticeLayout
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Tests brush vertex coverage and falloff strength calculations.

class BrushCoverageTest {
	/** Horizontal row of five vertices spaced 10 units apart from (0, y) to (40, y), connected as a triangle strip. */
	private fun strip(y: Float = 0f, canMove: BooleanArray? = null): BrushMesh = BrushMesh(floatArrayOf(0f, y, 10f, y, 20f, y, 30f, y, 40f, y), ElementTopology.ofTriangles(5, intArrayOf(0, 1, 2, 1, 2, 3, 2, 3, 4)), canMove)

	/**
	 * Single-mesh mouth fixture: upper lip rows at y = 2 (vertices 0..4) and y = 6 (5..9), lower lip rows at y = -2
	 * (10..14) and y = -6 (15..19), joined by corner vertices 20 and 21.
	 */
	private fun mouth(canMove: BooleanArray? = null): BrushMesh {
		val positions = ArrayList<Float>()

		for (y in listOf(2f, 6f, -2f, -6f)) {
			for (column in 0 until 5) {
				positions.add(column * 10f)
				positions.add(y)
			}
		}

		positions.addAll(listOf(-5f, 0f, 45f, 0f))
		val triangles = ArrayList<Int>()

		for (inner in listOf(0, 10)) {
			for (column in 0 until 4) {
				val corner = inner + column
				triangles.addAll(listOf(corner, corner + 1, corner + 5, corner + 1, corner + 6, corner + 5))
			}
		}

		triangles.addAll(listOf(20, 0, 5, 20, 10, 15, 21, 4, 9, 21, 14, 19))

		return BrushMesh(positions.toFloatArray(), ElementTopology.ofTriangles(22, triangles.toIntArray()), canMove)
	}

	private fun List<BrushCoverage>.reachedOf(meshIndex: Int): Set<Int> = filter { coverage -> coverage.meshIndex == meshIndex }.flatMap { coverage -> coverage.vertexIndices.toList() }.toSet()

	private fun List<BrushCoverage>.strengthsByPoint(): Map<Pair<Int, Int>, Float> =
		flatMap { coverage -> coverage.vertexIndices.indices.map { slot -> (coverage.meshIndex to coverage.vertexIndices[slot]) to coverage.strengths[slot] } }.toMap()

	@Test
	fun strengthIsTheFalloffAtEachPointsDistance() {
		for (falloff in ProportionalFalloff.entries) {
			val coverages = brushCoverage(listOf(strip()), 10f, 0f, 25f, falloff)
			// Vertex 4 (distance 30) is outside the radius; Random falloff can also yield zero weight inside it.
			val expected =
				listOf(10f, 0f, 10f, 20f)
					.mapIndexed { vertexIndex, distance -> (0 to vertexIndex) to proportionalWeight(falloff, distance / 25f, vertexIndex) }
					.filter { (_, strength) -> strength > 0f }
					.toMap()

			assertEquals(expected, coverages.strengthsByPoint(), "$falloff")
		}
	}

	@Test
	fun aPointOnTheRingIsNotReached() {
		assertEquals(setOf(0, 1, 2), brushCoverage(listOf(strip()), 10f, 0f, 20f, ProportionalFalloff.Constant).reachedOf(0))
	}

	@Test
	fun nothingUnderTheRingGivesNoMesh() {
		val meshes = listOf(strip(), strip(y = 100f))

		assertTrue(brushCoverage(meshes, 20f, 50f, 40f, ProportionalFalloff.Smooth).isEmpty(), "between the two")
		assertTrue(brushCoverage(meshes, 15f, 3f, 4f, ProportionalFalloff.Smooth).isEmpty(), "inside one's bounds, on none of its points")
		assertTrue(brushCoverage(meshes, 20f, 50f, 40f, ProportionalFalloff.Smooth, nearestPiece(meshes, 20f, 50f)).isEmpty(), "a piece out of reach")
		assertTrue(brushCoverage(emptyList(), 0f, 0f, 10f, ProportionalFalloff.Smooth).isEmpty())
	}

	@Test
	fun everyMeshUnderTheRingIsReachedInOrder() {
		val coverages = brushCoverage(listOf(strip(), strip(y = 500f), strip(y = 5f)), 0f, 0f, 12f, ProportionalFalloff.Linear)

		assertEquals(listOf(0, 2), coverages.map { coverage -> coverage.meshIndex })
		assertEquals(setOf(0, 1), coverages.reachedOf(2))
	}

	@Test
	fun aPointThatMayNotMoveIsNotReached() {
		val coverages = brushCoverage(listOf(strip(canMove = booleanArrayOf(true, false, true, true, true))), 10f, 0f, 25f, ProportionalFalloff.Constant)

		assertEquals(setOf(0, 2, 3), coverages.reachedOf(0))
	}

	@Test
	fun aPointWithNoPlaceIsNotReached() {
		val positions = floatArrayOf(0f, 0f, Float.NaN, Float.NaN, 5f, 0f)
		val meshes = listOf(BrushMesh(positions, ElementTopology.ofTriangles(3, intArrayOf(0, 1, 2))))

		assertEquals(setOf(0, 2), brushCoverage(meshes, 0f, 0f, 10f, ProportionalFalloff.Constant).reachedOf(0))
		assertEquals(setOf(0, 2), brushCoverage(meshes, 0f, 0f, 10f, ProportionalFalloff.Constant, nearestPiece(meshes, 0f, 0f)).reachedOf(0))
	}

	@Test
	fun connectedOnlyLeavesTheOtherLipStill() {
		val meshes = listOf(mouth())
		val overTheUpperLip = nearestPiece(meshes, 20f, 1.5f)

		val everything = brushCoverage(meshes, 20f, 1.5f, 13f, ProportionalFalloff.Smooth)
		assertEquals(setOf(1, 2, 3, 6, 7, 8, 11, 12, 13, 16, 17, 18), everything.reachedOf(0), "both lips are under the ring")

		val connected = brushCoverage(meshes, 20f, 1.5f, 13f, ProportionalFalloff.Smooth, overTheUpperLip)
		assertEquals(setOf(1, 2, 3, 6, 7, 8), connected.reachedOf(0), "the lower lip is joined to the upper only outside it")
		assertEquals(everything.strengthsByPoint().filterKeys { (_, vertexIndex) -> vertexIndex < 10 }, connected.strengthsByPoint(), "and the upper keeps its strengths")

		assertEquals((0 until 22).toSet(), brushCoverage(meshes, 20f, 1.5f, 60f, ProportionalFalloff.Constant, overTheUpperLip).reachedOf(0), "a ring that takes in the corners joins them")
		assertEquals(setOf(0, 5, 10, 15, 20), brushCoverage(meshes, -2f, 1f, 9f, ProportionalFalloff.Constant, overTheUpperLip).reachedOf(0), "and so does one over a corner")
	}

	@Test
	fun aConnectedStrokeKeepsToThePieceUnderThePress() {
		// Two disconnected strips in mesh 0 and a third strip in mesh 1, each spaced 3 units apart in y.
		val twoStrips = BrushMesh(strip().positions + strip(y = 3f).positions, ElementTopology.ofTriangles(10, intArrayOf(0, 1, 2, 1, 2, 3, 2, 3, 4, 5, 6, 7, 6, 7, 8, 7, 8, 9)))
		val meshes = listOf(twoStrips, strip(y = 6f))

		assertEquals(setOf(0 to 5, 0 to 6, 0 to 7), brushCoverage(meshes, 10f, 3.5f, 12f, ProportionalFalloff.Constant, nearestPiece(meshes, 10f, 3.5f)).strengthsByPoint().keys)
		assertEquals(setOf(1 to 0, 1 to 1, 1 to 2), brushCoverage(meshes, 10f, 7f, 12f, ProportionalFalloff.Constant, nearestPiece(meshes, 10f, 7f)).strengthsByPoint().keys)

		// Pressing on the first strip and dragging onto the third stays restricted to the first strip.
		val pressed = nearestPiece(meshes, 10f, -1f)
		assertEquals(setOf(0 to 2, 0 to 3, 0 to 4), brushCoverage(meshes, 30f, 6f, 12f, ProportionalFalloff.Constant, pressed).strengthsByPoint().keys)
		assertTrue(brushCoverage(meshes, 30f, 14f, 12f, ProportionalFalloff.Constant, pressed).isEmpty())
	}

	@Test
	fun aConnectedStrokePressedBesideTheArtReachesItLater() {
		val meshes = listOf(strip())
		val piece = nearestPiece(meshes, -100f, 0f)

		assertTrue(brushCoverage(meshes, -100f, 0f, 15f, ProportionalFalloff.Constant, piece).isEmpty())
		assertEquals(setOf(0, 1), brushCoverage(meshes, 0f, 0f, 15f, ProportionalFalloff.Constant, piece).reachedOf(0))
	}

	@Test
	fun onlyPointsThatMayMoveChooseThePiece() {
		// The nearer strip is locked, so nearestPiece selects the second strip.
		val held = strip(canMove = BooleanArray(5))
		assertEquals(1, nearestPiece(listOf(held, strip(y = 20f)), 0f, 0f)?.meshIndex)

		// Same within one mesh: with the lower lip locked, a press nearer to it still selects the upper lip.
		val upperOnly = listOf(mouth(canMove = BooleanArray(22) { vertexIndex -> vertexIndex < 10 }))
		assertEquals(setOf(2, 7), brushCoverage(upperOnly, 20f, -1f, 8f, ProportionalFalloff.Constant, nearestPiece(upperOnly, 20f, -1f)).reachedOf(0))

		assertNull(nearestPiece(listOf(held), 0f, 0f), "nothing may move")
		assertNull(nearestPiece(emptyList(), 0f, 0f))
	}

	@Test
	fun thePieceIsTheOneOfTheNearestPointAndNotOfTheNearestBox() {
		// The second mesh's bounding box contains the press, but its vertices are farther away than the first mesh's.
		val beside = BrushMesh(floatArrayOf(6f, 0f, 9f, 0f, 9f, 3f), ElementTopology.ofTriangles(3, intArrayOf(0, 1, 2)))
		val around = BrushMesh(floatArrayOf(-20f, -20f, 20f, -20f, 0f, 20f), ElementTopology.ofTriangles(3, intArrayOf(0, 1, 2)))

		assertEquals(0, nearestPiece(listOf(beside, around), 0f, 0f)?.meshIndex)
		assertEquals(1, nearestPiece(listOf(around, beside), 0f, 0f)?.meshIndex)
		assertEquals(0, nearestPiece(listOf(beside, beside), 0f, 0f)?.meshIndex, "equally near ones go to the first")
	}

	@Test
	fun aPointThatMayNotMoveStillJoinsTheOnesBeyondIt() {
		// Three-vertex chain with the middle vertex locked.
		val chain = BrushMesh(floatArrayOf(0f, 0f, 10f, 0f, 20f, 0f), ElementTopology(3, IntArray(0), 3, intArrayOf(0, 1, 1, 2)), booleanArrayOf(true, false, true))

		assertEquals(setOf(0, 2), brushCoverage(listOf(chain), 0f, 0f, 25f, ProportionalFalloff.Constant, nearestPiece(listOf(chain), 0f, 0f)).reachedOf(0))
	}

	@Test
	fun edgesOfNoFaceJoinPointsToo() {
		// Strip with a loose edge chain extending from vertex 4 and an isolated vertex 7.
		val positions = strip().positions + floatArrayOf(40f, 10f, 40f, 20f, 30f, 10f)
		val mesh = BrushMesh(positions, ElementTopology(8, intArrayOf(0, 1, 2, 1, 2, 3, 2, 3, 4), 3, intArrayOf(4, 5, 5, 6)))

		assertEquals(setOf(3, 4, 5, 6), brushCoverage(listOf(mesh), 40f, 5f, 16f, ProportionalFalloff.Constant, nearestPiece(listOf(mesh), 40f, 5f)).reachedOf(0))
	}

	@Test
	fun aConnectedStrokeIsAsRoundOnALattice() {
		// 5x5 lattice spaced 10 units apart, brushed at the center.  Diagonal neighbors are ~14.1 units away in Euclidean
		// distance and 20 along grid edges.
		val layout = WarpLatticeLayout(4, 4)
		val positions = FloatArray(layout.pointCount * 2) { slot -> if (slot % 2 == 0) (slot / 2 % 5) * 10f else (slot / 2 / 5) * 10f }
		val meshes = listOf(BrushMesh(positions, ElementTopology.ofLattice(layout)))
		val free = brushCoverage(meshes, 20f, 20f, 15f, ProportionalFalloff.Linear)
		val connected = brushCoverage(meshes, 20f, 20f, 15f, ProportionalFalloff.Linear, nearestPiece(meshes, 20f, 20f))

		assertEquals(setOf(6, 7, 8, 11, 12, 13, 16, 17, 18), connected.reachedOf(0))
		assertEquals(free.strengthsByPoint(), connected.strengthsByPoint())
		assertEquals(1f - sqrt(200f) / 15f, connected.strengthsByPoint().getValue(0 to 6), 1e-6f)
	}

	@Test
	fun skippingByBoundsAndWalkingEdgesMatchMeasuringEveryPoint() {
		val random = Random(20261231)
		var reachedInAll = 0

		for (round in 0 until 300) {
			val meshes =
				List(random.nextInt(1, 6)) {
					val vertexCount = random.nextInt(3, 30)
					val originX = random.nextInt(-40, 40)
					val originY = random.nextInt(-40, 40)
					val positions = FloatArray(vertexCount * 2) { slot -> (if (slot % 2 == 0) originX else originY) + random.nextInt(0, 25) * 0.75f }
					val triangles = IntArray(random.nextInt(0, vertexCount) * 3) { random.nextInt(vertexCount) }
					BrushMesh(positions, ElementTopology.ofTriangles(vertexCount, triangles), if (random.nextBoolean()) BooleanArray(vertexCount) { random.nextInt(4) > 0 } else null)
				}
			val x = random.nextInt(-40, 60).toFloat()
			val y = random.nextInt(-40, 60).toFloat()
			val piece = nearestPiece(meshes, random.nextInt(-40, 60).toFloat(), random.nextInt(-40, 60).toFloat())

			for (radius in floatArrayOf(0.75f, 5f, 18f, 90f)) {
				val expected = everyPointMeasured(meshes, x, y, radius)
				assertEquals(expected, brushCoverage(meshes, x, y, radius, ProportionalFalloff.Sharp).strengthsByPoint(), "round $round, radius $radius")
				val expectedOfThePiece = if (piece == null) emptyMap() else joinedOnes(expected, meshes, x, y, radius, piece)
				assertEquals(expectedOfThePiece, brushCoverage(meshes, x, y, radius, ProportionalFalloff.Sharp, piece).strengthsByPoint(), "round $round, radius $radius, connected")
				reachedInAll += expected.size
			}
		}

		assertTrue(reachedInAll > 10_000, "the rounds reached enough points to tell, got $reachedInAll")
	}

	/** Brute-force reference computing every movable vertex's strength without bounds culling, keyed by (meshIndex, vertexIndex). */
	private fun everyPointMeasured(meshes: List<BrushMesh>, x: Float, y: Float, radius: Float): Map<Pair<Int, Int>, Float> {
		val strengths = LinkedHashMap<Pair<Int, Int>, Float>()

		for ((meshIndex, mesh) in meshes.withIndex()) {
			for (vertexIndex in 0 until mesh.positions.size / 2) {
				val deltaX = mesh.positions[vertexIndex * 2] - x
				val deltaY = mesh.positions[vertexIndex * 2 + 1] - y
				val strength = proportionalWeight(ProportionalFalloff.Sharp, sqrt(deltaX * deltaX + deltaY * deltaY) / radius, vertexIndex)

				if (strength > 0f && mesh.canMove?.get(vertexIndex) != false) {
					strengths[meshIndex to vertexIndex] = strength
				}
			}
		}

		return strengths
	}

	/** Filters [reached] to vertices reachable from the piece's nearest movable vertex via edges inside the brush radius. */
	private fun joinedOnes(reached: Map<Pair<Int, Int>, Float>, meshes: List<BrushMesh>, x: Float, y: Float, radius: Float, piece: BrushPiece): Map<Pair<Int, Int>, Float> {
		val mesh = meshes[piece.meshIndex]

		fun distanceSquared(vertexIndex: Int): Float = (mesh.positions[vertexIndex * 2] - x).let { deltaX -> deltaX * deltaX } + (mesh.positions[vertexIndex * 2 + 1] - y).let { deltaY -> deltaY * deltaY }

		val start = (0 until mesh.positions.size / 2).filter { vertexIndex -> piece.contains[vertexIndex] && mesh.canMove?.get(vertexIndex) != false }.minBy { vertexIndex -> distanceSquared(vertexIndex) }

		if (distanceSquared(start) >= radius * radius) {
			return emptyMap()
		}

		val joined = hashSetOf(start)

		do {
			val added =
				mesh.topology.edges.flatMap { edge -> listOf(edge.endpointLow to edge.endpointHigh, edge.endpointHigh to edge.endpointLow) }
					.filter { (from, to) -> from in joined && to !in joined && distanceSquared(to) < radius * radius }
					.map { (_, to) -> to }
			joined.addAll(added)
		} while (added.isNotEmpty())

		return reached.filterKeys { (meshIndex, vertexIndex) -> meshIndex == piece.meshIndex && vertexIndex in joined }
	}
}