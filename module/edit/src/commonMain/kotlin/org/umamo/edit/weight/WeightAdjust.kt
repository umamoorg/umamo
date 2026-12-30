package org.umamo.edit.weight

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.WeightTool
import org.umamo.edit.booleanValue
import org.umamo.edit.choiceValue
import org.umamo.edit.floatValue
import org.umamo.edit.intValue

/*
 * Parameter keys and builders for the weight tools on the operation settings strip.  They are declared here, in the
 * module that runs the tools, so the UI's label table references constants rather than repeating strings.
 */

/** Maximum number of deformers allowed by the Limit parameter. */
const val WEIGHT_LIMIT_MAX: Int = 8

/**
 * Default limit for Limit Total, Bind, and Automatic Weights: two deformers a vertex, the drawable's own parent counted
 * where it keeps weight.
 */
const val WEIGHT_LIMIT_DEFAULT: Int = 2

/** Step size for normalized weight parameters (0 to 1). */
private const val WEIGHT_ROW_STEP = 0.01f

/** Maximum value for the Levels Gain parameter. */
private const val WEIGHT_GAIN_MAX = 10f

/** Step size for the Levels Gain parameter. */
private const val WEIGHT_GAIN_ROW_STEP = 0.05f

/** Maximum step count for Quantize (matches the two-decimal precision of weight fields). */
private const val WEIGHT_STEPS_MAX = 100

/** Maximum iteration count for Smooth. */
private const val WEIGHT_ITERATIONS_MAX = 200

/** Parameter keys for weight tool rows on the operation settings strip. */
object WeightParameterKeys {
	/** Assign: weight given to the selected vertices. */
	const val WEIGHT = "weights.weight"

	/** Bind: how the weights are worked out. */
	const val BIND_METHOD = "weights.bindMethod"

	/** Label-key prefix for the Bind choices; followed by [BindMethod.parameterKey]. */
	const val BIND_METHOD_CHOICE_PREFIX = "weights.bindMethod."

	/** Limit Total, Bind, and Automatic Weights: maximum number of deformers a vertex may remain weighted to. */
	const val LIMIT = "weights.limit"

	/** Normalize All: whether the active group's weights stay fixed while others are scaled. */
	const val LOCK_ACTIVE = "weights.lockActive"

	/** Shared Subset row: which of a drawable's vertex groups the tool modifies. */
	const val SUBSET = "weights.subset"

	/** Label-key prefix for Subset choices; followed by [WeightSubset.parameterKey]. */
	const val SUBSET_CHOICE_PREFIX = "weights.subset."

	/** Invert: whether vertices not yet in the group are added with a weight of 1. */
	const val ADD_WEIGHTS = "weights.addWeights"

	/** Invert: whether vertices whose weight becomes 0 are removed from the group. */
	const val REMOVE_WEIGHTS = "weights.removeWeights"

	/** Clean: weight threshold at or below which vertices are removed from the group. */
	const val CLEAN_LIMIT = "weights.cleanLimit"

	/** Clean: whether to keep a vertex in its highest-weighted group if it would be removed from all groups. */
	const val KEEP_SINGLE = "weights.keepSingle"

	/** Quantize: number of equal intervals between 0 and 1 to round weights to. */
	const val STEPS = "weights.steps"

	/** Levels: amount added to each weight before applying Gain. */
	const val OFFSET = "weights.offset"

	/** Levels: multiplier applied to each weight after adding Offset. */
	const val GAIN = "weights.gain"

	/** Smooth: how strongly each weight blends toward its neighbors' average. */
	const val FACTOR = "weights.factor"

	/** Smooth: number of smoothing passes to run. */
	const val ITERATIONS = "weights.iterations"

	/** Smooth: bias that expands the weighted area when positive or shrinks it when negative. */
	const val EXPAND = "weights.expand"
}

/**
 * Selects which vertex groups of a drawable a weight tool modifies.
 *
 * @property String parameterKey The stable choice key stored in the operation strip row.
 */
enum class WeightSubset(val parameterKey: String) {
	/** Only the active group, including the parent's share. */
	ActiveGroup("active"),

	/** All unlocked vertex groups on the drawable; any remaining share belongs to the parent. */
	AllGroups("all"),
}

/**
 * Builds the operation strip row for Assign.
 *
 * @param Float weight The weight assigned to the selected vertices.
 * @return List The single-element parameter list.
 */
fun assignParameters(weight: Float): List<OperatorParameter> = listOf(OperatorParameter.FloatParameter(WeightParameterKeys.WEIGHT, WeightParameterKeys.WEIGHT, weight, 0f, 1f, WEIGHT_ROW_STEP))

/**
 * Reads the weight for Assign from [parameters], or returns [fallback] if absent.
 *
 * @param List  parameters The operation strip parameters.
 * @param Float fallback   The default weight from the initial run.
 * @return Float The weight to assign.
 */
