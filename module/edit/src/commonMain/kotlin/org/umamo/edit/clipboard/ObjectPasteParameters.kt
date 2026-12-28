package org.umamo.edit.clipboard

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.choiceValue

/*
 * A paste of objects from another document on the operation settings strip.
 */

/** The parameter keys the rows of a paste of objects carry. */
object ObjectPasteParameterKeys {
	/** The Matching Parameters row: what happens with a parameter both documents have. */
	const val MATCHING = "pasteObjects.matching"

	/** The label-key prefix of the row's choices; the choice's [MatchingParameters.choiceKey] follows it. */
	const val MATCHING_CHOICE_PREFIX = "pasteObjects.matching."
}

/**
 * The strip's row for a paste of objects from another document: Matching Parameters.
 *
 * @param MatchingParameters matching What happens with a parameter both documents have.
 * @return List<OperatorParameter> The row.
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
 * The choice these rows hold, and this document's own parameters when they have none.
 *
 * @return MatchingParameters The choice.
 */
fun List<OperatorParameter>.matchingParameters(): MatchingParameters {
	val choiceKey = choiceValue(ObjectPasteParameterKeys.MATCHING, MatchingParameters.UseDocuments.choiceKey)

	return MatchingParameters.entries.firstOrNull { matching -> matching.choiceKey == choiceKey } ?: MatchingParameters.UseDocuments
}