package org.umamo.edit.mesh

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.choiceValue

// Operation-settings strip parameter keys and helpers for the vertex merge operator.

/** The parameter key and the choice label-key prefix the merge's row carries. */
object MergeParameterKeys {
	/** Parameter key for the Merge At row, which chooses the vertex the survivor lands on. */
	const val TARGET = "merge.target"

	/** The label-key prefix of the row's choices; a target's [MergeTarget.parameterKey] follows it. */
	const val TARGET_CHOICE_PREFIX = "merge.target."
}

/** The stable choice key of this target, as the strip's row stores it. */
val MergeTarget.parameterKey: String
	get() =
		when (this) {
			MergeTarget.AtCenter -> "center"
			MergeTarget.AtFirst -> "first"
			MergeTarget.AtLast -> "last"
		}

/**
 * The strip's rows for a merge that landed at [target]: the Merge At choice over every target.
 *
 * @param MergeTarget target Where the survivor landed.
 * @return List The one row.
 */
fun mergeParameters(target: MergeTarget): List<OperatorParameter> =
	listOf(
		OperatorParameter.ChoiceParameter(
			MergeParameterKeys.TARGET,
			MergeParameterKeys.TARGET,
			target.parameterKey,
			MergeTarget.entries.map { candidate -> ParameterChoice(candidate.parameterKey, MergeParameterKeys.TARGET_CHOICE_PREFIX + candidate.parameterKey) },
		),
	)

/**
 * The target the strip's rows name, or [fallback] when the row is absent or names no known target.
 *
 * @param List        parameters The strip's rows.
 * @param MergeTarget fallback   The target the merge first ran with.
 * @return MergeTarget The target to re-merge at.
 */
fun mergeTargetOf(parameters: List<OperatorParameter>, fallback: MergeTarget): MergeTarget {
	val key = parameters.choiceValue(MergeParameterKeys.TARGET, fallback.parameterKey)

	return MergeTarget.entries.firstOrNull { candidate -> candidate.parameterKey == key } ?: fallback
}