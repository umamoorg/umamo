package org.umamo.edit.clipboard

import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.choiceValue

/*
 * Operation settings strip definitions for key pasting.
 */

/** Parameter keys for key-paste settings rows. */
object KeyPasteParameterKeys {
	/** Key for the Position row, where pasted keys land along the target parameter. */
	const val POSITION = "pasteKeys.position"

	/** Key for the Merge row, how pasted keys combine with existing keys. */
	const val MERGE = "pasteKeys.merge"

	/** Label-key prefix for Position choices; followed by [KeyPastePosition.choiceKey]. */
	const val POSITION_CHOICE_PREFIX = "pasteKeys.position."

	/** Label-key prefix for Merge choices; followed by [KeyPasteMerge.choiceKey]. */
	const val MERGE_CHOICE_PREFIX = "pasteKeys.merge."
}

/**
 * Builds the Position and Merge rows for the key-paste settings strip.
 *
 * @param KeyPastePosition position Initial position mode.
 * @param KeyPasteMerge    merge    Initial merge mode.
 * @return List<OperatorParameter> The two settings rows.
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
 * Reads the [KeyPastePosition] from these rows, defaulting to [KeyPastePosition.AtPlayhead].
 *
 * @return KeyPastePosition Selected position mode.
 */
internal fun List<OperatorParameter>.keyPastePosition(): KeyPastePosition {
	val choiceKey = choiceValue(KeyPasteParameterKeys.POSITION, KeyPastePosition.AtPlayhead.choiceKey)

	return KeyPastePosition.entries.firstOrNull { position -> position.choiceKey == choiceKey } ?: KeyPastePosition.AtPlayhead
}

/**
 * Reads the [KeyPasteMerge] from these rows, defaulting to [KeyPasteMerge.Mix].
 *
 * @return KeyPasteMerge Selected merge mode.
 */
internal fun List<OperatorParameter>.keyPasteMerge(): KeyPasteMerge {
	val choiceKey = choiceValue(KeyPasteParameterKeys.MERGE, KeyPasteMerge.Mix.choiceKey)

	return KeyPasteMerge.entries.firstOrNull { merge -> merge.choiceKey == choiceKey } ?: KeyPasteMerge.Mix
}