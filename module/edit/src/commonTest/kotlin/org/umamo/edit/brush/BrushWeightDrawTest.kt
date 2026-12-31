package org.umamo.edit.brush

import org.umamo.edit.ElementTopology
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.proportionalWeight
import org.umamo.edit.weight.WEIGHT_RIG_LOWER
import org.umamo.edit.weight.WEIGHT_RIG_SIDE
import org.umamo.edit.weight.WEIGHT_RIG_UPPER
import org.umamo.edit.weight.WEIGHT_RIG_VERTEX_COUNT
import org.umamo.edit.weight.WeightEditRules
import org.umamo.edit.weight.weightRigInfluence
import org.umamo.edit.weight.weightRigRest
import org.umamo.edit.weight.weightsAt
import org.umamo.edit.weight.withGroupWeights
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.SkinBinding
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

// Tests that a brush over weights fits the same stroke and coverage as one over positions.  The Draw brush here exists
// only for them: each point takes its strongest dab, and is blended that far from its weight at the press toward the
// brush's.

class BrushWeightDrawTest {
	/** The weight rig's strip laid out: points 0 and 1 at x 0, 2 and 3 at x 10, 4 and 5 at x 20, the odd ones 10 above. */
	private fun strip(canMove: BooleanArray? = null): BrushMesh =
		BrushMesh(floatArrayOf(0f, 0f, 0f, 10f, 10f, 0f, 10f, 10f, 20f, 0f, 20f, 10f), ElementTopology.ofTriangles(WEIGHT_RIG_VERTEX_COUNT, intArrayOf(0, 1, 2, 1, 3, 2, 2, 3, 4, 3, 5, 4)), canMove)

	/** Every point half on the upper bone, with the first four a quarter on the side bone, and none on the lower. */
	private val skin: SkinBinding =
		SkinBinding(
			listOf(
				weightRigInfluence(WEIGHT_RIG_UPPER, intArrayOf(0, 1, 2, 3, 4, 5), FloatArray(6) { 0.5f }),
				weightRigInfluence(WEIGHT_RIG_SIDE, intArrayOf(0, 1, 2, 3), FloatArray(4) { 0.25f }, base = 200f),
				weightRigInfluence(WEIGHT_RIG_LOWER, IntArray(0), FloatArray(0), base = 300f),
			),
		)

	private fun strokeThrough(vararg places: Pair<Float, Float>, falloff: ProportionalFalloff = ProportionalFalloff.Smooth): BrushStroke = BrushStroke(places.map { (x, y) -> BrushSample(x, y, 10f) }, 1f, falloff)

	/** The strongest any of the dabs is on each point of the mesh, no less than [before] had it. */
	private fun BrushStroke.strongest(mesh: BrushMesh, dabs: List<BrushDab> = dabs(), before: FloatArray = FloatArray(mesh.positions.size / 2)): FloatArray {
		val strongest = before.copyOf()
		val piece = if (connectedOnly) nearestPiece(listOf(mesh), samples.first().x, samples.first().y) else null

		for (dab in dabs) {
			for (coverage in brushCoverage(listOf(mesh), dab.x, dab.y, dab.radius, falloff, piece)) {
				for ((slot, vertexIndex) in coverage.vertexIndices.withIndex()) {
					strongest[vertexIndex] = maxOf(strongest[vertexIndex], coverage.strengths[slot] * strength)
				}
			}
		}

		return strongest
	}

	/** The skin with the brush's weight drawn onto one deformer, from the weights the skin has at the press. */
	private fun SkinBinding.drawn(deformerId: DeformerId, weight: Float, strongest: FloatArray, rules: WeightEditRules): SkinBinding {
		val joinRests = FloatArray(WEIGHT_RIG_VERTEX_COUNT * 2) { slot -> weightRigRest(slot / 2, 300f)[slot % 2] }
		val reached = strongest.indices.filter { vertexIndex -> strongest[vertexIndex] > 0f }.toIntArray()

		return withGroupWeights(deformerId, reached, WEIGHT_RIG_VERTEX_COUNT, rules, joinRests) { vertexIndex, current ->
			val held = if (current.isNaN()) 0f else current
			held + (weight - held) * strongest[vertexIndex]
		}
	}

