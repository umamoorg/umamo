package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.impl.source.tree.PsiWhiteSpaceImpl
import org.jetbrains.kotlin.com.intellij.psi.tree.IElementType

/**
 * Keeps value-holding top-level properties above the first class, object, or function.
 *
 * Extension and getter-only properties count as code and stay in place.  Scripts are skipped.
 * Autocorrect moves misplaced properties in source order to preserve initialization order, carrying
 * attached comments and spacing.
 */
public class TopLevelPropertiesFirstRule :
	Rule(
		ruleId = RuleId("$UMAMO_RULE_SET_ID:top-level-properties-first"),
		about = About(maintainer = "Umamo"),
	),
	RuleAutocorrectApproveHandler {
	/** The file's first code, or null for a file with none and for a script. */
	private var firstCode: ASTNode? = null

	/** The properties approved to move, in source order. */
	private val misplaced = ArrayList<ASTNode>()

	/**
	 * Records value-holding top-level properties that appear after the file's first code.
	 *
	 * Reported on the property node itself so per-property suppressions apply.
	 *
	 * @param ASTNode   node The node being visited; the FILE node and its properties are examined.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun beforeVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		if (node.elementType == ElementType.FILE) {
			misplaced.clear()
			// A script's statements sit under its SCRIPT node, never directly under the file, and run in order.
			firstCode = if (node.findChildByType(ElementType.SCRIPT) != null) null else node.getChildren(null).firstOrNull { declaration -> isCode(declaration) }

			return
		}

		val code = firstCode ?: return

		if (node.treeParent?.elementType != ElementType.FILE || !holdsValue(node) || node.startOffset < code.startOffset) {
			return
		}

		// The name is where the report points: a docblock above the property is part of its node.
		val name = node.findChildByType(ElementType.IDENTIFIER) ?: node

		emit(name.startOffset, "Top-level property `${name.text}` goes above the file's first class, object, or function", true).ifAutocorrectAllowed {
			misplaced.add(node)
		}
	}

	/**
	 * Moves the properties marked while the file's children were visited.
	 *
	 * @param ASTNode   node The node being visited; only the FILE node is examined.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun afterVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		val code = firstCode

		if (node.elementType != ElementType.FILE || code == null || misplaced.isEmpty()) {
			return
		}

		moveAbove(node, code, misplaced.toList())
		misplaced.clear()
	}

	/**
	 * Moves properties, in their order, to just above a file's first code.
	 *
	 * @param ASTNode       file       The FILE node.
	 * @param ASTNode       firstCode  The file's first class, object, function, or getter-only property.
	 * @param List<ASTNode> properties The properties to move, in source order.
	 */
	private fun moveAbove(file: ASTNode, firstCode: ASTNode, properties: List<ASTNode>) {
		// Each gap is read before anything moves: once a property is taken out, the neighbor it was read
		// against is no longer beside it.
		val gaps =
			properties.mapIndexed { index, property ->
				val whitespace = property.treePrev?.takeIf { previous -> previous.elementType == ElementType.WHITE_SPACE }
				val sharedWithPrevious = index > 0 && whitespace?.treePrev === properties[index - 1]

				if (sharedWithPrevious) whitespace.text else BLANK_LINE
			}

		for ((index, property) in properties.withIndex()) {
			val whitespace = property.treePrev?.takeIf { previous -> previous.elementType == ElementType.WHITE_SPACE }
			file.removeChild(property)

			if (whitespace != null) {
				file.removeChild(whitespace)
			}

			// The first property takes the place of the first code, after the whitespace already in front
			// of it; each later one follows the one before.
			if (index > 0) {
				file.addChild(PsiWhiteSpaceImpl(gaps[index]), firstCode)
			}

			file.addChild(property, firstCode)
		}

		file.addChild(PsiWhiteSpaceImpl(BLANK_LINE), firstCode)
	}

	/**
	 * Tells whether a top-level declaration is code: what the file's properties go above.
	 *
	 * @param ASTNode declaration A direct child of the FILE node.
	 * @return Boolean True for a class, interface, enum, object, function, or getter-only property.
	 */
	private fun isCode(declaration: ASTNode): Boolean =
		declaration.elementType in CODE_TYPES || (declaration.elementType == ElementType.PROPERTY && !holdsValue(declaration))

	/**
	 * Tells whether a top-level declaration is a property that holds a value rather than computing one.
	 *
	 * @param ASTNode declaration A direct child of the FILE node.
	 * @return Boolean True for a property with an initializer, a delegate, or no getter.
	 */
	private fun holdsValue(declaration: ASTNode): Boolean {
		if (declaration.elementType != ElementType.PROPERTY) {
			return false
		}

		return declaration.findChildByType(ElementType.EQ) != null ||
			declaration.findChildByType(ElementType.PROPERTY_DELEGATE) != null ||
			declaration.findChildByType(ElementType.PROPERTY_ACCESSOR) == null
	}

	private companion object {
		/** The whitespace that sets two declarations a blank line apart. */
		const val BLANK_LINE = "\n\n"

		/** The declarations that are always code. */
		val CODE_TYPES: Set<IElementType> = setOf(ElementType.CLASS, ElementType.OBJECT_DECLARATION, ElementType.FUN)
	}
}