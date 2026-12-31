package org.umamo.edit.brush

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterUnit
import org.umamo.edit.booleanValue
import org.umamo.edit.floatValue
import org.umamo.edit.transform.falloffRow
import org.umamo.edit.transform.falloffValue

/*
 * Operation-settings strip parameters for a brush stroke, and reconstruction of the adjusted stroke from them.
 * Adjustments apply to that stroke alone without modifying the brush's own settings.
 */

/** Scrub step for the Strength parameter. */
private const val STRENGTH_STEP = 0.01f

/** Parameter keys for brush stroke rows on the operation settings strip. */
object BrushParameterKeys {
	const val SIZE = "brush.size"
	const val STRENGTH = "brush.strength"
	const val FALLOFF = "brush.falloff"
	const val CONNECTED_ONLY = "brush.connectedOnly"
}

/**
 * Builds the operation-strip rows for a Grab stroke using the settings it was painted with.
 *
 * @param Float                    size      The brush radius in screen pixels when the stroke ran.
 * @param ClosedFloatingPointRange sizeRange Allowed brush radius range in screen pixels.
 * @return List<OperatorParameter> Parameter rows in display order.
 */
fun BrushStroke.grabRows(size: Float, sizeRange: ClosedFloatingPointRange<Float>): List<OperatorParameter> =
	listOf(
		OperatorParameter.FloatParameter(BrushParameterKeys.SIZE, BrushParameterKeys.SIZE, size, sizeRange.start, sizeRange.endInclusive, unit = ParameterUnit.Pixels),
		OperatorParameter.FloatParameter(BrushParameterKeys.STRENGTH, BrushParameterKeys.STRENGTH, strength, 0f, 1f, STRENGTH_STEP),
		falloffRow(BrushParameterKeys.FALLOFF, falloff),
		OperatorParameter.BooleanParameter(BrushParameterKeys.CONNECTED_ONLY, BrushParameterKeys.CONNECTED_ONLY, connectedOnly),
	)

/**
 * Returns this Grab stroke updated from edited strip rows.  Grab computes coverage once from the final sample's radius,
 * so the Size row replaces that radius.
 *
 * @param List<OperatorParameter> rows          The stroke's parameter rows ([grabRows]), possibly edited.
 * @param Float                   pixelsPerUnit Screen pixels per stroke-space unit when the stroke was painted.
 * @return BrushStroke The adjusted stroke.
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