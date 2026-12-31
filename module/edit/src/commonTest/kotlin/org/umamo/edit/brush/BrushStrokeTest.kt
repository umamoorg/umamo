package org.umamo.edit.brush

import org.umamo.edit.ProportionalFalloff
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Tests for the dabs a recorded stroke puts down.

class BrushStrokeTest {
	private fun strokeOf(samples: List<BrushSample>): BrushStroke = BrushStroke(samples, strength = 1f, falloff = ProportionalFalloff.Smooth)

	/** A straight path from (0, 0) to (103, 0), its radius growing from 10 to 20 and its pressure falling from 1 to 0.5. */
	private fun straightPath(sampleCount: Int): List<BrushSample> =
		List(sampleCount) { sampleIndex ->
			val share = sampleIndex / (sampleCount - 1f)
			BrushSample(103f * share, 0f, 10f + 10f * share, 1f - 0.5f * share)
		}

	@Test
	fun aPressPutsDownOneDabWhereItIs() {
		assertEquals(listOf(BrushDab(3f, 4f, 10f, 0.5f, 3f, 4f)), strokeOf(listOf(BrushSample(3f, 4f, 10f, 0.5f))).dabs())
	}

	@Test
	fun dabsAreAFifthOfTheRadiusApart() {
		// A radius of 10 puts them 2 apart, so a path of 9 has four after the press and leaves 1 over.
		val dabs = strokeOf(listOf(BrushSample(0f, 0f, 10f), BrushSample(0f, 9f, 10f))).dabs()

		assertEquals(5, dabs.size)

		for ((dabIndex, dab) in dabs.withIndex()) {
			assertEquals(0f, dab.x, "dab $dabIndex stays on the path")
			assertEquals(dabIndex * 2f, dab.y, 1e-5f, "dab $dabIndex")
		}
	}

	@Test
	fun spacingCarriesOverABendAndAnUnfinishedStep() {
		// 3 along x, then 3.5 along y: the dabs at 2 and 4 sit on either side of the corner, and 6 is the last that fits.
		val dabs = strokeOf(listOf(BrushSample(0f, 0f, 10f), BrushSample(3f, 0f, 10f), BrushSample(3f, 3.5f, 10f))).dabs()

		assertEquals(4, dabs.size)
		assertEquals(2f to 0f, dabs[1].x to dabs[1].y)
		assertEquals(3f, dabs[2].x, 1e-5f)
		assertEquals(1f, dabs[2].y, 1e-5f)
		assertEquals(3f, dabs[3].y, 1e-5f)
	}

	@Test
	fun howOftenThePointerReportedMakesNoDifference() {
		val few = strokeOf(straightPath(10)).dabs()
		val many = strokeOf(straightPath(100)).dabs()

		assertTrue(few.size > 20, "the path is long enough to tell, got ${few.size} dabs")
		assertEquals(few.size, many.size)

		for (dabIndex in few.indices) {
			assertEquals(few[dabIndex].x, many[dabIndex].x, 1e-3f, "dab $dabIndex x")
			assertEquals(few[dabIndex].radius, many[dabIndex].radius, 1e-3f, "dab $dabIndex radius")
			assertEquals(few[dabIndex].pressure, many[dabIndex].pressure, 1e-4f, "dab $dabIndex pressure")
		}
	}

	@Test
	fun aStrokeSoFarHasTheFirstDabsOfTheWholeStroke() {
		val random = Random(20261231)
		val samples =
			List(200) {
				BrushSample(random.nextFloat() * 60f, random.nextFloat() * 60f, 2f + random.nextFloat() * 30f, random.nextFloat(), isHeld = random.nextInt(5) == 0)
			}
		val whole = strokeOf(samples).dabs()

		for (sampleCount in 1..samples.size) {
			val soFar = strokeOf(samples.take(sampleCount)).dabs()
			assertEquals(whole.take(soFar.size), soFar, "after $sampleCount samples")
		}

		assertTrue(whole.size > samples.size, "the path put dabs down between its samples, got ${whole.size}")
	}

