package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.tree.IElementType

/**
 * Reports single-letter function, property, parameter, and destructuring names outside [PERMITTED_LETTERS].
 *
 * Override parameters and type parameters are skipped.  Suppress with
 * `@Suppress("ktlint:umamo:no-single-letter-name")` when implementing a formula whose notation uses single
 * letters.  Not autocorrected.
 */
public class NoSingleLetterNameRule :
	Rule(
		ruleId = RuleId("$UMAMO_RULE_SET_ID:no-single-letter-name"),
		about = About(maintainer = "Umamo"),
	),
	RuleAutocorrectApproveHandler {
	/**
	 * Reports the name of a declaration when it is one letter outside the permitted set.
	 *
	 * @param ASTNode   node The node being visited; only an identifier that names a declaration is examined.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun beforeVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		if (node.elementType != ElementType.IDENTIFIER) {
			return
		}

		val declaration = node.treeParent ?: return

		if (declaration.elementType !in NAMING_TYPES) {
			return
		}

		val name = node.text.trim('`')

		if (name.length != 1 || !name[0].isLetter() || name[0] in PERMITTED_LETTERS) {
			return
		}

		if (declaration.elementType == ElementType.VALUE_PARAMETER && belongsToOverride(declaration)) {
			return
		}

		emit(node.startOffset, "`$name` is a single-letter name; spell out what it is", false)
	}

	/**
	 * Tells whether a parameter is declared by a function that overrides another.
	 *
	 * @param ASTNode parameter A VALUE_PARAMETER node.
	 * @return Boolean True when its function carries the `override` modifier.
	 */
	private fun belongsToOverride(parameter: ASTNode): Boolean {
		val function = parameter.treeParent?.treeParent ?: return false

		return function.elementType == ElementType.FUN && function.findChildByType(ElementType.MODIFIER_LIST)?.findChildByType(ElementType.OVERRIDE_KEYWORD) != null
	}

	private companion object {
		/** The declarations whose own identifier is a name this rule reads. */
		val NAMING_TYPES: Set<IElementType> =
			setOf(
				ElementType.FUN,
				ElementType.PROPERTY,
				ElementType.VALUE_PARAMETER,
				ElementType.DESTRUCTURING_DECLARATION_ENTRY,
			)

		/** Coordinates in model, screen, and texture space, and the color channels. */
		val PERMITTED_LETTERS: Set<Char> = setOf('x', 'y', 'z', 'u', 'v', 'r', 'g', 'b')
	}
}