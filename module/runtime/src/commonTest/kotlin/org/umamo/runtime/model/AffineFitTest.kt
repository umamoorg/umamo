package org.umamo.runtime.model

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests [fitAffine]: exact where an affine relates the points, the least squares answer where none does, and none for points that fix no affine. */
class AffineFitTest {
	/** An uneven scatter in the unit square, as a mesh's UVs are. */
	private val scatter = floatArrayOf(0.1f, 0.2f, 0.7f, 0.15f, 0.55f, 0.8f, 0.3f, 0.6f, 0.9f, 0.45f)

	private val affines =
		listOf(
			identityAffine(),
			floatArrayOf(800f, 0f, -120f, 0f, -600f, 90f),
			composeAffine(rotationAboutAffine(40f, -15f, 0.7f), floatArrayOf(300f, 0f, 12f, 0f, 1200f, -700f)),
			floatArrayOf(400f, 250f, 30f, -90f, 500f, 60f),
		)

	@Test
	fun anAffineImageGivesItsAffineBack() {
		for (affine in affines) {
			val target = applyAffine(scatter, affine)
			val landed = applyAffine(scatter, assertNotNull(fitAffine(scatter, target)))

			for (componentIndex in target.indices) {
				assertEquals(target[componentIndex], landed[componentIndex], 1e-3f, "${affine.toList()}, component $componentIndex")
			}
		}
	}

	/** What is left over of a least squares fit has no part along either axis of the points, or any common offset. */
	@Test
	fun aBentImageGivesTheLeastSquaresFit() {
		val bends = floatArrayOf(12f, -7f, -20f, 15f, 9f, 4f, 30f, -11f, -6f, 25f)
		val straight = applyAffine(scatter, affines[1])
		val target = FloatArray(scatter.size) { componentIndex -> straight[componentIndex] + bends[componentIndex] }
		val landed = applyAffine(scatter, assertNotNull(fitAffine(scatter, target)))

		for (axis in 0..1) {
			val left = (0 until scatter.size / 2).map { pointIndex -> (target[pointIndex * 2 + axis] - landed[pointIndex * 2 + axis]).toDouble() }
			assertTrue(left.any { value -> abs(value) > 1.0 }, "probe sanity: no affine reaches the bent image")
			assertEquals(0.0, left.sum(), 1e-2, "axis $axis: no common offset")
			assertEquals(0.0, left.withIndex().sumOf { (pointIndex, value) -> value * scatter[pointIndex * 2] }, 1e-2, "axis $axis: none along x")
			assertEquals(0.0, left.withIndex().sumOf { (pointIndex, value) -> value * scatter[pointIndex * 2 + 1] }, 1e-2, "axis $axis: none along y")
		}
	}

	@Test
	fun pointsThatFixNoAffineHaveNoFit() {
		val slanted = FloatArray(20) { componentIndex -> if (componentIndex % 2 == 0) 0.5f + componentIndex * 0.0007f else 0.3f + componentIndex * 0.0011f }

		for ((name, points) in listOf(
			"one place" to FloatArray(8) { 0.25f },
			"a level line" to floatArrayOf(0.1f, 0.4f, 0.2f, 0.4f, 0.7f, 0.4f, 0.9f, 0.4f),
			"a slanted line" to slanted,
			"two points" to floatArrayOf(0f, 0f, 1f, 1f),
			"no points" to FloatArray(0),
		)) {
			assertNull(fitAffine(points, FloatArray(points.size) { componentIndex -> componentIndex * componentIndex * 3f }), name)
		}

		assertNull(fitAffine(scatter, scatter.copyOf(8)), "as many of one as of the other")
	}

	/** A strand of hair is long and thin, and still has a shape. */
	@Test
	fun aThinStripIsStillFitted() {
		val strip = floatArrayOf(0.1f, 0.5f, 0.1f, 0.501f, 0.9f, 0.5f, 0.9f, 0.501f)
		val target = applyAffine(strip, affines[2])
		val landed = applyAffine(strip, assertNotNull(fitAffine(strip, target)))

		for (componentIndex in target.indices) {
			assertEquals(target[componentIndex], landed[componentIndex], 1e-2f, "component $componentIndex")
		}
	}
}