	private fun weightOf(skin: SkinBinding, deformerId: DeformerId, vertexIndex: Int): Float? = skin.weightsAt(vertexIndex).firstOrNull { entry -> entry.deformerId == deformerId }?.weight

	private fun weightsOf(skin: SkinBinding): List<Map<DeformerId, Float>> = List(WEIGHT_RIG_VERTEX_COUNT) { vertexIndex -> skin.weightsAt(vertexIndex).associate { entry -> entry.deformerId to entry.weight } }

	private val parentTakesTheRest = WeightEditRules(autoNormalize = false)

	@Test
	fun aPointGoesAsFarAsItsStrongestDab() {
		// Along the bottom row from between the first two columns: the dab at 10 is on point 2, and point 0 is nearest to the press.
		val stroke = strokeThrough(4f to 0f, 10f to 0f, falloff = ProportionalFalloff.Linear)
		val drawn = skin.drawn(WEIGHT_RIG_UPPER, 1f, stroke.strongest(strip()), parentTakesTheRest)

		assertEquals(1f, weightOf(drawn, WEIGHT_RIG_UPPER, 2))
		assertEquals(0.5f + 0.5f * 0.6f, weightOf(drawn, WEIGHT_RIG_UPPER, 0)!!, 1e-6f)
		assertEquals(0.5f, weightOf(drawn, WEIGHT_RIG_UPPER, 1), "10 above the path is out of reach")
		assertEquals(0.5f, weightOf(drawn, WEIGHT_RIG_UPPER, 4), "and so is 10 past its end")

		val erased = skin.drawn(WEIGHT_RIG_UPPER, 0f, stroke.strongest(strip()), parentTakesTheRest)
		assertEquals(0f, weightOf(erased, WEIGHT_RIG_UPPER, 2))
		assertEquals(0.5f * 0.4f, weightOf(erased, WEIGHT_RIG_UPPER, 0)!!, 1e-6f)
	}

	@Test
	fun theOrderOfTheDabsMakesNoDifference() {
		val stroke = strokeThrough(-3f to 2f, 17f to 9f, 21f to -4f)
		val inOrder = stroke.strongest(strip())

		repeat(20) { round -> assertContentEquals(inOrder, stroke.strongest(strip(), stroke.dabs().shuffled(Random(round)))) }
	}

	@Test
	fun aStrokeFollowedEventByEventIsTheSameAsAtOnce() {
		val samples = Random(20261231).let { random -> List(30) { BrushSample(random.nextFloat() * 25f, random.nextFloat() * 14f, 5f + random.nextFloat() * 8f) } }
		var strongest = FloatArray(WEIGHT_RIG_VERTEX_COUNT)
		var dabCount = 0

		for (sampleCount in 1..samples.size) {
			val stroke = BrushStroke(samples.take(sampleCount), 0.6f, ProportionalFalloff.Smooth)
			val dabs = stroke.dabs()
			strongest = stroke.strongest(strip(), dabs.drop(dabCount), strongest)
			dabCount = dabs.size

			assertContentEquals(stroke.strongest(strip()), strongest, "after $sampleCount samples")
		}
	}

	@Test
	fun holdingStillAddsNothing() {
		val pressed = strokeThrough(8f to 3f)
		val held = pressed.copy(samples = pressed.samples + List(50) { pressed.samples.first().copy(isHeld = true) })

		assertEquals(51, held.dabs().size)
		assertContentEquals(pressed.strongest(strip()), held.strongest(strip()))
	}

	@Test
	fun goingBackOverTheSameDabsAddsNothing() {
		// 20 is ten whole steps, so the way back puts its dabs where the way there did.
		val there = strokeThrough(0f to 1f, 20f to 1f)
		val andBack = strokeThrough(0f to 1f, 20f to 1f, 0f to 1f)

		assertEquals(21, andBack.dabs().size)
		assertContentEquals(there.strongest(strip()), andBack.strongest(strip()))
		assertEquals(
			weightsOf(skin.drawn(WEIGHT_RIG_UPPER, 1f, there.strongest(strip()), parentTakesTheRest)),
			weightsOf(skin.drawn(WEIGHT_RIG_UPPER, 1f, andBack.strongest(strip()), parentTakesTheRest)),
		)
	}

