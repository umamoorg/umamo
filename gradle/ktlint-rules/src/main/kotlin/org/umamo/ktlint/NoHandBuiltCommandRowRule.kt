package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import org.jetbrains.kotlin.com.intellij.lang.ASTNode

/**
 * Reports `chordFor` and `chordsFor` calls outside [CHORD_PACKAGES].
 *
 * Command rows must be built from the command registry so labels, glyphs, availability, and chords stay
 * consistent.  Not autocorrected.
 */
public class NoHandBuiltCommandRowRule :
	Rule(
		ruleId = RuleId("$UMAMO_RULE_SET_ID:no-hand-built-command-row"),
		about = About(maintainer = "Umamo"),
	),
	RuleAutocorrectApproveHandler {
	/** Whether this file may look a chord up: it is in one of the packages that show commands with theirs. */
	private var showsChords = false

	/**
	 * Reports a chord lookup, called or referenced, in a file that has no business making one.
	 *
	 * @param ASTNode   node The node being visited.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun beforeVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		if (node.elementType == ElementType.FILE) {
			val packageName = packageNameOf(node)
			showsChords = CHORD_PACKAGES.any { chordPackage -> isInPackage(packageName, chordPackage) }

			return
		}

		if (showsChords) {
			return
		}

		// A call names the function first; a reference to it (`keymap::chordFor`) names it last.
		val lookup =
			when (node.elementType) {
				ElementType.CALL_EXPRESSION -> node.firstChildNode
				ElementType.CALLABLE_REFERENCE_EXPRESSION -> node.lastChildNode
				else -> null
			}

		if (lookup?.elementType == ElementType.REFERENCE_EXPRESSION && lookup.text in CHORD_LOOKUPS) {
			emit(lookup.startOffset, "A command's chord comes with its row: build the row from the command (`rememberFamilyMenu`, `rememberCommandMenu`, `commandMenuItem`) and never ask the keymap for it by hand", false)
		}
	}

	private companion object {
		/** The keymap's lookups of the chords bound to a command: the first one, and all of them. */
		val CHORD_LOOKUPS = setOf("chordFor", "chordsFor")

		/** The packages that show a command with its chord: the registry's own, the keybindings editor's, and the status bar's. */
		val CHORD_PACKAGES = listOf("org.umamo.ui.action", "org.umamo.ui.settings", "org.umamo.ui.workspace.statusbar")
	}
}