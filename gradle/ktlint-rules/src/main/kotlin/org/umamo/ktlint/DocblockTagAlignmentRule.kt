package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.impl.source.tree.LeafPsiElement

/**
 * Aligns the type, name, and description columns of `@param` and `@property` tags in docblocks, and
 * the wrapped lines of every tag's description.
 *
 * Within each docblock, `@param` tags align with each other and `@property` tags align with each
 * other; `@return` is left separate.  Every gap between the tag keyword and type is a single space,
 * and the gaps after the type and name are padded with spaces so the columns line up.  Lines with
 * no description on the same line receive no trailing spaces.
 *
 * Type-parameter `@param` tags (for example `@param T The element type.`), untyped `@property`
 * tags, and lines inside fenced code blocks are skipped.  Descriptions that open with a Markdown
 * link (`[...]`) keep a single space after the name to avoid conflicting with
 * `standard:no-multi-spaces`.
 *
 * A description that wraps continues in the column it starts in.  When it starts on the line below its
 * tag, that line keeps its indent and the rest follow it.  A blank line, a list item, or a code fence
 * ends the wrapped text, and whatever comes after it keeps its own indent.
 */
public class DocblockTagAlignmentRule :
	Rule(
		ruleId = RuleId("$UMAMO_RULE_SET_ID:docblock-tag-alignment"),
		about = About(maintainer = "Umamo"),
	),
	RuleAutocorrectApproveHandler {
	/**
	 * Reports and aligns misaligned tag columns and wrapped descriptions within a docblock.
	 *
	 * @param ASTNode   node The node being visited; only `KDOC` nodes are examined.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun beforeVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		if (node.elementType != ElementType.KDOC) {
			return
		}

		val edits = alignmentEditsIn(node)
		val approvedEdits = ArrayList<GapEdit>()

		for (edit in edits) {
			emit(node.startOffset + edit.start, edit.message, true)
				.ifAutocorrectAllowed {
					approvedEdits.add(edit)
				}
		}

		applyEdits(node, approvedEdits)
	}

	/**
	 * Computes all whitespace edits needed to align the tags and wrapped descriptions in [docblock].
	 *
	 * @param ASTNode docblock The `KDOC` node.
	 * @return List<GapEdit> The edits, ordered by start offset.
	 */
	private fun alignmentEditsIn(docblock: ASTNode): List<GapEdit> {
		val owner = docblock.treeParent
		val parameterNames = if (owner != null) parameterNamesOf(owner) else emptySet()
		val typeParameterNames = if (owner != null) typeParameterNamesOf(owner) else emptySet()
		val propertyNames = if (owner != null) propertyNamesOf(owner) else emptySet()
		val parsedByTag = LinkedHashMap<String, MutableList<ParsedTagLine>>()
		val descriptions = ArrayList<TagDescription>()
		var openDescription: TagDescription? = null
		var lineStart = 0
		var insideFence = false

		for (line in docblock.text.split('\n')) {
			val content = LINE_CONTENT.find(line)

			if (content != null) {
				val prose = content.groupValues[1]

				if (prose.startsWith(CODE_FENCE)) {
					insideFence = !insideFence
					openDescription = null
				} else if (!insideFence) {
					val parsed = parseTagLine(line, lineStart)
					val isUntyped = parsed != null && isUntypedTag(parsed, parameterNames, typeParameterNames, propertyNames)

					if (parsed != null && !isUntyped) {
						parsedByTag.getOrPut(parsed.tagName) { ArrayList() }.add(parsed)
					}

					if (prose.startsWith('@')) {
						openDescription = parseDescription(line, lineStart, isUntyped)?.also { description -> descriptions.add(description) }
					} else if (endsWrappedText(prose)) {
						openDescription = null
					} else {
						val indent = WRAPPED_LINE.find(line)?.groups?.get(1)

						if (indent != null) {
							openDescription?.wrappedIndents?.add(WrappedIndent(lineStart + indent.range.first, indent.value))
						}
					}
				}
			}

			lineStart += line.length + 1
		}

		val edits = ArrayList<GapEdit>()

		for (group in parsedByTag.values) {
			val maxTypeWidth = group.maxOf { entry -> entry.type.length }
			val maxNameWidth = group.maxOf { entry -> entry.name.length }

			for (entry in group) {
				if (entry.tagGapText != " ") {
					edits.add(
						GapEdit(
							start = entry.tagGapStart,
							end = entry.tagGapEnd,
							replacement = " ",
							message = "Use a single space after `@${entry.tagName}`",
						),
					)
				}

				val expectedTypeGap = " ".repeat(maxTypeWidth - entry.type.length + 1)

				if (entry.typeGapText != expectedTypeGap) {
					edits.add(
						GapEdit(
							start = entry.typeGapStart,
							end = entry.typeGapEnd,
							replacement = expectedTypeGap,
							message = "Align `@${entry.tagName}` parameter names",
						),
					)
				}

				if (entry.hasDescription) {
					val expectedNameGap = if (entry.descriptionStartsWithLink) " " else " ".repeat(maxNameWidth - entry.name.length + 1)

					if (entry.nameGapText != expectedNameGap) {
						edits.add(
							GapEdit(
								start = entry.nameGapStart,
								end = entry.nameGapEnd,
								replacement = expectedNameGap,
								message = "Align `@${entry.tagName}` descriptions",
							),
						)
					}
				}
			}
		}

		return (edits + wrapEditsFor(descriptions, edits)).sortedBy { edit -> edit.start }
	}

	/**
	 * Computes the edits that move wrapped lines into the column their description starts in.
	 *
	 * @param List<TagDescription> descriptions The docblock's tag descriptions.
	 * @param List<GapEdit>        columnEdits  The edits that align the tag lines themselves.
	 * @return List<GapEdit> The edits, one per misplaced line.
	 */
	private fun wrapEditsFor(descriptions: List<TagDescription>, columnEdits: List<GapEdit>): List<GapEdit> {
		val edits = ArrayList<GapEdit>()

		for (description in descriptions) {
			// Aligning the tag's own line moves the start of its description by as much as its gaps grow.
			val shift = columnEdits.filter { edit -> edit.start in description.tagLine }.sumOf { edit -> edit.replacement.length - (edit.end - edit.start) }
			var column = description.column?.plus(shift)

			for (indent in description.wrappedIndents) {
				val expectedIndent = " ".repeat(column ?: indent.text.length)
				column = expectedIndent.length

				if (indent.text != expectedIndent) {
					edits.add(
						GapEdit(
							start = indent.start,
							end = indent.start + indent.text.length,
							replacement = expectedIndent,
							message = "Align the wrapped `@${description.tagName}` description with the line above",
						),
					)
				}
			}
		}

		return edits
	}

	/**
	 * Finds where the description on a tag's line starts.
	 *
	 * @param String  line      The raw line text.
	 * @param Int     lineStart The line's start offset inside the docblock.
	 * @param Boolean isUntyped Whether a `@param` or `@property` tag omits its type column.
	 * @return TagDescription? The description, with no wrapped lines yet, or null when the line holds no tag.
	 */
	private fun parseDescription(line: String, lineStart: Int, isUntyped: Boolean): TagDescription? {
		val match = DESCRIBED_TAG.find(line) ?: return null
		val prefix = match.groupValues[1]
		val tagName = match.groupValues[2]
		val bodyGroup = match.groups[3]
		val tokens = tokenize(bodyGroup?.value.orEmpty())
		val subjectTokenCount =
			when (tagName) {
				PARAM_TAG, PROPERTY_TAG -> if (isUntyped) 1 else typeTokenCount(tokens) + 1
				RETURN_TAG -> typeTokenCount(tokens)
				in THROWN_TYPE_TAGS -> 1
				else -> 0
			}
		val descriptionToken = tokens.getOrNull(subjectTokenCount)

		// The opener ends one column further right than the asterisks below it.
		val openerWidth = if (prefix.endsWith(DOCBLOCK_START)) 1 else 0

		return TagDescription(
			tagName = tagName,
			tagLine = lineStart until lineStart + line.length,
			column = if (bodyGroup != null && descriptionToken != null) bodyGroup.range.first + descriptionToken.start - prefix.length + openerWidth else null,
		)
	}

	/**
	 * Returns true when [prose] is not wrapped text: a blank line, the docblock's closer, or a list item.
	 *
	 * @param String prose A docblock line's content.
	 * @return Boolean True if the description above stops wrapping here.
	 */
	private fun endsWrappedText(prose: String): Boolean = prose.trimEnd().removeSuffix(DOCBLOCK_END).isBlank() || LIST_ITEM.containsMatchIn(prose)

	/**
	 * Parses a single docblock line if it is a typed `@param` or `@property` tag.
	 *
	 * @param String line      The raw line text.
	 * @param Int    lineStart The line's start offset inside the docblock.
	 * @return ParsedTagLine? The parsed tag tokens and gap offsets, or null if not applicable.
	 */
	private fun parseTagLine(line: String, lineStart: Int): ParsedTagLine? {
		val match = TAG_LINE.find(line) ?: return null
		val tagName = match.groupValues[1]
		val tagGapGroup = match.groups[2] ?: return null
		val bodyGroup = match.groups[3] ?: return null
		val rawBody = bodyGroup.value
		val closerIndex = rawBody.lastIndexOf(DOCBLOCK_END)
		val bodyWithoutCloser =
			if (closerIndex >= 0 && rawBody.substring(closerIndex + DOCBLOCK_END.length).isBlank()) {
				rawBody.substring(0, closerIndex)
			} else {
				rawBody
			}
		val body = bodyWithoutCloser.trimEnd()
		val tokens = tokenize(body)

		if (tokens.size < 2) {
			return null
		}

		val typeEnd = typeTokenCount(tokens)

		if (typeEnd >= tokens.size) {
			return null
		}

		val typeStartOffset = tokens.first().start
		val typeEndOffset = tokens[typeEnd - 1].end
		val nameToken = tokens[typeEnd]
		val bodyStart = bodyGroup.range.first
		val hasDescription = typeEnd + 1 < tokens.size
		val descriptionStartsWithLink = hasDescription && tokens[typeEnd + 1].text.startsWith('[')
		val nameGapStart = if (hasDescription) lineStart + bodyStart + nameToken.end else -1
		val nameGapEnd = if (hasDescription) lineStart + bodyStart + tokens[typeEnd + 1].start else -1
		val nameGapText = if (hasDescription) body.substring(nameToken.end, tokens[typeEnd + 1].start) else ""

		return ParsedTagLine(
			tagName = tagName,
			type = body.substring(typeStartOffset, typeEndOffset),
			name = nameToken.text,
			hasDescription = hasDescription,
			descriptionStartsWithLink = descriptionStartsWithLink,
			tagGapStart = lineStart + tagGapGroup.range.first,
			tagGapEnd = lineStart + tagGapGroup.range.last + 1,
			tagGapText = tagGapGroup.value,
			typeGapStart = lineStart + bodyStart + typeEndOffset,
			typeGapEnd = lineStart + bodyStart + nameToken.start,
			typeGapText = body.substring(typeEndOffset, nameToken.start),
			nameGapStart = nameGapStart,
			nameGapEnd = nameGapEnd,
			nameGapText = nameGapText,
		)
	}

	/**
	 * Counts the tokens the type at the start of a tag body takes up.
	 *
	 * @param List<Token> tokens The tag body's tokens.
	 * @return Int The index of the first token after the type; past the end when nothing follows it.
	 */
	private fun typeTokenCount(tokens: List<Token>): Int {
		// Walk past a written-out function type: optional modifiers, then `(…) -> Result`.
		var typeEnd = 0

		while (typeEnd < tokens.size && (tokens[typeEnd].text in TYPE_MODIFIERS || tokens[typeEnd].text.startsWith('@'))) {
			typeEnd++
		}

		typeEnd++

		while (typeEnd + 1 < tokens.size && tokens[typeEnd].text == ARROW) {
			typeEnd += 2
		}

		return typeEnd
	}

	/**
	 * Splits [body] into whitespace-separated tokens while keeping bracketed expressions together.
	 *
	 * @param String body The tag body text after the tag keyword and its leading space.
	 * @return List<Token> The tokens with start/end offsets into [body].
	 */
	private fun tokenize(body: String): List<Token> {
		val tokens = ArrayList<Token>()
		var position = 0

		while (position < body.length) {
			while (position < body.length && body[position].isWhitespace()) {
				position++
			}

			val tokenStart = position
			var depth = 0

			while (position < body.length && (depth > 0 || !body[position].isWhitespace())) {
				when (body[position]) {
					'<', '(', '[' -> {
						depth++
					}

					')', ']' -> {
						if (depth > 0) {
							depth--
						}
					}

					// The `>` of an arrow closes nothing.
					'>' -> {
						if (depth > 0 && (position == 0 || body[position - 1] != '-')) {
							depth--
						}
					}
				}

				position++
			}

			if (position > tokenStart) {
				tokens.add(Token(body.substring(tokenStart, position), tokenStart, position))
			}
		}

		return tokens
	}

	/**
	 * Returns true when [entry] omits its type column (a type-parameter `@param`, an untyped
	 * `@param`, or an untyped `@property`).
	 *
	 * @param ParsedTagLine entry              The parsed tag line.
	 * @param Set<String>   parameterNames     Declared value parameter names on the owner.
	 * @param Set<String>   typeParameterNames Declared type parameter names on the owner.
	 * @param Set<String>   propertyNames      Declared property names on the owner.
	 * @return Boolean True if [entry] should be skipped from alignment.
	 */
	private fun isUntypedTag(
		entry: ParsedTagLine,
		parameterNames: Set<String>,
		typeParameterNames: Set<String>,
		propertyNames: Set<String>,
	): Boolean =
		if (entry.tagName == PARAM_TAG) {
			entry.name !in parameterNames && (entry.type in typeParameterNames || entry.type in parameterNames)
		} else {
			entry.name !in propertyNames && entry.type in propertyNames
		}

	/**
	 * Lists the declared property names on [owner] (constructor `val`/`var` parameters and body properties).
	 *
	 * @param ASTNode owner The parent declaration node of the docblock.
	 * @return Set<String> The property names, stripped of backticks.
	 */
	private fun propertyNamesOf(owner: ASTNode): Set<String> {
		val names = HashSet<String>()
		val constructorParameters = owner.findChildByType(ElementType.PRIMARY_CONSTRUCTOR)?.findChildByType(ElementType.VALUE_PARAMETER_LIST)

		if (constructorParameters != null) {
			for (parameter in constructorParameters.getChildren(null)) {
				if (parameter.elementType == ElementType.VALUE_PARAMETER &&
					(parameter.findChildByType(ElementType.VAL_KEYWORD) != null || parameter.findChildByType(ElementType.VAR_KEYWORD) != null)
				) {
					parameter.findChildByType(ElementType.IDENTIFIER)?.text?.trim('`')?.let { names.add(it) }
				}
			}
		}

		val body = owner.findChildByType(ElementType.CLASS_BODY)

		if (body != null) {
			for (member in body.getChildren(null)) {
				if (member.elementType == ElementType.PROPERTY) {
					member.findChildByType(ElementType.IDENTIFIER)?.text?.trim('`')?.let { names.add(it) }
				}
			}
		}

		return names
	}

	/**
	 * Lists the declared value parameter names on [owner] (function or primary constructor).
	 *
	 * @param ASTNode owner The parent declaration node of the docblock.
	 * @return Set<String> The parameter names, stripped of backticks.
	 */
	private fun parameterNamesOf(owner: ASTNode): Set<String> {
		val parameterList =
			owner.findChildByType(ElementType.VALUE_PARAMETER_LIST)
				?: owner.findChildByType(ElementType.PRIMARY_CONSTRUCTOR)?.findChildByType(ElementType.VALUE_PARAMETER_LIST)
				?: return emptySet()

		return parameterList
			.getChildren(null)
			.filter { child -> child.elementType == ElementType.VALUE_PARAMETER }
			.mapNotNull { parameter -> parameter.findChildByType(ElementType.IDENTIFIER)?.text?.trim('`') }
			.toSet()
	}

	/**
	 * Lists the declared type parameter names on [owner].
	 *
	 * @param ASTNode owner The parent declaration node of the docblock.
	 * @return Set<String> The type parameter names.
	 */
	private fun typeParameterNamesOf(owner: ASTNode): Set<String> =
		owner
			.findChildByType(ElementType.TYPE_PARAMETER_LIST)
			?.getChildren(null)
			.orEmpty()
			.filter { child -> child.elementType == ElementType.TYPE_PARAMETER }
			.mapNotNull { typeParameter -> typeParameter.findChildByType(ElementType.IDENTIFIER)?.text?.trim('`') }
			.toSet()

	/**
	 * Applies [edits] to the leaf nodes of [docblock].
	 *
	 * Collects all leaf-local slices before mutating any leaf because replacing text swaps nodes
	 * inside the AST.  Applies slices from end to start within each leaf so earlier offsets remain
	 * valid.
	 *
	 * @param ASTNode       docblock The `KDOC` node.
	 * @param List<GapEdit> edits    The approved edits in docblock-relative offsets.
	 */
	private fun applyEdits(docblock: ASTNode, edits: List<GapEdit>) {
		if (edits.isEmpty()) {
			return
		}

		val leaves = ArrayList<ASTNode>()
		collectLeaves(docblock, leaves)
		val editsByLeaf = LinkedHashMap<ASTNode, MutableList<LeafEdit>>()
		val docblockStart = docblock.startOffset

		for (edit in edits) {
			var remainingReplacement = edit.replacement
			var firstOverlap = true

			for (leaf in leaves) {
				val leafStart = leaf.startOffset - docblockStart
				val leafEnd = leafStart + leaf.textLength

				if (edit.end <= leafStart || edit.start >= leafEnd) {
					continue
				}

				val sliceStart = maxOf(edit.start, leafStart) - leafStart
				val sliceEnd = minOf(edit.end, leafEnd) - leafStart
				val replacement = if (firstOverlap) remainingReplacement else ""
				firstOverlap = false
				remainingReplacement = ""
				editsByLeaf.getOrPut(leaf) { ArrayList() }.add(LeafEdit(sliceStart, sliceEnd, replacement))
			}
		}

		for ((leaf, leafEdits) in editsByLeaf) {
			val updated = StringBuilder(leaf.text)

			for (leafEdit in leafEdits.sortedByDescending { item -> item.start }) {
				updated.replace(leafEdit.start, leafEdit.end, leafEdit.replacement)
			}

			val newText = updated.toString()

			if (newText.isEmpty()) {
				leaf.treeParent?.removeChild(leaf)
			} else {
				(leaf as LeafPsiElement).rawReplaceWithText(newText)
			}
		}
	}

	/**
	 * Appends all leaf nodes under [node] to [out] in source order.
	 *
	 * @param ASTNode              node The root node to traverse.
	 * @param MutableList<ASTNode> out  The list receiving leaf nodes.
	 */
	private fun collectLeaves(node: ASTNode, out: MutableList<ASTNode>) {
		var child = node.firstChildNode

		if (child == null) {
			out.add(node)

			return
		}

		while (child != null) {
			collectLeaves(child, out)
			child = child.treeNext
		}
	}

	/**
	 * A whitespace-delimited token within a tag body.
	 *
	 * @property String text  The token text.
	 * @property Int    start Start offset within the tag body.
	 * @property Int    end   Exclusive end offset within the tag body.
	 */
	private data class Token(val text: String, val start: Int, val end: Int)

	/**
	 * A parsed `@param` or `@property` line and the exact offsets of its column gaps.
	 *
	 * @property String  tagName                   Either `"param"` or `"property"`.
	 * @property String  type                      The parameter or property type.
	 * @property String  name                      The parameter or property name.
	 * @property Boolean hasDescription            Whether description text appears on the same line.
	 * @property Boolean descriptionStartsWithLink Whether the description opens with `[...]`.
	 * @property Int     tagGapStart               Start offset of the whitespace after the tag keyword.
	 * @property Int     tagGapEnd                 Exclusive end offset of the whitespace after the tag keyword.
	 * @property String  tagGapText                Current whitespace after the tag keyword.
	 * @property Int     typeGapStart              Start offset of the whitespace after the type.
	 * @property Int     typeGapEnd                Exclusive end offset of the whitespace after the type.
	 * @property String  typeGapText               Current whitespace after the type.
	 * @property Int     nameGapStart              Start offset of the whitespace after the name, or -1 if absent.
	 * @property Int     nameGapEnd                Exclusive end offset of the whitespace after the name, or -1 if absent.
	 * @property String  nameGapText               Current whitespace after the name, or empty if absent.
	 */
	private class ParsedTagLine(
		val tagName: String,
		val type: String,
		val name: String,
		val hasDescription: Boolean,
		val descriptionStartsWithLink: Boolean,
		val tagGapStart: Int,
		val tagGapEnd: Int,
		val tagGapText: String,
		val typeGapStart: Int,
		val typeGapEnd: Int,
		val typeGapText: String,
		val nameGapStart: Int,
		val nameGapEnd: Int,
		val nameGapText: String,
	)

	/**
	 * A tag's description and the lines it wraps onto.
	 *
	 * @property String                     tagName        The tag's name, without the `@`.
	 * @property IntRange                   tagLine        The offsets of the tag's own line inside the docblock.
	 * @property Int?                       column         Where the description starts, counted from the asterisk, or
	 *                                                     null when the tag's own line has none.
	 * @property MutableList<WrappedIndent> wrappedIndents The indent of each wrapped line, in reading order.
	 */
	private class TagDescription(val tagName: String, val tagLine: IntRange, val column: Int?) {
		val wrappedIndents: MutableList<WrappedIndent> = ArrayList()
	}

	/**
	 * The whitespace between a wrapped line's asterisk and its text.
	 *
	 * @property Int    start Start offset in the docblock text.
	 * @property String text  Current whitespace.
	 */
	private class WrappedIndent(val start: Int, val text: String)

	/**
	 * One replacement of a whitespace gap in a docblock.
	 *
	 * @property Int    start       Start offset in the docblock text.
	 * @property Int    end         Exclusive end offset in the docblock text.
	 * @property String replacement The aligned whitespace string.
	 * @property String message     The lint diagnostic message.
	 */
	private class GapEdit(val start: Int, val end: Int, val replacement: String, val message: String)

	/**
	 * One replacement slice within a single leaf node.
	 *
	 * @property Int    start       Start offset in the leaf text.
	 * @property Int    end         Exclusive end offset in the leaf text.
	 * @property String replacement The replacement text.
	 */
	private class LeafEdit(val start: Int, val end: Int, val replacement: String)

	private companion object {
		const val PARAM_TAG = "param"
		const val PROPERTY_TAG = "property"
		const val RETURN_TAG = "return"
		const val ARROW = "->"
		const val CODE_FENCE = "```"
		const val DOCBLOCK_START = "/**"
		const val DOCBLOCK_END = "*/"

		/** Tags whose description follows an exception type. */
		val THROWN_TYPE_TAGS: Set<String> = setOf("throws", "exception")

		/** Words that may precede a function type written out in a tag. */
		val TYPE_MODIFIERS: Set<String> = setOf("suspend")

		/** A docblock line past its opener or continuation asterisk; group 1 is the content. */
		val LINE_CONTENT = Regex("""^\s*(?:/\*\*|\*(?!/))?\s*(.*)$""")

		/** Matches a `@param` or `@property` line: tag name, trailing whitespace, and rest of line. */
		val TAG_LINE = Regex("""^\s*(?:/\*\*|\*(?!/))?\s*@(param|property)([ \t]+)(.*)$""")

		/** Matches any tag's line: everything through the opener or asterisk, tag name, and rest of line. */
		val DESCRIBED_TAG = Regex("""^(\s*(?:/\*\*|\*(?!/)))\s*@([a-z][A-Za-z]*)(?:[ \t]+(.*))?$""")

		/** Matches a line of text under an asterisk; group 1 is its indent. */
		val WRAPPED_LINE = Regex("""^\s*\*([ \t]+)\S""")

		/** A Markdown list item at the start of a line's content. */
		val LIST_ITEM = Regex("""^(?:[-*+]|\d+[.)])\s""")
	}
}