	@Test
	fun eachDabKnowsWhereTheBrushCameFrom() {
		val dabs = strokeOf(straightPath(10) + BrushSample(80f, 40f, 20f) + BrushSample(80f, 40f, 20f, isHeld = true)).dabs()

		assertEquals(dabs[0].x to dabs[0].y, dabs[0].fromX to dabs[0].fromY, "the first came from nowhere else")

		for (dabIndex in 1 until dabs.size) {
			assertEquals(dabs[dabIndex - 1].x to dabs[dabIndex - 1].y, dabs[dabIndex].fromX to dabs[dabIndex].fromY, "dab $dabIndex")
		}
	}

	@Test
	fun aNewSizePartwayChangesTheSpacingFromThere() {
		// The wheel records the same position with a new radius, which puts down no dab of its own.
		val samples = listOf(BrushSample(0f, 0f, 10f), BrushSample(5f, 0f, 10f), BrushSample(5f, 0f, 40f), BrushSample(31f, 0f, 40f))
		val dabs = strokeOf(samples).dabs()

		// The step under way when the size changed ends at the old spacing, at 6, and the ones after it are 8 long.
		val expected = listOf(0f, 2f, 4f, 6f, 14f, 22f, 30f)
		assertEquals(expected.size, dabs.size)

		for ((dabIndex, x) in expected.withIndex()) {
			assertEquals(x, dabs[dabIndex].x, 1e-4f, "dab $dabIndex")
		}

		assertEquals(listOf(10f, 10f, 10f, 40f, 40f, 40f, 40f), dabs.map { dab -> dab.radius })
	}

	@Test
	fun onlyAHeldSamplePutsADabDownInPlace() {
		val press = BrushSample(0f, 0f, 10f)
		val partway = BrushSample(1f, 0f, 10f)

		assertEquals(1, strokeOf(listOf(press, partway, partway, partway)).dabs().size, "a repeated position is no dab")

		val held = strokeOf(listOf(press, partway, partway.copy(isHeld = true), partway.copy(isHeld = true))).dabs()
		assertEquals(3, held.size, "each held sample is one")
		assertEquals(1f to 0f, held[1].x to held[1].y)
		assertEquals(held[1].x to held[1].y, held[2].fromX to held[2].fromY, "the second did not move")

		// The path starts over from a held dab: the next is a whole spacing on, not what was left before it.
		val movedOn = strokeOf(listOf(press, partway, partway.copy(isHeld = true), BrushSample(3.5f, 0f, 10f))).dabs()
		assertEquals(3, movedOn.size)
		assertEquals(3f, movedOn.last().x, 1e-5f)
	}

	@Test
	fun dabsAreNeverFurtherApartThanTheirSpacing() {
		// A path that turns at every sample, so the straight distance between two dabs is at most the spacing along it.
		val samples = List(300) { sampleIndex -> BrushSample(sampleIndex * 1.7f, (sampleIndex % 7) * 0.9f, 12f) }
		val dabs = strokeOf(samples).dabs()

		assertTrue(dabs.size > 100, "got ${dabs.size} dabs")

		for ((dabIndex, dab) in dabs.withIndex()) {
			assertTrue(hypot(dab.x - dab.fromX, dab.y - dab.fromY) <= 12f * 0.2f + 1e-3f, "dab $dabIndex")
		}
	}

	@Test
	fun aSampleWithNoPlaceOrNoSizeIsRefused() {
		assertFailsWith<IllegalArgumentException> { BrushSample(Float.NaN, 0f, 10f) }
		assertFailsWith<IllegalArgumentException> { BrushSample(0f, Float.POSITIVE_INFINITY, 10f) }
		assertFailsWith<IllegalArgumentException> { BrushSample(0f, 0f, 0f) }
		assertFailsWith<IllegalArgumentException> { BrushSample(0f, 0f, -1f) }
		assertFailsWith<IllegalArgumentException> { BrushSample(0f, 0f, Float.NaN) }
		assertFailsWith<IllegalArgumentException> { strokeOf(emptyList()) }
	}
}