	@Test
	fun goingBackBetweenTheDabsAddsNoMoreThanTheirSpacingAllows() {
		// Points close together around a path of fifteen and a quarter steps.  The way back finishes the last step
		// first, which puts its dabs halfway between the ones there.
		val columns = 81
		val positions = FloatArray(columns * 44 * 2) { slot -> if (slot % 2 == 0) 5f + (slot / 2 % columns) * 0.25f else (slot / 2 / columns) * 0.25f }
		val points = BrushMesh(positions, ElementTopology.unconnected(positions.size / 2))
		val mostByFalloff = LinkedHashMap<ProportionalFalloff, Float>()

		// Constant is left out: it gives all or nothing, so only which points lie just inside the edge can differ.
		for (falloff in ProportionalFalloff.entries - ProportionalFalloff.Constant) {
			val there = strokeThrough(0f to 0f, 30.5f to 0f, falloff = falloff).strongest(points)
			val andBack = strokeThrough(0f to 0f, 30.5f to 0f, 0f to 0f, falloff = falloff).strongest(points)
			val added = there.indices.map { vertexIndex -> andBack[vertexIndex] - there[vertexIndex] }

			// A point is at most half a step, a tenth of the radius, along the path from its nearest dab.
			val spacingAllows = (0..1000).maxOf { step -> (step / 1000f).let { away -> proportionalWeight(falloff, away, 1) - proportionalWeight(falloff, sqrt(away * away + 0.01f), 1) } }

			assertTrue(added.min() >= 0f, "$falloff never takes any back")

			if (falloff != ProportionalFalloff.Random) {
				assertTrue(added.max() <= spacingAllows + 1e-3f, "$falloff added ${added.max()}, and $spacingAllows is the most it can")
			}

			mostByFalloff[falloff] = added.max()
		}

		assertEquals(0.028f, mostByFalloff.getValue(ProportionalFalloff.Smooth), 1e-3f)
		assertEquals(0.1f, mostByFalloff.getValue(ProportionalFalloff.Linear), 1e-3f)
		assertEquals(0.19f, mostByFalloff.getValue(ProportionalFalloff.Sharp), 1e-3f)
	}

	@Test
	fun locksAndAutoNormalizeHold() {
		val strongest = strokeThrough(0f to 0f, 20f to 10f).strongest(strip())
		val normalized = skin.drawn(WEIGHT_RIG_LOWER, 0.8f, strongest, WeightEditRules(autoNormalize = true, locked = setOf(WEIGHT_RIG_SIDE)))
		var joined = 0

		for (vertexIndex in 0 until WEIGHT_RIG_VERTEX_COUNT) {
			assertEquals(weightOf(skin, WEIGHT_RIG_SIDE, vertexIndex), weightOf(normalized, WEIGHT_RIG_SIDE, vertexIndex), "the locked bone keeps point $vertexIndex")

			if (weightOf(normalized, WEIGHT_RIG_LOWER, vertexIndex) != null) {
				assertEquals(1f, normalized.weightsAt(vertexIndex).sumOf { entry -> entry.weight.toDouble() }.toFloat(), 1e-6f, "the bones carry point $vertexIndex whole")
				joined++
			}
		}

		assertEquals(strongest.count { strength -> strength > 0f }, joined, "every point under the stroke joined the bone")
		assertTrue(joined >= 4, "got $joined")
		assertSame(skin, skin.drawn(WEIGHT_RIG_LOWER, 0.8f, strongest, WeightEditRules(autoNormalize = true, locked = setOf(WEIGHT_RIG_LOWER))), "a locked bone is not drawn on")
	}

	@Test
	fun heldPointsAndConnectedOnlyCountForWeightsToo() {
		val stroke = strokeThrough(0f to 0f, 20f to 0f, falloff = ProportionalFalloff.Constant)
		assertContentEquals(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f), stroke.strongest(strip(canMove = BooleanArray(6) { vertexIndex -> vertexIndex != 2 })))

		// The same points with no edge between the first column and the rest.
		val apart = BrushMesh(strip().positions, ElementTopology(6, intArrayOf(2, 3, 4, 3, 5, 4), 3, intArrayOf(0, 1)))
		assertContentEquals(floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f), stroke.copy(connectedOnly = true).strongest(apart))
		assertNotEquals(stroke.strongest(apart).toList(), stroke.copy(connectedOnly = true).strongest(apart).toList())
	}
}