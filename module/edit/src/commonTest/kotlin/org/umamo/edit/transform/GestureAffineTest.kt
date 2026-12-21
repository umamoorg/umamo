package org.umamo.edit.transform

import org.umamo.edit.MeshOperatorKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins [gestureAffine] to [applyOperator]: the affine a whole object moves by is exactly what the operator does to
 * every point of it, for a Grab, a Scale, and a Rotate about an off-origin pivot.  Also pins the Scale of a group that
 * scales by one number: it keeps its proportions under an axis lock, which only keeps its origin's travel to the axis.
 */
class GestureAffineTest {
	/**
	 * Asserts [affine] takes every point of [points] where [expected] has it.
	 *
	 * @param FloatArray expected The moved points, interleaved.
	 * @param FloatArray affine   The affine.
	 * @param FloatArray points   The points before the move, interleaved.
	 * @param String     message  What is being checked.
	 */
	private fun assertAffineMatches(expected: FloatArray, affine: FloatArray, points: FloatArray, message: String) {
		for (pointIndex in 0 until points.size / 2) {
			val x = points[pointIndex * 2]
			val z = points[pointIndex * 2 + 1]
			val movedX = affine[0] * x + affine[1] * z + affine[2]
			val movedZ = affine[3] * x + affine[4] * z + affine[5]
			assertTrue(abs(expected[pointIndex * 2] - movedX) <= 1e-3f && abs(expected[pointIndex * 2 + 1] - movedZ) <= 1e-3f, "$message: point $pointIndex")
		}
	}

	@Test
	fun aGroupThatScalesByOneNumberKeepsItsProportionsUnderAnAxisLock() {
		// A 4 by 2 box centered on (10, 5), scaled about a pivot at (2, 1).
		val points = floatArrayOf(8f, 4f, 12f, 4f, 12f, 6f, 8f, 6f)
		val everyPoint = (0 until points.size / 2).toSet()
		val uniform = TransformPivotGroup(everyPoint, 2f, 1f, uniformScaleOrigin = 10f to 5f)
		val cases =
			listOf(
				// Locked to X the center goes out from the pivot along x alone; locked to Z, along z alone.
				TransformGestureParameters(0f, 0f, 3f, 1f, 0f) to (26f to 5f),
				TransformGestureParameters(0f, 0f, 1f, 3f, 0f) to (10f to 13f),
				// Unlocked it is the plain scale about the pivot.
				TransformGestureParameters(0f, 0f, 3f, 3f, 0f) to (26f to 13f),
			)

		for ((parameters, center) in cases) {
			val moved = applyOperator(MeshOperatorKind.Scale, points, listOf(uniform), parameters, emptyMap())
			val bounds = meshBounds(moved)
			val label = "factors ${parameters.factorX} by ${parameters.factorY}"

			assertEquals(center.first, bounds.centerX, 1e-4f, "$label: the center's x")
			assertEquals(center.second, bounds.centerY, 1e-4f, "$label: the center's z")
			assertEquals(12f, bounds.width, 1e-4f, "$label: three times as wide")
			assertEquals(6f, bounds.height, 1e-4f, "$label: and three times as tall")
			assertAffineMatches(moved, gestureAffine(MeshOperatorKind.Scale, parameters, uniform), points, label)
		}

		// A group whose factors are free stretches along the locked axis, about the pivot.
		val free = TransformPivotGroup(everyPoint, 2f, 1f)
		val stretched = meshBounds(applyOperator(MeshOperatorKind.Scale, points, listOf(free), TransformGestureParameters(0f, 0f, 3f, 1f, 0f), emptyMap()))
		assertEquals(12f, stretched.width, 1e-4f)
		assertEquals(2f, stretched.height, 1e-4f, "its height is as it was")
	}

	@Test
	fun theAffineIsTheOperatorOnEveryPoint() {
		val points = floatArrayOf(0f, 0f, 37f, -4f, -12.5f, 22f, 101f, 63f, 5f, -80f)
		val group = TransformPivotGroup((0 until points.size / 2).toSet(), 14f, -9f)
		val parameters = TransformGestureParameters(6.5f, -11f, 1.75f, 0.4f, 0.83f)

		for (operator in listOf(MeshOperatorKind.Grab, MeshOperatorKind.Scale, MeshOperatorKind.Rotate)) {
			val expected = applyOperator(operator, points, listOf(group), parameters, emptyMap())

			assertAffineMatches(expected, gestureAffine(operator, parameters, group), points, "$operator moves as the operator does")
		}
	}
}