fun assignedWeightOf(parameters: List<OperatorParameter>, fallback: Float): Float = parameters.floatValue(WeightParameterKeys.WEIGHT, fallback)

/**
 * Builds the operation strip rows for a bind: how the weights are worked out, and the limit.
 *
 * @param BindMethod method How the weights are worked out.
 * @param Int        limit  The maximum number of deformers allowed per vertex.
 * @return List The parameter list.
 */
fun bindParameters(method: BindMethod, limit: Int): List<OperatorParameter> =
	buildList {
		add(
			OperatorParameter.ChoiceParameter(
				WeightParameterKeys.BIND_METHOD,
				WeightParameterKeys.BIND_METHOD,
				method.parameterKey,
				BindMethod.entries.map { candidate -> ParameterChoice(candidate.parameterKey, WeightParameterKeys.BIND_METHOD_CHOICE_PREFIX + candidate.parameterKey) },
			),
		)
		addAll(limitTotalParameters(limit))
	}

/**
 * Builds the operation strip rows for Automatic Weights: which groups to work out, and the limit.
 *
 * @param WeightSubset subset Which vertex groups to work out.
 * @param Int          limit  The maximum number of deformers allowed per vertex.
 * @return List The parameter list.
 */
fun automaticWeightsParameters(subset: WeightSubset, limit: Int): List<OperatorParameter> =
	buildList {
		add(subsetParameter(subset))
		addAll(limitTotalParameters(limit))
	}

/**
 * Reads how a bind works out weights from [parameters], or returns [fallback] if absent or unrecognized.
 *
 * @param List       parameters The operation strip parameters.
 * @param BindMethod fallback   The method the command named.
 * @return BindMethod The method.
 */
fun bindMethodOf(parameters: List<OperatorParameter>, fallback: BindMethod): BindMethod {
	val key = parameters.choiceValue(WeightParameterKeys.BIND_METHOD, fallback.parameterKey)

	return BindMethod.entries.firstOrNull { candidate -> candidate.parameterKey == key } ?: fallback
}

/**
 * Builds the Limit row that Limit Total, Bind, and Automatic Weights share.
 *
 * @param Int limit The maximum number of deformers allowed per vertex.
 * @return List The single-element parameter list.
 */
fun limitTotalParameters(limit: Int): List<OperatorParameter> = listOf(OperatorParameter.IntParameter(WeightParameterKeys.LIMIT, WeightParameterKeys.LIMIT, limit.coerceIn(1, WEIGHT_LIMIT_MAX), 1, WEIGHT_LIMIT_MAX))

/**
 * Reads the deformer limit of the Limit row from [parameters], or returns [fallback] if absent.
 *
 * @param List parameters The operation strip parameters.
 * @param Int  fallback   The default limit from the initial run.
 * @return Int The deformer limit.
 */
fun weightLimitOf(parameters: List<OperatorParameter>, fallback: Int): Int = parameters.intValue(WeightParameterKeys.LIMIT, fallback)

/**
 * Builds the operation strip row for Normalize All.
 *
 * @param Boolean lockActive Whether the active group's weights stay fixed while others are scaled.
 * @return List The single-element parameter list.
 */
fun normalizeAllParameters(lockActive: Boolean): List<OperatorParameter> = listOf(OperatorParameter.BooleanParameter(WeightParameterKeys.LOCK_ACTIVE, WeightParameterKeys.LOCK_ACTIVE, lockActive))

/**
 * Reads the Lock Active setting for Normalize All from [parameters], or returns [fallback] if absent.
 *
 * @param List    parameters The operation strip parameters.
 * @param Boolean fallback   The default setting from the initial run.
 * @return Boolean True when the active group's weights stay fixed.
 */
fun lockActiveOf(parameters: List<OperatorParameter>, fallback: Boolean): Boolean = parameters.booleanValue(WeightParameterKeys.LOCK_ACTIVE, fallback)

/**
 * Builds the shared Subset row.
 *
 * @param WeightSubset subset The selected subset.
 * @return OperatorParameter The row.
 */
private fun subsetParameter(subset: WeightSubset): OperatorParameter =
	OperatorParameter.ChoiceParameter(
		WeightParameterKeys.SUBSET,
		WeightParameterKeys.SUBSET,
		subset.parameterKey,
		WeightSubset.entries.map { candidate -> ParameterChoice(candidate.parameterKey, WeightParameterKeys.SUBSET_CHOICE_PREFIX + candidate.parameterKey) },
	)

/**
 * Builds the operation strip rows for [tool]: the Subset selector followed by the tool's own parameters.
 *
 * @param WeightTool   tool   The weight tool and its current settings.
 * @param WeightSubset subset Which vertex groups the tool modifies.
 * @return List The parameter list for the operation strip.
 */
