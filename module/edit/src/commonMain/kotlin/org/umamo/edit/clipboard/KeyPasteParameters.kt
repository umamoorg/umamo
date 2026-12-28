package org.umamo.edit.clipboard

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.choiceValue

/*
 * A paste of keys on the operation settings strip.
 */

/** The parameter keys the rows of a paste of keys carry. */
object KeyPasteParameterKeys {
	/** The Position row: where along the parameter the keys land. */
	const val POSITION = "pasteKeys.position"

	/** The Merge row: what happens to the keys already there. */
	const val MERGE = "pasteKeys.merge"

	/** The label-key prefix of the Position row's choices; the choice's [KeyPastePosition.choiceKey] follows it. */
	const val POSITION_CHOICE_PREFIX = "pasteKeys.position."

	/** The label-key prefix of the Merge row's choices; the choice's [KeyPasteMerge.choiceKey] follows it. */
	const val MERGE_CHOICE_PREFIX = "pasteKeys.merge."
}

/**
 * The strip's rows for a paste of keys: Position and Merge.
 *
 * @param KeyPastePosition position Where along the parameter the keys land.
 * @param KeyPasteMerge    merge    What happens to the keys already there.
 * @return List<OperatorParameter> The two rows.
 */
fun keyPasteParameters(position: KeyPastePosition, merge: KeyPasteMerge): List<OperatorParameter> =
	listOf(
		OperatorParameter.ChoiceParameter(
			KeyPasteParameterKeys.POSITION,
			KeyPasteParameterKeys.POSITION,
			position.choiceKey,
			KeyPastePosition.entries.map { choice -> ParameterChoice(choice.choiceKey, KeyPasteParameterKeys.POSITION_CHOICE_PREFIX + choice.choiceKey) },
		),
		OperatorParameter.ChoiceParameter(
			KeyPasteParameterKeys.MERGE,
			KeyPasteParameterKeys.MERGE,
			merge.choiceKey,
			KeyPasteMerge.entries.map { choice -> ParameterChoice(choice.choiceKey, KeyPasteParameterKeys.MERGE_CHOICE_PREFIX + choice.choiceKey) },
		),
	)

/**
 * The position these rows hold, and At Playhead when they have none.
 *
 * @return KeyPastePosition The position.
 */
internal fun List<OperatorParameter>.keyPastePosition(): KeyPastePosition {
	val choiceKey = choiceValue(KeyPasteParameterKeys.POSITION, KeyPastePosition.AtPlayhead.choiceKey)

	return KeyPastePosition.entries.firstOrNull { position -> position.choiceKey == choiceKey } ?: KeyPastePosition.AtPlayhead
}

/**
 * The merge these rows hold, and Mix when they have none.
 *
 * @return KeyPasteMerge The merge.
 */
internal fun List<OperatorParameter>.keyPasteMerge(): KeyPasteMerge {
	val choiceKey = choiceValue(KeyPasteParameterKeys.MERGE, KeyPasteMerge.Mix.choiceKey)

	return KeyPasteMerge.entries.firstOrNull { merge -> merge.choiceKey == choiceKey } ?: KeyPasteMerge.Mix
}