package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import org.jetbrains.kotlin.com.intellij.lang.ASTNode

/**
 * Requires a docblock on every named non-override function (top-level, member, extension, or local).
 *
 * Overrides, lambdas, and anonymous functions are excluded.  Not autocorrected; disable via
 * `ktlint_umamo_function-docblock = disabled` in .editorconfig.
 */
public class FunctionDocblockRule :
	Rule(
		ruleId = RuleId("$UMAMO_RULE_SET_ID:function-docblock"),
		about = About(maintainer = "Umamo"),
	),
	RuleAutocorrectApproveHandler {
	/**
	 * Reports a named function that is not an override and has no docblock.
	 *
	 * @param ASTNode   node The node being visited; only a function declaration is examined.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun beforeVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		if (node.elementType != ElementType.FUN) {
			return
		}

		// An anonymous function (`fun(value: Int) = value`) has no name.
		val name = node.findChildByType(ElementType.IDENTIFIER) ?: return

		if (node.findChildByType(ElementType.KDOC) != null || isOverride(node)) {
			return
		}

		emit(name.startOffset, "Function `${name.text}` has no docblock", false)
	}

	/**
	 * Tells whether a function overrides one it inherits.
	 *
	 * @param ASTNode function The FUN node.
	 * @return Boolean True when it carries the `override` modifier.
	 */
	private fun isOverride(function: ASTNode): Boolean = function.findChildByType(ElementType.MODIFIER_LIST)?.findChildByType(ElementType.OVERRIDE_KEYWORD) != null
}