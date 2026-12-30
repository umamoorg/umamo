package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.rule.engine.api.LintError
import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.RuleProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Exercises DocblockTagAlignmentRule through the ktlint engine.
 */
class DocblockTagAlignmentRuleTest {
	private val engine = KtLintRuleEngine(ruleProviders = setOf(RuleProvider { DocblockTagAlignmentRule() }))

	/**
	 * Formats a snippet with the rule alone.
	 *
	 * @param String code Kotlin source.
	 * @return String The formatted source.
	 */
	private fun format(code: String): String = engine.format(Code.fromSnippet(code)) { _ -> AutocorrectDecision.ALLOW_AUTOCORRECT }

	/**
	 * Lints a snippet with the rule alone.
	 *
	 * @param String code Kotlin source.
	 * @return List<LintError> Every violation the rule reports.
	 */
	private fun lint(code: String): List<LintError> {
		val errors = ArrayList<LintError>()
		engine.lint(Code.fromSnippet(code)) { error -> errors.add(error) }

		return errors
	}

	/**
	 * Asserts the rule leaves a snippet unchanged and reports no violations.
	 *
	 * @param String code Kotlin source already formatted cleanly.
	 */
	private fun assertUnchanged(code: String) {
		assertEquals(emptyList(), lint(code))
		assertEquals(code, format(code))
	}

	/**
	 * Asserts the rule formats [code] to [expected] and that [expected] is clean and idempotent.
	 *
	 * @param String code     Kotlin source with misaligned docblock tags.
	 * @param String expected The expected aligned source.
	 */
	private fun assertAligned(code: String, expected: String) {
		assertEquals(expected, format(code))
		assertEquals(expected, format(expected))
		assertEquals(emptyList(), lint(expected))
	}

	@Test
	fun alignsParamColumnsAndLeavesReturnSeparate() {
		assertAligned(
			"""
			/**
			 * Reads a section slice.
			 *
			 * @param Section section The section to read.
			 * @param Int objectCount Number of elements.
			 * @param Boolean allowEmpty Whether zero elements are allowed.
			 * @return Int The bytes read.
			 */
			fun read(section: Section, objectCount: Int, allowEmpty: Boolean): Int = 0
			""".trimIndent(),
			"""
			/**
			 * Reads a section slice.
			 *
			 * @param Section section     The section to read.
			 * @param Int     objectCount Number of elements.
			 * @param Boolean allowEmpty  Whether zero elements are allowed.
			 * @return Int The bytes read.
			 */
			fun read(section: Section, objectCount: Int, allowEmpty: Boolean): Int = 0
			""".trimIndent(),
		)
	}

	@Test
	fun alignsParamAndPropertyGroupsIndependently() {
		assertAligned(
			"""
			/**
			 * Holds one item.
			 *
			 * @param Int id Item id.
			 * @param String displayName Item name.
			 * @property Int id Stored id.
			 * @property Map<String, Int> counts Counts by key.
			 */
			class Item(val id: Int, val displayName: String) {
				val counts: Map<String, Int> = emptyMap()
			}
			""".trimIndent(),
			"""
			/**
			 * Holds one item.
			 *
			 * @param Int    id          Item id.
			 * @param String displayName Item name.
			 * @property Int              id     Stored id.
			 * @property Map<String, Int> counts Counts by key.
			 */
			class Item(val id: Int, val displayName: String) {
				val counts: Map<String, Int> = emptyMap()
			}
			""".trimIndent(),
		)
	}

	@Test
	fun handlesGenericAndFunctionTypes() {
		assertAligned(
			"""
			/**
			 * Concatenates selected arrays.
			 *
			 * @param Section section The section.
			 * @param List<T> items The source items.
			 * @param (T) -> FloatArray select Selector function.
			 * @param suspend (Int) -> Boolean check Async predicate.
			 */
			fun <T> write(section: Section, items: List<T>, select: (T) -> FloatArray, check: suspend (Int) -> Boolean) {}
			""".trimIndent(),
			"""
			/**
			 * Concatenates selected arrays.
			 *
			 * @param Section                  section The section.
			 * @param List<T>                  items   The source items.
			 * @param (T) -> FloatArray        select  Selector function.
			 * @param suspend (Int) -> Boolean check   Async predicate.
			 */
			fun <T> write(section: Section, items: List<T>, select: (T) -> FloatArray, check: suspend (Int) -> Boolean) {}
			""".trimIndent(),
		)
	}

