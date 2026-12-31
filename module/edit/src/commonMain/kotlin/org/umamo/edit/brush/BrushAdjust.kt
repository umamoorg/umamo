package org.umamo.edit.brush

import org.umamo.edit.BrushKind
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.ParameterUnit
import org.umamo.edit.booleanValue
import org.umamo.edit.canLockBorders
import org.umamo.edit.choiceValue
import org.umamo.edit.floatValue
import org.umamo.edit.hasRelaxMethods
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
	const val LOCK_BORDERS = "brush.lockBorders"
	const val RELAX_METHOD = "brush.relaxMethod"

	/** Prefix of the Method row's choice labels, before a [RelaxMethod]'s [choiceKey]. */
	const val RELAX_METHOD_CHOICE_PREFIX = "brush.relaxMethod."
}

/**
 * The sample whose radius [brush]'s Size row shows.  Grab measures its reach once, with the size the stroke has now, and
 * every other brush goes by the size at the press.
 *
 * @param BrushKind brush The brush the stroke was painted with.
 * @return BrushSample The sample.
 */
private fun BrushStroke.sizedSample(brush: BrushKind): BrushSample = if (brush == BrushKind.Grab) samples.last() else samples.first()

/**
 * Builds the operation-strip rows for a stroke using the settings it was painted with.
 *
 * @param BrushKind                brush     The brush the stroke was painted with.
 * @param Float                    size      The brush radius in screen pixels: at the release for Grab, and at the press
 *                                           for every other brush.
 * @param ClosedFloatingPointRange sizeRange Allowed brush radius range in screen pixels.
 * @return List<OperatorParameter> Parameter rows in display order.
 */
fun BrushStroke.strokeRows(brush: BrushKind, size: Float, sizeRange: ClosedFloatingPointRange<Float>): List<OperatorParameter> =
	listOfNotNull(
		OperatorParameter.FloatParameter(BrushParameterKeys.SIZE, BrushParameterKeys.SIZE, size, sizeRange.start, sizeRange.endInclusive, unit = ParameterUnit.Pixels),
		OperatorParameter.FloatParameter(BrushParameterKeys.STRENGTH, BrushParameterKeys.STRENGTH, strength, 0f, 1f, STRENGTH_STEP),
		if (brush.hasRelaxMethods) relaxMethodRow(relaxMethod) else null,
		falloffRow(BrushParameterKeys.FALLOFF, falloff),
		OperatorParameter.BooleanParameter(BrushParameterKeys.CONNECTED_ONLY, BrushParameterKeys.CONNECTED_ONLY, connectedOnly),
		if (brush.canLockBorders) OperatorParameter.BooleanParameter(BrushParameterKeys.LOCK_BORDERS, BrushParameterKeys.LOCK_BORDERS, lockBorders) else null,
	)

/**
 * Creates the Method row.
 *
 * @param RelaxMethod selected The method the stroke was painted with.
 * @return OperatorParameter The choice parameter.
 */
private fun relaxMethodRow(selected: RelaxMethod): OperatorParameter =
	OperatorParameter.ChoiceParameter(
		BrushParameterKeys.RELAX_METHOD,
		BrushParameterKeys.RELAX_METHOD,
		selected.choiceKey,
		RelaxMethod.entries.map { method -> ParameterChoice(method.choiceKey, BrushParameterKeys.RELAX_METHOD_CHOICE_PREFIX + method.choiceKey) },
	)

/**
 * Returns this stroke updated from edited strip rows.
 *
 * @param BrushKind               brush         The brush the stroke was painted with.
 * @param List<OperatorParameter> rows          The stroke's parameter rows ([strokeRows]), possibly edited.
 * @param Float                   pixelsPerUnit Screen pixels per stroke-space unit when the Size row's size was in use.
 * @return BrushStroke The adjusted stroke.
 */
fun BrushStroke.adjusted(brush: BrushKind, rows: List<OperatorParameter>, pixelsPerUnit: Float): BrushStroke {
	val sized = sizedSample(brush)
	val radius = rows.floatValue(BrushParameterKeys.SIZE, sized.radius * pixelsPerUnit) / pixelsPerUnit

	return copy(
		samples = if (brush == BrushKind.Grab) samples.dropLast(1) + sized.copy(radius = radius) else resized(radius / sized.radius, rows, pixelsPerUnit),
		strength = rows.floatValue(BrushParameterKeys.STRENGTH, strength),
		falloff = rows.falloffValue(BrushParameterKeys.FALLOFF),
		connectedOnly = rows.booleanValue(BrushParameterKeys.CONNECTED_ONLY, connectedOnly),
		lockBorders = rows.booleanValue(BrushParameterKeys.LOCK_BORDERS, lockBorders),
		relaxMethod = relaxMethodOf(rows.choiceValue(BrushParameterKeys.RELAX_METHOD, relaxMethod.choiceKey)) ?: relaxMethod,
	)
}

/**
 * Multiplies every sample's radius by [factor], stopping at the smallest and largest size the Size row allows.
 *
 * @param Float                   factor        The factor.
 * @param List<OperatorParameter> rows          The stroke's parameter rows.
 * @param Float                   pixelsPerUnit Screen pixels per stroke-space unit.
 * @return List<BrushSample> The resized samples.
 */
private fun BrushStroke.resized(factor: Float, rows: List<OperatorParameter>, pixelsPerUnit: Float): List<BrushSample> {
	val row = rows.first { row -> row.key == BrushParameterKeys.SIZE } as OperatorParameter.FloatParameter
	val smallest = row.min / pixelsPerUnit
	val largest = row.max / pixelsPerUnit

	// A sample recorded at another zoom can already lie outside the range, and a factor of 1 must leave it as it is.
	return samples.map { sample -> sample.copy(radius = (sample.radius * factor).coerceIn(minOf(smallest, sample.radius), maxOf(largest, sample.radius))) }
}