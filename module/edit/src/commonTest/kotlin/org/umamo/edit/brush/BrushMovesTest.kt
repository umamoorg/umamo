package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.ProportionalInfluence
import org.umamo.edit.transform.applyOperator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// Tests Grab, Push, and Pinch brush deformation behavior.

class BrushMovesTest {
	/** Unconnected point mesh at the given coordinates. */
	private fun points(vararg positions: Float, canMove: BooleanArray? = null): BrushMesh = BrushMesh(positions, ElementTopology.unconnected(positions.size / 2), canMove)

	/** Constant-radius stroke through the given coordinates. */
	private fun strokeThrough(vararg places: Pair<Float, Float>, radius: Float = 10f, strength: Float = 1f, falloff: ProportionalFalloff = ProportionalFalloff.Smooth): BrushStroke =
		BrushStroke(places.map { (x, y) -> BrushSample(x, y, radius) }, strength, falloff)

	/** Applies the entire Push stroke at once, including any trailing partial step. */
	private fun BrushStroke.pushedWhole(meshes: List<BrushMesh>): List<BrushMesh> {
		val press = samples.first()
		val dabs = dabs()

		return pushed(meshes, dabs + listOfNotNull(unfinishedStep(dabs)), if (connectedOnly) nearestPiece(meshes, press.x, press.y) else null)
	}

	/** Applies the Grab stroke through [applyOperator] using [MeshOperatorKind.Grab]. */
	private fun BrushStroke.grabbed(meshes: List<BrushMesh>): List<FloatArray> =
		grabInfluences(meshes).mapIndexed { meshIndex, influences -> applyOperator(MeshOperatorKind.Grab, meshes[meshIndex].positions, emptyList(), grabParameters(), influences) }

	private val randomMeshes: List<BrushMesh> =
		Random(20261231).let { random ->
			List(6) { meshIndex ->
				val vertexCount = 40
				BrushMesh(
					FloatArray(vertexCount * 2) { random.nextFloat() * 60f + meshIndex * 5f },
					ElementTopology.ofTriangles(vertexCount, IntArray(60) { random.nextInt(vertexCount) }),
					if (meshIndex % 2 == 0) BooleanArray(vertexCount) { random.nextInt(4) > 0 } else null,
				)
			}
		}

	private fun randomPath(seed: Int): List<BrushSample> = Random(seed).let { random -> List(25) { BrushSample(random.nextFloat() * 80f, random.nextFloat() * 80f, 6f + random.nextFloat() * 20f, isHeld = random.nextInt(6) == 0) } }

	@Test
	fun grabMovesEachPointByItsShareOfTheWholeMove() {
		val meshes = listOf(points(0f, 0f, 5f, 0f, 20f, 0f), points(500f, 0f), points(0f, 2.5f))
		val stroke = strokeThrough(0f to 0f, 3f to 40f, 8f to -4f, strength = 0.5f, falloff = ProportionalFalloff.Linear)
		val grabbed = stroke.grabbed(meshes)

		// Linear falloff at 0, 5, and 2.5 over radius 10 gives 1, 0.5, and 0.75, each halved by strength; the vertex at
		// distance 20 is outside the radius.
		assertContentEquals(floatArrayOf(4f, -2f, 5f + 2f, -1f, 20f, 0f), grabbed[0])
		assertContentEquals(floatArrayOf(500f, 0f), grabbed[1])
		assertContentEquals(floatArrayOf(3f, 2.5f - 1.5f), grabbed[2])
	}

	@Test
	fun grabTurnsAboutThePress() {
		val influences = strokeThrough(1f to 2f, 30f to 30f).grabInfluences(listOf(points(1f, 2f), points(500f, 0f)))

		assertEquals(listOf(mapOf(0 to ProportionalInfluence(1f, 1f, 2f)), emptyMap()), influences)
	}

	@Test
	fun grabReadsOnlyWhereTheStrokeBeganWhereItIsAndTheSizeItHasNow() {
		val press = BrushSample(30f, 30f, 8f)
		val now = BrushSample(50f, 10f, 25f)
		val straight = BrushStroke(listOf(press, now), 0.7f, ProportionalFalloff.Sphere)
		val wandering = straight.copy(samples = listOf(press) + randomPath(1) + now)
		val pressedLarger = straight.copy(samples = listOf(press.copy(radius = 60f), now))

		for (meshIndex in randomMeshes.indices) {
			assertContentEquals(straight.grabbed(randomMeshes)[meshIndex], wandering.grabbed(randomMeshes)[meshIndex])
			assertContentEquals(straight.grabbed(randomMeshes)[meshIndex], pressedLarger.grabbed(randomMeshes)[meshIndex])
		}

		assertTrue(straight.grabInfluences(randomMeshes).sumOf { influences -> influences.size } > 20, "enough points are carried to tell")
	}

