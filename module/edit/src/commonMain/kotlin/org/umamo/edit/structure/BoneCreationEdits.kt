package org.umamo.edit.structure

import org.umamo.edit.BoneBirth
import org.umamo.edit.BoneHeadAt
import org.umamo.edit.OperatorParameter
import org.umamo.edit.ParameterChoice
import org.umamo.edit.booleanValue
import org.umamo.edit.choiceValue

/*
 * How Create Bone bears a bone, and its face on the operation settings strip.  Building the bone needs the evaluator,
 * which :edit cannot see, so the caller computes the created model and commitDeformerCreation records it.
 */

/** The parameter keys Create Bone's rows carry. */
object BoneCreationParameterKeys {
	/** The Head At row: where the new bone's head goes. */
	const val HEAD_AT = "createBone.headAt"

	/** The Create Parameter row: whether an angle parameter is made with the bone. */
	const val CREATE_PARAMETER = "createBone.parameter"

	/** The label-key prefix of the Head At row's choices; the choice's [BoneHeadAt.choiceKey] follows it. */
	const val HEAD_AT_CHOICE_PREFIX = "createBone.headAt."
}

/**
 * The strip's rows for a bone born as [birth]: Head At and Create Parameter.
 *
 * @param BoneBirth birth How the bone was born.
 * @return List The two rows.
 */
fun boneCreationParameters(birth: BoneBirth): List<OperatorParameter> =
	listOf(
		OperatorParameter.ChoiceParameter(
			BoneCreationParameterKeys.HEAD_AT,
			BoneCreationParameterKeys.HEAD_AT,
			birth.headAt.choiceKey,
			BoneHeadAt.entries.map { headAt -> ParameterChoice(headAt.choiceKey, BoneCreationParameterKeys.HEAD_AT_CHOICE_PREFIX + headAt.choiceKey) },
		),
		OperatorParameter.BooleanParameter(BoneCreationParameterKeys.CREATE_PARAMETER, BoneCreationParameterKeys.CREATE_PARAMETER, birth.createParameter),
	)

/**
 * The birth these strip rows describe, each setting falling back to [fallback]'s when its row is missing or holds a
 * choice no [BoneHeadAt] has.
 *
 * @param BoneBirth fallback The birth the rows were made from.
 * @return BoneBirth The birth the rows now hold.
 */
fun List<OperatorParameter>.boneBirth(fallback: BoneBirth): BoneBirth {
	val headAtKey = choiceValue(BoneCreationParameterKeys.HEAD_AT, fallback.headAt.choiceKey)

	return BoneBirth(
		headAt = BoneHeadAt.entries.firstOrNull { headAt -> headAt.choiceKey == headAtKey } ?: fallback.headAt,
		createParameter = booleanValue(BoneCreationParameterKeys.CREATE_PARAMETER, fallback.createParameter),
	)
}