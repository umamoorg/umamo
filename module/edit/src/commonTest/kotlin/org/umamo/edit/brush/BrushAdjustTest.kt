package org.umamo.edit.brush

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.transform.choiceKey
import org.umamo.edit.withParameter
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A Grab stroke's rows hold what it was painted with, and give the same stroke back until one is edited.
 */
class BrushAdjustTest {
	/** A zoom that no size divides evenly. */
	private val zoom = 3.7f

	/** A stroke that began at 40 pixels and ended at 56. */
	private val stroke =
		BrushStroke(
			samples = listOf(BrushSample(1f, 2f, 40f / zoom), BrushSample(5f, 2f, 40f / zoom), BrushSample(5f, 9f, 56f / zoom)),
			strength = 0.7f,
			falloff = ProportionalFalloff.Sharp,
			connectedOnly = true,
		)

	private val rows = stroke.grabRows(56f, 5f..500f)

	/** The rows with the one at [key] changed. */
	private inline fun <reified Row : OperatorParameter> edited(key: String, change: (Row) -> Row): List<OperatorParameter> = rows.withParameter(key, change(rows.first { row -> row.key == key } as Row))

	@Test
	fun theRowsHoldWhatTheStrokeWasPaintedWith() {
		assertEquals(listOf(BrushParameterKeys.SIZE, BrushParameterKeys.STRENGTH, BrushParameterKeys.FALLOFF, BrushParameterKeys.CONNECTED_ONLY), rows.map { row -> row.key })
		assertEquals(listOf(56f, 5f, 500f), (rows[0] as OperatorParameter.FloatParameter).let { size -> listOf(size.value, size.min, size.max) })
		assertEquals(0.7f, (rows[1] as OperatorParameter.FloatParameter).value)
		assertEquals(ProportionalFalloff.Sharp.choiceKey, (rows[2] as OperatorParameter.ChoiceParameter).value)
		assertEquals(true, (rows[3] as OperatorParameter.BooleanParameter).value)
	}

	/** To the last bit, since a point right at the ring's edge would otherwise come or go when another row is edited. */
	@Test
	fun uneditedRowsGiveTheSameStroke() {
		assertEquals(stroke, stroke.adjustedGrab(rows, zoom))
	}

	@Test
	fun eachRowChangesItsOwnPartOfTheStroke() {
		assertEquals(
			stroke.copy(samples = stroke.samples.dropLast(1) + BrushSample(5f, 9f, 100f / zoom)),
			stroke.adjustedGrab(edited<OperatorParameter.FloatParameter>(BrushParameterKeys.SIZE) { row -> row.copy(value = 100f) }, zoom),
		)
		assertEquals(stroke.copy(strength = 0.2f), stroke.adjustedGrab(edited<OperatorParameter.FloatParameter>(BrushParameterKeys.STRENGTH) { row -> row.copy(value = 0.2f) }, zoom))
		assertEquals(
			stroke.copy(falloff = ProportionalFalloff.Constant),
			stroke.adjustedGrab(edited<OperatorParameter.ChoiceParameter>(BrushParameterKeys.FALLOFF) { row -> row.copy(value = ProportionalFalloff.Constant.choiceKey) }, zoom),
		)
		assertEquals(stroke.copy(connectedOnly = false), stroke.adjustedGrab(edited<OperatorParameter.BooleanParameter>(BrushParameterKeys.CONNECTED_ONLY) { row -> row.copy(value = false) }, zoom))
	}
}