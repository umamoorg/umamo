package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import org.jetbrains.kotlin.com.intellij.lang.ASTNode

/**
 * Reports non-private top-level properties in command table files.
 *
 * Callers must read command groups from the registry instead of importing exported lists from a table.
 * Types and functions are unaffected.  Not autocorrected.
 */
public class NoCommandTableExportRule :
	Rule(
		ruleId = RuleId("$UMAMO_RULE_SET_ID:no-command-table-export"),
		about = About(maintainer = "Umamo"),
	),
	RuleAutocorrectApproveHandler {
	/**
	 * Reports each property a command table file declares at its top level and does not keep private.
	 *
	 * @param ASTNode   node The node being visited; only the FILE node is examined.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun beforeVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		if (node.elementType != ElementType.FILE || !isInPackage(packageNameOf(node), COMMAND_TABLES_PACKAGE)) {
			return
		}

		for (declaration in node.getChildren(null)) {
			if (declaration.elementType != ElementType.PROPERTY || isPrivate(declaration)) {
				continue
			}

			// The name is where the report points: a docblock above the property is part of its node.
			val name = declaration.findChildByType(ElementType.IDENTIFIER) ?: declaration

			emit(name.startOffset, "`${name.text}` is a command table's own data and stays private: whatever lists related commands reads them from the registry by their group (`inGroup`)", false)
		}
	}

	/**
	 * Tells whether a declaration is marked private.
	 *
	 * @param ASTNode declaration A declaration node.
	 * @return Boolean True when its modifiers include `private`.
	 */
	private fun isPrivate(declaration: ASTNode): Boolean = declaration.findChildByType(ElementType.MODIFIER_LIST)?.findChildByType(ElementType.PRIVATE_KEYWORD) != null
}