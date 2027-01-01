package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.ElementTopology
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.hasRelaxMethods
import org.umamo.edit.worksInPlace
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Tests that a stroke computed pass by pass comes out as it does at once, for every brush. */
class BrushProgressTest {
	/** Every brush, with each method it has. */
	private val painted = BrushKind.entries.flatMap { brush -> (if (brush.hasRelaxMethods) RelaxMethod.entries else listOf(RelaxMethod.Laplacian)).map { method -> brush to method } }

	/** Four rough grids of triangles that overlap a little, each with another shape to follow and some points that may not move. */
	private val meshes: List<BrushMesh> =
		Random(20270101).let { random ->
			List(4) { meshIndex ->
				val side = 7
				val positions = FloatArray(side * side * 2) { slot -> (if (slot % 2 == 0) slot / 2 % side * 6f + meshIndex * 30f else slot / 2 / side * 6f) + random.nextFloat() * 3f }
				val followed = FloatArray(side * side * 2) { slot -> (if (slot % 2 == 0) slot / 2 % side * 8f else slot / 2 / side * 5f) + random.nextFloat() }
				val corners = (0 until side - 1).flatMap { row -> (0 until side - 1).map { column -> row * side + column } }
				val triangles = corners.flatMap { corner -> listOf(corner, corner + 1, corner + side, corner + 1, corner + side + 1, corner + side) }
				BrushMesh(positions, ElementTopology.ofTriangles(side * side, triangles.toIntArray()), if (meshIndex % 2 == 0) BooleanArray(side * side) { random.nextInt(5) > 0 } else null) { followed }
			}
		}

	/** A wandering path whose size changes along it, with some samples held. */
	private fun path(seed: Int): List<BrushSample> = Random(seed).let { random -> List(20) { BrushSample(random.nextFloat() * 120f, random.nextFloat() * 40f, 10f + random.nextFloat() * 15f, isHeld = random.nextInt(5) == 0) } }

	/** Computes every mesh of a pass, last mesh first, since no order is promised. */
	private fun BrushPass.computedAll(): List<MovedMesh> = progress.meshes.reversed().map { mesh -> computed(mesh) }.reversed()

	/** The dabs of a whole stroke applied to one mesh by the brushes' own math. */
	private fun byItsOwnMath(brush: BrushKind, stroke: BrushStroke, mesh: BrushMesh, piece: BrushPiece?): FloatArray {
		if (brush == BrushKind.Grab) {
			return stroke.grabbed(mesh, piece)
		}

		val dabs = stroke.dabs()

		return stroke.meshAfter(brush, mesh, dabs + listOfNotNull(if (brush.worksInPlace) null else stroke.unfinishedStep(dabs)), piece).positions
	}

	@Test
	fun passesThatGoOnFromOneAnotherGiveTheWholeStroke() {
		for ((brush, method) in painted) {
			for (connectedOnly in listOf(false, true)) {
				for (seed in 0 until 4) {
					val whole = BrushStroke(path(seed), 0.8f, ProportionalFalloff.Smooth, connectedOnly, relaxMethod = method)
					var progress = BrushProgress.atPress(whole, meshes)

					for (sampleCount in 1..whole.samples.size) {
						val stroke = whole.copy(samples = whole.samples.take(sampleCount))
						val pass = BrushPass(brush, stroke, progress)
						val computed = pass.computedAll()
						val atOnce = BrushPass(brush, stroke, meshes).computedAll()
						val name = "$brush by $method, connected $connectedOnly, seed $seed, $sampleCount samples"
						assertEquals(atOnce.size, computed.size, name)

						for ((slot, expected) in atOnce.withIndex()) {
							assertEquals(expected.mesh.meshIndex, computed[slot].mesh.meshIndex, name)
							assertContentEquals(expected.positions, computed[slot].positions, name)
							assertEquals(expected.moved, computed[slot].moved, name)
						}

						// Some results come too late to go on from, as when the drive worker skips a request.
						if (sampleCount % 3 != 0) {
							progress = pass.progressAfter(computed)
						}
					}

					assertTrue(BrushPass(brush, whole, meshes).computedAll().any { mesh -> mesh.moved.isNotEmpty() }, "fixture: $brush, seed $seed moves something")
				}
			}
		}
	}

