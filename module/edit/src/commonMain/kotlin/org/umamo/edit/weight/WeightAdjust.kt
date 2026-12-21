package org.umamo.edit.weight

import org.umamo.edit.OperatorParameter
import org.umamo.edit.booleanValue
import org.umamo.edit.floatValue
import org.umamo.edit.intValue
import org.umamo.runtime.model.CUBISM_INFLUENCE_LIMIT

/*
 * The weight tools' faces on the operation settings strip: the one setting each of Assign, Limit Total, and
 * Normalize All ran with, as a row the rigger can change after the fact.  The keys are declared here, in the module
 * that runs the tools, so the UI's label table names constants rather than repeating strings.
 */

/** The most deformers the Limit row can hold a vertex to. */
const val WEIGHT_LIMIT_MAX: Int = 8

/** The limit Limit Total starts from: what a Cubism export can write a vertex under. */
const val WEIGHT_LIMIT_DEFAULT: Int = CUBISM_INFLUENCE_LIMIT

/** How far one step of the Weight row moves it. */
private const val WEIGHT_ROW_STEP = 0.01f

/** The parameter keys the weight tools' rows carry. */
object WeightParameterKeys {
	/** Assign's Weight row: the weight the vertices were given. */
	const val WEIGHT = "weights.weight"

	/** Limit Total's Limit row: the most deformers a vertex is left weighted to. */
	const val LIMIT = "weights.limit"

	/** Normalize All's Lock Active row: whether the active group's weights are held. */
	const val LOCK_ACTIVE = "weights.lockActive"
}

/**
 * The strip's row for an Assign that gave [weight].
 *
 * @param Float weight The weight the vertices were given.
 * @return List The one row.
 */
fun assignParameters(weight: Float): List<OperatorParameter> = listOf(OperatorParameter.FloatParameter(WeightParameterKeys.WEIGHT, WeightParameterKeys.WEIGHT, weight, 0f, 1f, WEIGHT_ROW_STEP))

/**
 * The weight the strip's rows name, or [fallback] when the row is absent.
 *
 * @param List  parameters The strip's rows.
 * @param Float fallback   The weight the Assign first ran with.
 * @return Float The weight to assign.
 */
fun assignedWeightOf(parameters: List<OperatorParameter>, fallback: Float): Float = parameters.floatValue(WeightParameterKeys.WEIGHT, fallback)

/**
 * The strip's row for a Limit Total that ran at [limit].
 *
 * @param Int limit The most deformers each vertex was left weighted to.
 * @return List The one row.
 */
fun limitTotalParameters(limit: Int): List<OperatorParameter> = listOf(OperatorParameter.IntParameter(WeightParameterKeys.LIMIT, WeightParameterKeys.LIMIT, limit.coerceIn(1, WEIGHT_LIMIT_MAX), 1, WEIGHT_LIMIT_MAX))

/**
 * The limit the strip's rows name, or [fallback] when the row is absent.
 *
 * @param List parameters The strip's rows.
 * @param Int  fallback   The limit the tool first ran at.
 * @return Int The limit.
 */
fun weightLimitOf(parameters: List<OperatorParameter>, fallback: Int): Int = parameters.intValue(WeightParameterKeys.LIMIT, fallback)

/**
 * The strip's row for a Normalize All that ran with the active group held or not.
 *
 * @param Boolean lockActive Whether the active group's weights were held.
 * @return List The one row.
 */
fun normalizeAllParameters(lockActive: Boolean): List<OperatorParameter> = listOf(OperatorParameter.BooleanParameter(WeightParameterKeys.LOCK_ACTIVE, WeightParameterKeys.LOCK_ACTIVE, lockActive))

/**
 * Whether the strip's rows hold the active group, or [fallback] when the row is absent.
 *
 * @param List    parameters The strip's rows.
 * @param Boolean fallback   What the tool first ran with.
 * @return Boolean True when the active group's weights are held.
 */
fun lockActiveOf(parameters: List<OperatorParameter>, fallback: Boolean): Boolean = parameters.booleanValue(WeightParameterKeys.LOCK_ACTIVE, fallback)