	@Test
	fun grabWithConnectedOnlyCarriesOnePiece() {
		val twoPieces = BrushMesh(floatArrayOf(0f, 0f, 4f, 0f, 0f, 3f, 4f, 3f), ElementTopology(4, IntArray(0), 3, intArrayOf(0, 1, 2, 3)))
		val stroke = strokeThrough(1f to 0f, 1f to 50f, falloff = ProportionalFalloff.Constant)

		assertEquals(setOf(0, 1, 2, 3), stroke.grabInfluences(listOf(twoPieces)).single().keys)
		assertEquals(setOf(0, 1), stroke.copy(connectedOnly = true).grabInfluences(listOf(twoPieces)).single().keys)
	}

	@Test
	fun pushCarriesAPointAtTheMiddleAllTheWay() {
		// 47.3 is not a multiple of the dab spacing (2), so reaching it requires the trailing partial step.  The vertex also
		// exits its mesh's initial bounding box immediately.
		val end = strokeThrough(0f to 0f, 47.3f to 0f).pushedWhole(listOf(points(0f, 0f))).single().positions

		assertEquals(47.3f, end[0], 1e-3f)
		assertEquals(0f, end[1])
	}

	@Test
	fun pushLeavesAPointNearTheEdgeBehindAndTakesOnesInItsWay() {
		val end = strokeThrough(0f to 0f, 60f to 0f).pushedWhole(listOf(points(0f, 9f, 30f, 1f, 30f, 11f, -9f, 0f))).single().positions

		assertTrue(end[0] > 0f && end[0] < 10f, "9 from the path it is let go soon, got ${end[0]}")
		assertTrue(end[2] > 50f && end[2] < 70f, "30 ahead and almost on the path it is taken along, got ${end[2]}")
		assertEquals(30f, end[4], "outside the ring's reach it stays")
		assertTrue(end[6] > -9f && end[6] < 0f, "behind the brush it is let go, got ${end[6]}")
		assertEquals(listOf(9f, 1f, 11f, 0f), listOf(end[1], end[3], end[5], end[7]), "a level stroke moves nothing up or down")
	}

	@Test
	fun lessStrengthPushesLess() {
		val meshes = listOf(points(0f, 0f))
		val full = strokeThrough(0f to 0f, 30f to 0f).pushedWhole(meshes).single().positions[0]
		val half = strokeThrough(0f to 0f, 30f to 0f, strength = 0.5f).pushedWhole(meshes).single().positions[0]

		assertEquals(30f, full, 1e-3f)
		assertTrue(half > 2f && half < 15f, "got $half")
		assertContentEquals(meshes.single().positions, strokeThrough(0f to 0f, 30f to 0f, strength = 0f).pushedWhole(meshes).single().positions)
	}

	@Test
	fun aStrokePushedEventByEventIsTheSameAsAtOnce() {
		for (connectedOnly in listOf(false, true)) {
			for (seed in 0 until 12) {
				val samples = randomPath(seed)
				val piece = if (connectedOnly) nearestPiece(randomMeshes, samples.first().x, samples.first().y) else null
				var finished = randomMeshes
				var dabCount = 0

				for (sampleCount in 1..samples.size) {
					val stroke = BrushStroke(samples.take(sampleCount), 0.8f, ProportionalFalloff.Smooth, connectedOnly)
					val dabs = stroke.dabs()

					// Skip periodic events to mirror worker coalescing when a newer sample arrives.
					if (sampleCount % 3 != 0) {
						finished = stroke.pushed(finished, dabs.drop(dabCount), piece)
						dabCount = dabs.size
					}

					val shown = stroke.pushed(finished, dabs.drop(dabCount) + listOfNotNull(stroke.unfinishedStep(dabs)), piece)
					val atOnce = stroke.pushedWhole(randomMeshes)

					for (meshIndex in shown.indices) {
						assertContentEquals(atOnce[meshIndex].positions, shown[meshIndex].positions, "seed $seed, $sampleCount samples, mesh $meshIndex, connected $connectedOnly")
					}
				}

				assertTrue(finished.indices.any { meshIndex -> finished[meshIndex] !== randomMeshes[meshIndex] }, "seed $seed moved something")
			}
		}
	}

