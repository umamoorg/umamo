package org.umamo.edit.brush

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterUnit
import org.umamo.edit.booleanValue
import org.umamo.edit.floatValue
import org.umamo.edit.transform.falloffRow
import org.umamo.edit.transform.falloffValue

/*
 * The rows a brush's stroke shows on the operation settings strip, and the stroke those rows describe.  They belong to
 * the one stroke: the brush keeps the settings it has.
 */

/** The Strength row's scrub step. */
private const val STRENGTH_STEP = 0.01f

/** The keys of a stroke's rows on the operation settings strip. */
object BrushParameterKeys {
	const val SIZE = "brush.size"
	const val STRENGTH = "brush.strength"
	const val FALLOFF = "brush.falloff"
	const val CONNECTED_ONLY = "brush.connectedOnly"
}

/**
 * A Grab stroke's rows, holding what it was painted with.
 *
 * @param Float                    size      The size the brush had last, in screen pixels.
 * @param ClosedFloatingPointRange sizeRange The sizes a brush can have.
 * @return List<OperatorParameter> The rows, in display order.
 */
fun BrushStroke.grabRows(size: Float, sizeRange: ClosedFloatingPointRange<Float>): List<OperatorParameter> =
	listOf(
		OperatorParameter.FloatParameter(BrushParameterKeys.SIZE, BrushParameterKeys.SIZE, size, sizeRange.start, sizeRange.endInclusive, unit = ParameterUnit.Pixels),
		OperatorParameter.FloatParameter(BrushParameterKeys.STRENGTH, BrushParameterKeys.STRENGTH, strength, 0f, 1f, STRENGTH_STEP),
		falloffRow(BrushParameterKeys.FALLOFF, falloff),
		OperatorParameter.BooleanParameter(BrushParameterKeys.CONNECTED_ONLY, BrushParameterKeys.CONNECTED_ONLY, connectedOnly),
	)

/**
 * This Grab stroke as its rows have it now.  The Grab brush measures its reach once, with the size it had last, so that
 * is the size the row replaces.
 *
 * @param List<OperatorParameter> rows          The stroke's rows ([grabRows]), possibly edited.
 * @param Float                   pixelsPerUnit How many screen pixels a unit of the stroke's space was while it was painted.
 * @return BrushStroke The stroke.
 */
fun BrushStroke.adjustedGrab(rows: List<OperatorParameter>, pixelsPerUnit: Float): BrushStroke {
	val now = samples.last()

	return BrushStroke(
		samples = samples.dropLast(1) + now.copy(radius = rows.floatValue(BrushParameterKeys.SIZE, now.radius * pixelsPerUnit) / pixelsPerUnit),
		strength = rows.floatValue(BrushParameterKeys.STRENGTH, strength),
		falloff = rows.falloffValue(BrushParameterKeys.FALLOFF),
		connectedOnly = rows.booleanValue(BrushParameterKeys.CONNECTED_ONLY, connectedOnly),
	)
}