	@Test
	fun handlesMultiLineDescriptionsAndMissingSameLineDescriptions() {
		assertAligned(
			"""
			/**
			 * Tracks an atlas tile.
			 *
			 * @property AtlasTileId id The id.
			 * @property AtlasPlacement? placement
			 *   Where it sits on the page.
			 * @property Boolean pinned Whether repack keeps it in place.
			 */
			class Tile(val id: AtlasTileId, val placement: AtlasPlacement?, val pinned: Boolean)
			""".trimIndent(),
			"""
			/**
			 * Tracks an atlas tile.
			 *
			 * @property AtlasTileId     id        The id.
			 * @property AtlasPlacement? placement
			 *   Where it sits on the page.
			 * @property Boolean         pinned    Whether repack keeps it in place.
			 */
			class Tile(val id: AtlasTileId, val placement: AtlasPlacement?, val pinned: Boolean)
			""".trimIndent(),
		)
	}

	@Test
	fun alignsWrappedDescriptionsWithTheLineAbove() {
		assertAligned(
			"""
			/**
			 * Parses a line.
			 *
			 * @param String line The raw line text,
			 *   as written,
			 *      with its indent.
			 * @param Int lineStart The line's start offset
			 *                                        inside the docblock.
			 * @return Int? The offset, or null
			 *   if there is none.
			 */
			fun parse(line: String, lineStart: Int): Int? = null
			""".trimIndent(),
			"""
			/**
			 * Parses a line.
			 *
			 * @param String line      The raw line text,
			 *                         as written,
			 *                         with its indent.
			 * @param Int    lineStart The line's start offset
			 *                         inside the docblock.
			 * @return Int? The offset, or null
			 *              if there is none.
			 */
			fun parse(line: String, lineStart: Int): Int? = null
			""".trimIndent(),
		)
	}

	@Test
	fun alignsWrappedDescriptionsOfIndentedDocblocks() {
		assertAligned(
			"""
			class Reader {
				/**
				 * Reads.
				 *
				 * @param suspend (Int) -> Boolean check The predicate,
				 *   asked once.
				 * @return Map<String, Int> The counts
				 *   by key. */
				fun read(check: suspend (Int) -> Boolean): Map<String, Int> = emptyMap()
			}
			""".trimIndent(),
			"""
			class Reader {
				/**
				 * Reads.
				 *
				 * @param suspend (Int) -> Boolean check The predicate,
				 *                                       asked once.
				 * @return Map<String, Int> The counts
				 *                          by key. */
				fun read(check: suspend (Int) -> Boolean): Map<String, Int> = emptyMap()
			}
			""".trimIndent(),
		)
	}

	@Test
	fun alignsWrappedDescriptionsOfOtherTags() {
		assertAligned(
			"""
			/**
			 * Reads.
			 *
			 * @throws IllegalStateException When the file is closed
			 *   or missing.
			 * @note Reads once,
			 *   then caches.
			 * @see [Reader]
			 */
			fun read() {}
			""".trimIndent(),
			"""
			/**
			 * Reads.
			 *
			 * @throws IllegalStateException When the file is closed
			 *                               or missing.
			 * @note Reads once,
			 *       then caches.
			 * @see [Reader]
			 */
			fun read() {}
			""".trimIndent(),
		)
	}

	@Test
	fun alignsWrappedDescriptionsOfUntypedTags() {
		assertAligned(
			"""
			/**
			 * Holds items.
			 *
			 * @param T The item's type,
			 *   never null.
			 * @property items The items,
			 *   in order.
			 */
			class Holder<T>(val items: List<T>)
			""".trimIndent(),
			"""
			/**
			 * Holds items.
			 *
			 * @param T The item's type,
			 *          never null.
			 * @property items The items,
			 *                 in order.
			 */
			class Holder<T>(val items: List<T>)
			""".trimIndent(),
		)
	}

	@Test
	fun alignsWrappedLinesAroundMarkdownLinks() {
		assertAligned(
			"""
			/**
			 * Describes a mesh.
			 *
			 * @property Int vertexCount Total count, as
			 *   [faceCorners] uses it.
			 * @property IntArray faceCorners [cornersPerFace] indices
			 *   per face.
			 * @property Int cornersPerFace Corners per face.
			 */
			class Mesh(val vertexCount: Int, val faceCorners: IntArray, val cornersPerFace: Int)
			""".trimIndent(),
			"""
			/**
			 * Describes a mesh.
			 *
			 * @property Int      vertexCount    Total count, as
			 *                                   [faceCorners] uses it.
			 * @property IntArray faceCorners [cornersPerFace] indices
			 *                                per face.
			 * @property Int      cornersPerFace Corners per face.
			 */
			class Mesh(val vertexCount: Int, val faceCorners: IntArray, val cornersPerFace: Int)
			""".trimIndent(),
		)
	}

	@Test
	fun alignsWrappedLinesUnderTheOpenerLine() {
		assertAligned(
			"""
			/** @param Int count The count,
			 *   never negative. */
			fun check(count: Int) {}
			""".trimIndent(),
			"""
			/** @param Int count The count,
			 *                   never negative. */
			fun check(count: Int) {}
			""".trimIndent(),
		)
	}