	@Test
	fun pushingEachMeshOnItsOwnIsTheSame() {
		val stroke = BrushStroke(randomPath(3), 1f, ProportionalFalloff.Smooth)
		val together = stroke.pushedWhole(randomMeshes)

		for ((meshIndex, mesh) in randomMeshes.withIndex()) {
			assertContentEquals(together[meshIndex].positions, stroke.pushedWhole(listOf(mesh)).single().positions, "mesh $meshIndex")
		}
	}

	@Test
	fun howOftenThePointerReportedMakesNoDifferenceToPush() {
		fun along(sampleCount: Int): BrushStroke = BrushStroke(List(sampleCount) { sampleIndex -> BrushSample(5f + 61f * sampleIndex / (sampleCount - 1), 30f, 15f) }, 1f, ProportionalFalloff.Smooth)
		val few = along(5).pushedWhole(randomMeshes)
		val many = along(80).pushedWhole(randomMeshes)

		for (meshIndex in few.indices) {
			for (slot in few[meshIndex].positions.indices) {
				assertEquals(few[meshIndex].positions[slot], many[meshIndex].positions[slot], 0.01f, "mesh $meshIndex slot $slot")
			}
		}
	}

	@Test
	fun aPointThatMayNotMoveStays() {
		for (seed in 0 until 12) {
			val stroke = BrushStroke(randomPath(seed), 1f, ProportionalFalloff.Constant)
			val pushed = stroke.pushedWhole(randomMeshes).map { mesh -> mesh.positions }

			for (moved in listOf(pushed, stroke.grabbed(randomMeshes))) {
				for ((meshIndex, mesh) in randomMeshes.withIndex()) {
					for (vertexIndex in 0 until mesh.positions.size / 2) {
						if (mesh.canMove?.get(vertexIndex) == false) {
							assertEquals(mesh.positions[vertexIndex * 2] to mesh.positions[vertexIndex * 2 + 1], moved[meshIndex][vertexIndex * 2] to moved[meshIndex][vertexIndex * 2 + 1])
						}
					}
				}
			}
		}
	}

	@Test
	fun pushWithConnectedOnlyKeepsToItsPiece() {
		// Two disconnected pieces 3 units apart in one mesh; the stroke starts on the first and crosses the second.
		val twoPieces = BrushMesh(floatArrayOf(0f, 0f, 4f, 0f, 0f, 3f, 4f, 3f), ElementTopology(4, IntArray(0), 3, intArrayOf(0, 1, 2, 3)))
		val end = strokeThrough(1f to 0f, 1f to 20f).copy(connectedOnly = true).pushedWhole(listOf(twoPieces)).single().positions

		assertTrue(end[1] > 5f && end[3] > 5f, "the first piece went along, got ${end[1]} and ${end[3]}")
		assertEquals(listOf(0f, 3f, 4f, 3f), end.drop(4))
	}

	@Test
	fun pushLeavesWhatItWasGivenAlone() {
		val near = points(0f, 0f, 5f, 0f)
		val far = points(500f, 500f)
		val stroke = strokeThrough(0f to 0f, 30f to 0f)
		val pushed = stroke.pushedWhole(listOf(near, far))

		assertContentEquals(floatArrayOf(0f, 0f, 5f, 0f), near.positions)
		assertNotSame(near, pushed[0])
		assertSame(near.topology, pushed[0].topology)
		assertSame(far, pushed[1], "a mesh nothing moved is the same one")

		val pressedOnly = strokeThrough(0f to 0f)
		assertSame(near, pressedOnly.pushed(listOf(near), pressedOnly.dabs()).single(), "a press alone pushes nothing")
	}

