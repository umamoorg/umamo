package org.umamo.edit.transform

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.ParameterUnit
import org.umamo.edit.TargetShape
import org.umamo.edit.choiceValue
import org.umamo.edit.floatValue

/*
 * To Shape's operation settings strip rows and keys.  The Axis row is kept for spheres so switching back preserves it.
 */

/** The Factor row's drag and arrow step. */
private const val TO_SHAPE_FACTOR_STEP = 0.01f

/** The Degrees row's drag and arrow step. */
private const val TO_SHAPE_DEGREES_STEP = 1f

/** The parameter keys and choice label-key prefixes To Shape's rows carry. */
object ToShapeParameterKeys {
	/** Parameter key for the Start From row, choosing the shape the points are bent from. */
	const val START_FROM = "toShape.startFrom"

	/** Parameter key for the Shape row, choosing the surface the points wrap onto. */
	const val SHAPE = "toShape.shape"

	/** Parameter key for the Axis row, choosing the axis a cylinder runs along. */
	const val AXIS = "toShape.axis"

	/** Parameter key for the Degrees row, controlling how far round the shape the sheet wraps. */
	const val DEGREES = "toShape.degrees"

	/** Parameter key for the Factor row, controlling how far the points go toward the shape. */
	const val FACTOR = "toShape.factor"

	/** The label-key prefix of the Start From row's choices; the starting shape's [ShapeStart.choiceKey] follows it. */
	const val START_FROM_CHOICE_PREFIX = "toShape.startFrom."

	/** The label-key prefix of the Shape row's choices; the shape's [TargetShape.choiceKey] follows it. */
	const val SHAPE_CHOICE_PREFIX = "toShape.shape."

	/** The label-key prefix of the Axis row's choices; the axis's [CylinderAxis.choiceKey] follows it. */
	const val AXIS_CHOICE_PREFIX = "toShape.axis."
}

/**
 * The strip's rows for a To Shape that landed with [settings]: Start From, Shape, Axis, Degrees, and Factor.
 *
 * @param ToShapeSettings settings The shape the points were wrapped onto.
 * @return List The five rows.
 */
fun toShapeParameters(settings: ToShapeSettings): List<OperatorParameter> =
	listOf(
		OperatorParameter.ChoiceParameter(
			ToShapeParameterKeys.START_FROM,
			ToShapeParameterKeys.START_FROM,
			settings.startFrom.choiceKey,
			ShapeStart.entries.map { start -> ParameterChoice(start.choiceKey, ToShapeParameterKeys.START_FROM_CHOICE_PREFIX + start.choiceKey) },
		),
		OperatorParameter.ChoiceParameter(
			ToShapeParameterKeys.SHAPE,
			ToShapeParameterKeys.SHAPE,
			settings.shape.choiceKey,
			TargetShape.entries.map { shape -> ParameterChoice(shape.choiceKey, ToShapeParameterKeys.SHAPE_CHOICE_PREFIX + shape.choiceKey) },
		),
		OperatorParameter.ChoiceParameter(
			ToShapeParameterKeys.AXIS,
			ToShapeParameterKeys.AXIS,
			settings.axis.choiceKey,
			CylinderAxis.entries.map { axis -> ParameterChoice(axis.choiceKey, ToShapeParameterKeys.AXIS_CHOICE_PREFIX + axis.choiceKey) },
		),
		OperatorParameter.FloatParameter(
			ToShapeParameterKeys.DEGREES,
			ToShapeParameterKeys.DEGREES,
			settings.degrees.coerceIn(0f, TO_SHAPE_FULL_TURN_DEGREES),
			0f,
			TO_SHAPE_FULL_TURN_DEGREES,
			TO_SHAPE_DEGREES_STEP,
			ParameterUnit.Degrees,
		),
		OperatorParameter.FloatParameter(ToShapeParameterKeys.FACTOR, ToShapeParameterKeys.FACTOR, settings.factor.coerceIn(0f, 1f), 0f, 1f, TO_SHAPE_FACTOR_STEP),
	)

/**
 * Reads the settings named by the strip's rows.  A row that is absent or names nothing known falls back to the current shape,
 * Cylinder, Z, a factor of 1, and a whole turn, and the factor and degrees are held to their ranges.
 *
 * @param List parameters The strip's rows.
 * @return ToShapeSettings The shape to wrap onto.
 */
fun toShapeSettingsOf(parameters: List<OperatorParameter>): ToShapeSettings =
	ToShapeSettings(
		shape = targetShapeOf(parameters.choiceValue(ToShapeParameterKeys.SHAPE, TargetShape.Cylinder.choiceKey)),
		axis = cylinderAxisOf(parameters.choiceValue(ToShapeParameterKeys.AXIS, CylinderAxis.Z.choiceKey)),
		factor = parameters.floatValue(ToShapeParameterKeys.FACTOR, 1f).let { factor -> if (factor.isNaN()) 1f else factor.coerceIn(0f, 1f) },
		degrees =
			parameters.floatValue(ToShapeParameterKeys.DEGREES, TO_SHAPE_FULL_TURN_DEGREES).let { degrees ->
				if (degrees.isNaN()) TO_SHAPE_FULL_TURN_DEGREES else degrees.coerceIn(0f, TO_SHAPE_FULL_TURN_DEGREES)
			},
		startFrom = shapeStartOf(parameters.choiceValue(ToShapeParameterKeys.START_FROM, ShapeStart.CurrentShape.choiceKey)),
	)