	@Test
	fun aPassIsTheBrushesOwnMathOverTheWholeStroke() {
		for ((brush, method) in painted) {
			for (connectedOnly in listOf(false, true)) {
				val stroke = BrushStroke(path(7), 0.8f, ProportionalFalloff.Smooth, connectedOnly, relaxMethod = method)
				val piece = if (connectedOnly) nearestPiece(meshes, stroke.samples.first().x, stroke.samples.first().y) else null
				val computed = BrushPass(brush, stroke, meshes).computedAll()
				assertEquals(if (piece == null) meshes.indices.toList() else listOf(piece.meshIndex), computed.map { mesh -> mesh.mesh.meshIndex }, "$brush, connected $connectedOnly: the meshes in reach")

				for (mesh in computed) {
					assertContentEquals(byItsOwnMath(brush, stroke, meshes[mesh.mesh.meshIndex], piece), mesh.positions, "$brush by $method, mesh ${mesh.mesh.meshIndex}, connected $connectedOnly")
				}
			}
		}
	}

	@Test
	fun movedPointsAreTheOnesThatAreSomewhereElse() {
		for ((brush, method) in painted) {
			for (mesh in BrushPass(brush, BrushStroke(path(2), 0.8f, ProportionalFalloff.Smooth, relaxMethod = method), meshes).computedAll()) {
				val pressed = mesh.mesh.pressed.positions
				val expected = (0 until mesh.mesh.pointCount).filter { pointIndex -> pressed[pointIndex * 2] != mesh.positions[pointIndex * 2] || pressed[pointIndex * 2 + 1] != mesh.positions[pointIndex * 2 + 1] }

				assertEquals(expected, mesh.moved.toList(), "$brush by $method, mesh ${mesh.mesh.meshIndex}")
			}
		}
	}

	/** The last bit of the way to the pointer shows, and the next pass does not start from it. */
	@Test
	fun theUnfinishedStepIsNotCarriedOver() {
		val stroke = BrushStroke(listOf(BrushSample(20f, 20f, 15f), BrushSample(30f, 20f, 15f)), 1f, ProportionalFalloff.Smooth)
		val pass = BrushPass(BrushKind.Push, stroke, meshes)
		val computed = pass.computedAll()
		val moved = computed.first { mesh -> mesh.moved.isNotEmpty() }

		assertNotEquals(moved.positions.toList(), moved.mesh.finished.positions.toList())
		assertEquals(stroke.dabs().size, pass.progressAfter(computed).dabCount)
	}

	@Test
	fun grabStartsOverFromThePressEveryTime() {
		val there = BrushStroke(listOf(BrushSample(20f, 20f, 15f), BrushSample(50f, 30f, 15f)), 1f, ProportionalFalloff.Smooth)
		val pass = BrushPass(BrushKind.Grab, there, meshes)
		val computed = pass.computedAll()
		assertTrue(computed.any { mesh -> mesh.moved.isNotEmpty() }, "fixture: the stroke moves something")
		assertSame(pass.progress, pass.progressAfter(computed))

		val andBack = there.copy(samples = there.samples + there.samples.first())
		val back = BrushPass(BrushKind.Grab, andBack, pass.progressAfter(computed)).computedAll()
		assertTrue(back.all { mesh -> mesh.moved.isEmpty() }, "back where it was pressed, it moves nothing")
	}

	/** A point without a place is never reached, and its NaN does not count as a move. */
	@Test
	fun aPointWithoutAPlaceHasNotMoved() {
		val mesh = BrushMesh(floatArrayOf(0f, 0f, Float.NaN, Float.NaN, 8f, 0f), ElementTopology.ofTriangles(3, intArrayOf(0, 1, 2)))

		for (brush in listOf(BrushKind.Grab, BrushKind.Push)) {
			val stroke = BrushStroke(listOf(BrushSample(0f, 0f, 10f), BrushSample(5f, 5f, 10f)), 1f, ProportionalFalloff.Constant)

			assertEquals(setOf(0, 2), BrushPass(brush, stroke, listOf(mesh)).computedAll().single().moved, "$brush")
		}
	}

	@Test
	fun withNothingFreeToMoveNothingIsComputed() {
		val held = BrushMesh(floatArrayOf(0f, 0f, 5f, 0f), ElementTopology.unconnected(2), BooleanArray(2))

		for (brush in BrushKind.entries) {
			for (connectedOnly in listOf(false, true)) {
				val stroke = BrushStroke(listOf(BrushSample(0f, 0f, 10f), BrushSample(5f, 5f, 10f)), 1f, ProportionalFalloff.Constant, connectedOnly)
				val moved = BrushPass(brush, stroke, listOf(held)).computedAll().single()

				assertTrue(moved.moved.isEmpty(), "$brush, connected $connectedOnly")
				assertSame(held.positions, moved.positions, "$brush, connected $connectedOnly")
			}
		}
	}
}