	@Test
	fun theUnfinishedStepIsWhatIsLeftOfThePath() {
		val partway = strokeThrough(0f to 0f, 5f to 0f)
		val left = assertNotNull(partway.unfinishedStep(partway.dabs()))
		assertEquals(4f, left.fromX, 1e-5f)
		assertEquals(5f to 0f, left.x to left.y)

		val resized = BrushStroke(listOf(BrushSample(0f, 0f, 10f), BrushSample(1f, 0f, 30f, 0.5f)), 1f, ProportionalFalloff.Smooth)
		assertEquals(BrushDab(1f, 0f, 30f, 0.5f, 0f, 0f), resized.unfinishedStep(resized.dabs()), "it has the size and pressure of now")

		val pressedOnly = strokeThrough(3f to 3f)
		assertNull(pressedOnly.unfinishedStep(pressedOnly.dabs()))

		val held = BrushStroke(listOf(BrushSample(0f, 0f, 10f), BrushSample(1f, 0f, 10f, isHeld = true)), 1f, ProportionalFalloff.Smooth)
		assertNull(held.unfinishedStep(held.dabs()), "a held dab is where the pointer is")
	}

	/** A stroke pressed at the origin with [dabCount] dabs there, of radius 10. */
	private fun pinchHeld(dabCount: Int = 1, strength: Float = 1f, isInverted: Boolean = false, falloff: ProportionalFalloff = ProportionalFalloff.Linear): BrushStroke =
		BrushStroke(List(dabCount) { dabIndex -> BrushSample(0f, 0f, 10f, isHeld = dabIndex > 0) }, strength, falloff, isInverted = isInverted)

	/** Applies the whole Pinch stroke at once to one mesh. */
	private fun BrushStroke.pinchedWhole(mesh: BrushMesh): FloatArray {
		val piece = if (connectedOnly) samples.first().let { press -> nearestPiece(listOf(mesh), press.x, press.y) } else null

		return meshAfter(BrushKind.Pinch, mesh, dabs(), piece).positions
	}

	private fun assertPositions(expected: List<Float>, actual: FloatArray, message: String) {
		assertEquals(expected.size, actual.size, message)

		for ((slot, value) in expected.withIndex()) {
			assertEquals(value, actual[slot], 1e-5f, "$message, slot $slot")
		}
	}

	@Test
	fun pinchDrawsPointsAShareOfTheWayToTheMiddle() {
		// Linear falloff over radius 10 gives 1, 0.5, 0.5, and nothing at the edge and past it.
		val mesh = points(0f, 0f, 5f, 0f, 3f, -4f, 10f, 0f, 0f, 12f)

		assertPositions(listOf(0f, 0f, 4.75f, 0f, 2.85f, -3.8f, 10f, 0f, 0f, 12f), pinchHeld().pinchedWhole(mesh), "a tenth of the way, by falloff")
		assertPositions(listOf(0f, 0f, 4.875f, 0f, 2.925f, -3.9f, 10f, 0f, 0f, 12f), pinchHeld(strength = 0.5f).pinchedWhole(mesh), "half the strength, half as far")
		assertPositions(listOf(0f, 0f, 5.25f, 0f, 3.15f, -4.2f, 10f, 0f, 0f, 12f), pinchHeld(isInverted = true).pinchedWhole(mesh), "inverted, as far the other way")
	}

	@Test
	fun pinchLeavesAMeshItDoesNotMoveAsItIs() {
		val mesh = points(0f, 0f, 50f, 0f)

		for (isInverted in listOf(false, true)) {
			assertSame(mesh, pinchHeld(5, isInverted = isInverted).meshAfter(BrushKind.Pinch, mesh, pinchHeld(5).dabs()), "a point in the middle has nowhere to go")
			assertSame(mesh, pinchHeld(strength = 0f, isInverted = isInverted).meshAfter(BrushKind.Pinch, mesh, pinchHeld().dabs()))
		}
	}

	/**
	 * However long it is held, points close in on the middle without passing it, and spread out no farther than a dab past the
	 * edge.  They keep their order as well, except where an inverted brush ends at once: past its edge one point can stop
	 * short of where the next one lands.
	 */
	@Test
	fun aLongPinchKeepsPointsInOrder() {
		val mesh = points(-9f, 0f, -4f, 0f, -1f, 0f, 2f, 0f, 6f, 0f, 9.5f, 0f)

		for (falloff in listOf(ProportionalFalloff.Smooth, ProportionalFalloff.Linear, ProportionalFalloff.Sharp, ProportionalFalloff.Constant)) {
			for (isInverted in listOf(false, true)) {
				val after = pinchHeld(200, isInverted = isInverted, falloff = falloff).pinchedWhole(mesh).filterIndexed { slot, _ -> slot % 2 == 0 }
				val name = "$falloff, inverted $isInverted: $after"

				if (falloff != ProportionalFalloff.Constant || !isInverted) {
					assertEquals(after.sorted(), after, name)
				}

				assertTrue(after.take(3).all { x -> x <= 0f } && after.drop(3).all { x -> x >= 0f }, name)
				assertTrue(after.all { x -> x in -11.1f..11.1f }, name)
			}
		}
	}