	@Test
	fun followsTheFirstWrappedLineWhenTheTagLineHasNoDescription() {
		assertAligned(
			"""
			/**
			 * Checks.
			 *
			 * @param Int count
			 *   The count,
			 *     never negative.
			 */
			fun check(count: Int) {}
			""".trimIndent(),
			"""
			/**
			 * Checks.
			 *
			 * @param Int count
			 *   The count,
			 *   never negative.
			 */
			fun check(count: Int) {}
			""".trimIndent(),
		)
	}

	@Test
	fun leavesTextThatIsNotWrappedAtItsOwnIndent() {
		assertUnchanged(
			"""
			/**
			 * Summary text
			 *   with a hanging line.
			 *
			 * @param Int mode  The mode:
			 *   - 0 reads
			 *     without a lock.
			 *   1. Not aligned.
			 * @param Int count The count.
			 *
			 *   A second paragraph
			 *   about it.
			 * @param Int limit The limit, as in
			 * ```
			 *   limit = 2
			 * ```
			 *   and so on.
			 */
			fun check(mode: Int, count: Int, limit: Int) {}
			""".trimIndent(),
		)
	}

	@Test
	fun collapsesExtraSpacesInSingleTagAndAfterTagKeyword() {
		assertAligned(
			"""
			/**
			 * One parameter.
			 *
			 * @param   Int   count   The count.  Never negative.
			 */
			fun check(count: Int) {}
			""".trimIndent(),
			"""
			/**
			 * One parameter.
			 *
			 * @param Int count The count.  Never negative.
			 */
			fun check(count: Int) {}
			""".trimIndent(),
		)
	}

	@Test
	fun skipsTypeParameterDocTags() {
		assertAligned(
			"""
			/**
			 * Wraps items.
			 *
			 * @param T The item's type.
			 * @param List<T> items The items.
			 * @param Int limit Maximum count.
			 */
			fun <T> wrap(items: List<T>, limit: Int) {}
			""".trimIndent(),
			"""
			/**
			 * Wraps items.
			 *
			 * @param T The item's type.
			 * @param List<T> items The items.
			 * @param Int     limit Maximum count.
			 */
			fun <T> wrap(items: List<T>, limit: Int) {}
			""".trimIndent(),
		)
	}

	@Test
	fun skipsUntypedPropertyTags() {
		assertUnchanged(
			"""
			/**
			 * Holds state.
			 *
			 * @property target Kind of object.
			 * @property targetIndex Index of the target.
			 */
			data class Entry(val target: String, val targetIndex: Int)
			""".trimIndent(),
		)
	}

	@Test
	fun keepsSingleSpaceBeforeMarkdownLinkDescription() {
		assertAligned(
			"""
			/**
			 * Describes a mesh.
			 *
			 * @property Int vertexCount Total vertex count.
			 * @property IntArray faceCorners   [cornersPerFace] indices per face.
			 * @property Int cornersPerFace Corners per face.
			 */
			class Mesh(val vertexCount: Int, val faceCorners: IntArray, val cornersPerFace: Int)
			""".trimIndent(),
			"""
			/**
			 * Describes a mesh.
			 *
			 * @property Int      vertexCount    Total vertex count.
			 * @property IntArray faceCorners [cornersPerFace] indices per face.
			 * @property Int      cornersPerFace Corners per face.
			 */
			class Mesh(val vertexCount: Int, val faceCorners: IntArray, val cornersPerFace: Int)
			""".trimIndent(),
		)
	}

	@Test
	fun skipsTagsInsideCodeFences() {
		assertUnchanged(
			"""
			/**
			 * Example docblock:
			 *
			 * ```
			 * @param Int x First.
			 * @param String longerName Second.
			 * ```
			 */
			fun show() {}
			""".trimIndent(),
		)
	}

	@Test
	fun handlesOneLineDocblock() {
		assertAligned(
			"""
			/** @param   Int   count   The count. */
			fun check(count: Int) {}
			""".trimIndent(),
			"""
			/** @param Int count The count. */
			fun check(count: Int) {}
			""".trimIndent(),
		)
	}

	@Test
	fun reportsCorrectRuleIdAndAutocorrectFlag() {
		val errors =
			lint(
				"""
				/**
				 * Reads.
				 *
				 * @param Section section The section.
				 * @param Int count The count.
				 */
				fun read(section: Section, count: Int) {}
				""".trimIndent(),
			)

		assertTrue(errors.isNotEmpty())
		assertTrue(errors.all { error -> error.canBeAutoCorrected })
		assertTrue(errors.all { error -> error.ruleId.value == "umamo:docblock-tag-alignment" })
	}
}