fun weightToolParameters(tool: WeightTool, subset: WeightSubset): List<OperatorParameter> =
	buildList {
		add(subsetParameter(subset))

		when (tool) {
			WeightTool.Normalize -> {}

			is WeightTool.Invert -> {
				add(OperatorParameter.BooleanParameter(WeightParameterKeys.ADD_WEIGHTS, WeightParameterKeys.ADD_WEIGHTS, tool.addWeights))
				add(OperatorParameter.BooleanParameter(WeightParameterKeys.REMOVE_WEIGHTS, WeightParameterKeys.REMOVE_WEIGHTS, tool.removeWeights))
			}

			is WeightTool.Clean -> {
				add(OperatorParameter.FloatParameter(WeightParameterKeys.CLEAN_LIMIT, WeightParameterKeys.CLEAN_LIMIT, tool.limit, 0f, 1f, WEIGHT_ROW_STEP))
				add(OperatorParameter.BooleanParameter(WeightParameterKeys.KEEP_SINGLE, WeightParameterKeys.KEEP_SINGLE, tool.keepSingle))
			}

			is WeightTool.Quantize -> {
				add(OperatorParameter.IntParameter(WeightParameterKeys.STEPS, WeightParameterKeys.STEPS, tool.steps, 1, WEIGHT_STEPS_MAX))
			}

			is WeightTool.Levels -> {
				add(OperatorParameter.FloatParameter(WeightParameterKeys.OFFSET, WeightParameterKeys.OFFSET, tool.offset, -1f, 1f, WEIGHT_ROW_STEP))
				add(OperatorParameter.FloatParameter(WeightParameterKeys.GAIN, WeightParameterKeys.GAIN, tool.gain, 0f, WEIGHT_GAIN_MAX, WEIGHT_GAIN_ROW_STEP))
			}

			is WeightTool.Smooth -> {
				add(OperatorParameter.FloatParameter(WeightParameterKeys.FACTOR, WeightParameterKeys.FACTOR, tool.factor, 0f, 1f, WEIGHT_ROW_STEP))
				add(OperatorParameter.IntParameter(WeightParameterKeys.ITERATIONS, WeightParameterKeys.ITERATIONS, tool.iterations, 1, WEIGHT_ITERATIONS_MAX))
				add(OperatorParameter.FloatParameter(WeightParameterKeys.EXPAND, WeightParameterKeys.EXPAND, tool.expand, -1f, 1f, WEIGHT_ROW_STEP))
			}
		}
	}

/**
 * Reconstructs [ran] with updated values from [parameters], falling back to [ran]'s original values for missing rows.
 *
 * @param List       parameters The operation strip parameters.
 * @param WeightTool ran        The tool with its initial settings.
 * @return WeightTool The updated tool configuration.
 */
fun weightToolOf(parameters: List<OperatorParameter>, ran: WeightTool): WeightTool =
	when (ran) {
		WeightTool.Normalize -> {
			ran
		}

		is WeightTool.Invert -> {
			WeightTool.Invert(parameters.booleanValue(WeightParameterKeys.ADD_WEIGHTS, ran.addWeights), parameters.booleanValue(WeightParameterKeys.REMOVE_WEIGHTS, ran.removeWeights))
		}

		is WeightTool.Clean -> {
			WeightTool.Clean(parameters.floatValue(WeightParameterKeys.CLEAN_LIMIT, ran.limit), parameters.booleanValue(WeightParameterKeys.KEEP_SINGLE, ran.keepSingle))
		}

		is WeightTool.Quantize -> {
			WeightTool.Quantize(parameters.intValue(WeightParameterKeys.STEPS, ran.steps))
		}

		is WeightTool.Levels -> {
			WeightTool.Levels(parameters.floatValue(WeightParameterKeys.OFFSET, ran.offset), parameters.floatValue(WeightParameterKeys.GAIN, ran.gain))
		}

		is WeightTool.Smooth -> {
			WeightTool.Smooth(
				factor = parameters.floatValue(WeightParameterKeys.FACTOR, ran.factor),
				iterations = parameters.intValue(WeightParameterKeys.ITERATIONS, ran.iterations),
				expand = parameters.floatValue(WeightParameterKeys.EXPAND, ran.expand),
			)
		}
	}

/**
 * Reads the target vertex-group subset from [parameters], or returns [fallback] if absent or unrecognized.
 *
 * @param List         parameters The operation strip parameters.
 * @param WeightSubset fallback   The default subset from the initial run.
 * @return WeightSubset The vertex groups to modify.
 */
fun weightSubsetOf(parameters: List<OperatorParameter>, fallback: WeightSubset): WeightSubset {
	val key = parameters.choiceValue(WeightParameterKeys.SUBSET, fallback.parameterKey)

	return WeightSubset.entries.firstOrNull { candidate -> candidate.parameterKey == key } ?: fallback
}