	@Test
	fun aPassOfPinchGathersPointsTowardItsPath() {
		val mesh = points(30f, 5f, 30f, -5f, 30f, 0f)
		val path = strokeThrough(0f to 0f, 60f to 0f, strength = 0.5f)
		val gathered = path.pinchedWhole(mesh)
		val spread = path.copy(isInverted = true).pinchedWhole(mesh)

		assertTrue(gathered[1] in 4f..4.8f && gathered[3] in -4.8f..-4f, "got ${gathered[1]} and ${gathered[3]}")
		assertTrue(spread[1] in 5.2f..6f && spread[3] in -6f..-5.2f, "got ${spread[1]} and ${spread[3]}")
		assertEquals(listOf(0f, 0f), listOf(gathered[5], spread[5]), "a point on the path stays on it")
	}

	@Test
	fun pinchMovesOnlyWhatItMay() {
		val held = points(5f, 0f, 0f, 5f, canMove = booleanArrayOf(false, true))
		val twoPieces = BrushMesh(floatArrayOf(1f, 0f, 4f, 0f, 1f, 3f, 4f, 3f), ElementTopology(4, IntArray(0), 3, intArrayOf(0, 1, 2, 3)))
		val connected = pinchHeld().copy(connectedOnly = true).pinchedWhole(twoPieces)

		assertPositions(listOf(5f, 0f, 0f, 4.75f), pinchHeld().pinchedWhole(held), "the first may not move")
		assertTrue(connected[0] < 1f && connected[2] < 4f, "the piece under the press is gathered")
		assertEquals(listOf(1f, 3f, 4f, 3f), connected.drop(4), "the other piece stays")
	}

	@Test
	fun aStrokePinchedEventByEventIsTheSameAsAtOnce() {
		for (seed in 0 until 8) {
			val samples = randomPath(seed)
			val mesh = randomMeshes[seed % randomMeshes.size]
			var finished = mesh
			var dabCount = 0

			for (sampleCount in 1..samples.size) {
				val stroke = BrushStroke(samples.take(sampleCount), 0.8f, ProportionalFalloff.Smooth, isInverted = seed % 2 == 0)
				val dabs = stroke.dabs()

				// Some events are skipped, as the drive worker does when a newer one arrives.
				if (sampleCount % 3 != 0) {
					finished = stroke.meshAfter(BrushKind.Pinch, finished, dabs.drop(dabCount))
					dabCount = dabs.size
				}

				assertContentEquals(stroke.pinchedWhole(mesh), stroke.meshAfter(BrushKind.Pinch, finished, dabs.drop(dabCount)).positions, "seed $seed, $sampleCount samples")
			}

			assertNotSame(mesh, finished, "fixture: seed $seed moved something")
		}
	}

	/** One mesh at a time, wherever it is in the stroke's list, Push gives what it gives over all of them. */
	@Test
	fun aMeshOnItsOwnIsWhatItIsAmongTheOthers() {
		for (connectedOnly in listOf(false, true)) {
			val stroke = BrushStroke(randomPath(5), 1f, ProportionalFalloff.Smooth, connectedOnly)
			val press = stroke.samples.first()
			val piece = if (connectedOnly) assertNotNull(nearestPiece(randomMeshes, press.x, press.y)) else null
			val together = stroke.pushed(randomMeshes, stroke.dabs(), piece)

			for ((meshIndex, mesh) in randomMeshes.withIndex()) {
				if (piece == null || piece.meshIndex == meshIndex) {
					assertContentEquals(together[meshIndex].positions, stroke.meshAfter(BrushKind.Push, mesh, stroke.dabs(), piece).positions, "mesh $meshIndex, connected $connectedOnly")
				}
			}

			assertTrue(together.indices.any { meshIndex -> together[meshIndex] !== randomMeshes[meshIndex] }, "fixture: the stroke moves something")
		}
	}
}