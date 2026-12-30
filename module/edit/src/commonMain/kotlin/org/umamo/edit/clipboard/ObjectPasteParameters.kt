package org.umamo.edit.clipboard

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.choiceValue

/*
 * Operation settings strip definitions for pasting objects from another document.
 */

/** Parameter keys for object-paste settings rows. */
object ObjectPasteParameterKeys {
	/** Matching Parameters row key, selecting how to handle parameters present in both documents. */
	const val MATCHING = "pasteObjects.matching"

	/** Label-key prefix for Matching Parameters choices; followed by [MatchingParameters.choiceKey]. */
	const val MATCHING_CHOICE_PREFIX = "pasteObjects.matching."
}

/**
 * Builds the Matching Parameters row for the object-paste settings strip.
 *
 * @param MatchingParameters matching Initial parameter-matching mode.
 * @return List<OperatorParameter> The settings row.
 */
fun objectPasteParameters(matching: MatchingParameters): List<OperatorParameter> =
	listOf(
		OperatorParameter.ChoiceParameter(
			ObjectPasteParameterKeys.MATCHING,
			ObjectPasteParameterKeys.MATCHING,
			matching.choiceKey,
			MatchingParameters.entries.map { choice -> ParameterChoice(choice.choiceKey, ObjectPasteParameterKeys.MATCHING_CHOICE_PREFIX + choice.choiceKey) },
		),
	)

/**
 * Reads the [MatchingParameters] choice from these rows, defaulting to [MatchingParameters.UseDocuments].
 *
 * @return MatchingParameters Selected parameter-matching mode.
 */
fun List<OperatorParameter>.matchingParameters(): MatchingParameters {
	val choiceKey = choiceValue(ObjectPasteParameterKeys.MATCHING, MatchingParameters.UseDocuments.choiceKey)

	return MatchingParameters.entries.firstOrNull { matching -> matching.choiceKey == choiceKey } ?: MatchingParameters.UseDocuments
}