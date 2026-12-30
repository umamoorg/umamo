package org.umamo.interop.moc3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that the MOC3 coordinate seam round-trips to float precision.
 *
 * Includes a dedicated check for the rotation scale factor, which depends on whether any ancestor
 * deformer is a rotation.
 */
class Moc3SpaceSeamTest {
	private val canvas = MocCanvasMapping(pixelsPerUnit = 900f, originX = 450f, originY = 600f)

	/** Sample values spanning sign, magnitude, and zero. */
	private val points = floatArrayOf(0f, 0f, 1.5f, -2.25f, -1000f, 1000f, 0.001f, -0.001f)

	@Test
	fun pointsRoundTripThroughEverySpace() {
		for (space in PointSpace.entries) {
			val stored = convertPointsToMoc(space, convertPointsToRuntime(space, points, canvas), canvas)

			for (index in points.indices) {
				assertTrue(
					kotlin.math.abs(stored[index] - points[index]) <= 1e-3f,
					"$space point[$index]: ${points[index]} -> ${stored[index]}",
				)
			}
		}
	}

	@Test
	fun deltasRoundTripThroughEverySpace() {
		for (space in PointSpace.entries) {
			val stored = convertDeltasToMoc(space, convertDeltasToRuntime(space, points, canvas), canvas)

			for (index in points.indices) {
				assertTrue(
					kotlin.math.abs(stored[index] - points[index]) <= 1e-3f,
					"$space delta[$index]: ${points[index]} -> ${stored[index]}",
				)
			}
		}
	}

	/** A delta scales without adding the canvas origin, whereas a point translates by it. */
	@Test
	fun rootSpaceDeltasScaleButDoNotTranslate() {
		val delta = floatArrayOf(1f, 1f)
		val asDelta = convertDeltasToRuntime(PointSpace.ModelRoot, delta, canvas)
		val asPoint = convertPointsToRuntime(PointSpace.ModelRoot, delta, canvas)
		assertEquals(900f, asDelta[0], "a root delta scales by ppu alone")
		assertEquals(450f + 900f, asPoint[0], "a root point also translates by the origin")
	}

	/** A zero pixels-per-unit substitutes unit scale so stored values stay finite. */
	@Test
	fun aDegenerateCanvasIsTheIdentity() {
		val degenerate = MocCanvasMapping(pixelsPerUnit = 0f, originX = 0f, originY = 0f)
		val stored = convertPointsToMoc(PointSpace.ModelRoot, points, degenerate)

		for (value in stored) {
			assertTrue(value.isFinite(), "a zero ppu must not produce infinities: $value")
		}
	}

	/**
	 * Only the first rotation on a root path carries the pixels-per-unit factor, even when an
	 * intermediate warp separates two rotations.
	 */
	@Test
	fun onlyTheFirstRotationOnAPathCarriesTheUnitFactor() {
		val parents = intArrayOf(-1, 0, 1)
		val isRotation = booleanArrayOf(true, false, true)
		val flags = rotationAncestorFlags(3, { parents[it] }, { isRotation[it] })

		assertTrue(!flags[0], "the root rotation has no rotation above it")
		assertTrue(flags[1], "the warp sits under a rotation")
		assertTrue(flags[2], "the nested rotation sits under one too, through the warp")

		assertEquals(900f, rotationScaleFactor(flags[0], canvas), "the first rotation carries the factor")
		assertEquals(1f, rotationScaleFactor(flags[2], canvas), "a nested rotation inherits it instead")
	}

	/** A malformed parent cycle terminates instead of hanging the export. */
	@Test
	fun aCyclicParentChainTerminates() {
		val parents = intArrayOf(1, 0)
		val flags = rotationAncestorFlags(2, { parents[it] }, { false })
		assertTrue(flags.none { it }, "no rotation exists, cycle or not")
	}
}