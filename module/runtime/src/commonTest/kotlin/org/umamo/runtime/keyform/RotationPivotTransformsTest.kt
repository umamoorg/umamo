package org.umamo.runtime.keyform

import org.umamo.runtime.eval.rotationFormAt
import org.umamo.runtime.model.BlendShapeBinding
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.KeyformAxis
import org.umamo.runtime.model.KeyformCell
import org.umamo.runtime.model.KeyformGrid
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.RotationForm
import org.umamo.runtime.model.RotationPivotForm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Pins the two walks over every pivot a bone carries: a shift moves the evaluated origin by exactly the shift at
 * every pose and leaves the rest, and a map reaches each grid cell and each blend-shape form once.
 */
class RotationPivotTransformsTest {
	private val turn = ParameterId("ParamTurn")
	private val sway = ParameterId("ParamSway")

	private fun bone(): Deformer.Rotation =
		Deformer.Rotation(
			id = DeformerId("bone"),
			name = "bone",
			parent = null,
			partId = null,
			baseAngle = 15f,
			geometryGrid =
				KeyformGrid(
					listOf(KeyformAxis(turn, floatArrayOf(-1f, 1f))),
					listOf(
						KeyformCell(intArrayOf(0), RotationPivotForm(10f, 20f, -30f, 0.5f)),
						KeyformCell(intArrayOf(1), RotationPivotForm(14f, 28f, 30f, 1.5f)),
					),
				),
			blendShapes =
				listOf(
					BlendShapeBinding(
						parameterId = sway,
						keys = floatArrayOf(0f, 1f),
						neutralIndex = 0,
						forms = listOf(null, RotationForm(13f, 25f, 5f, 1.25f, flipX = true, flipY = false, opacity = 0.5f)),
					),
				),
			length = 40f,
		)

	@Test
	fun aShiftMovesTheOriginAtEveryPoseAndNothingElse() {
		val before = bone()
		val after = before.withPivotsShifted(3f, -4f)

		for (value in floatArrayOf(-1f, -0.25f, 0f, 0.6f, 1f)) {
			val pivotBefore = assertNotNull(rotationFormAt(before.geometryGrid) { value })
			val pivotAfter = assertNotNull(rotationFormAt(after.geometryGrid) { value })

			assertEquals(pivotBefore.originX + 3f, pivotAfter.originX, 1e-5f, "origin x at $value")
			assertEquals(pivotBefore.originY - 4f, pivotAfter.originY, 1e-5f, "origin y at $value")
			assertEquals(pivotBefore.angle, pivotAfter.angle, "the angle at $value")
			assertEquals(pivotBefore.scale, pivotAfter.scale, "the scale at $value")
		}

		assertEquals(before.baseAngle, after.baseAngle, "the base angle")
		assertEquals(before.length, after.length, "the length")
	}

	@Test
	fun aShiftMovesTheBlendShapesWithTheGridSoTheirDeltasHold() {
		val before = bone()
		val after = before.withPivotsShifted(3f, -4f)
		val formBefore = assertNotNull(before.blendShapes.single().forms[1])
		val formAfter = assertNotNull(after.blendShapes.single().forms[1])
		val referenceBefore = assertNotNull(rotationFormAt(before.geometryGrid) { 0f })
		val referenceAfter = assertNotNull(rotationFormAt(after.geometryGrid) { 0f })

		assertEquals(formBefore.originX - referenceBefore.originX, formAfter.originX - referenceAfter.originX, 1e-5f, "the blend shape's x delta")
		assertEquals(formBefore.originY - referenceBefore.originY, formAfter.originY - referenceAfter.originY, 1e-5f, "the blend shape's y delta")
		assertNull(after.blendShapes.single().forms[0], "a form the binding does not hold stays absent")
	}

	@Test
	fun aMapReachesEveryPivotAndKeepsABlendFormsOtherFields() {
		val before = bone()
		val after = before.withEveryPivotMapped { pivot -> RotationPivotForm(pivot.originX * 2f, pivot.originY * 2f, pivot.angle + 90f, pivot.scale * 3f) }
		val cells = assertNotNull(after.geometryGrid).cells
		val form = assertNotNull(after.blendShapes.single().forms[1])

		assertEquals(listOf(20f, 28f), cells.map { cell -> cell.form.originX }, "each cell's origin x")
		assertEquals(listOf(60f, 120f), cells.map { cell -> cell.form.angle }, "each cell's angle")
		assertEquals(listOf(1.5f, 4.5f), cells.map { cell -> cell.form.scale }, "each cell's scale")
		assertEquals(26f, form.originX, "the blend form's origin x")
		assertEquals(95f, form.angle, "the blend form's angle")
		assertEquals(3.75f, form.scale, "the blend form's scale")
		assertEquals(true, form.flipX, "the blend form's reflection")
		assertEquals(0.5f, form.opacity, "the blend form's opacity")
		assertSame(assertNotNull(before.geometryGrid).axes, assertNotNull(after.geometryGrid).axes, "the axes are the grid's own")
	}
}