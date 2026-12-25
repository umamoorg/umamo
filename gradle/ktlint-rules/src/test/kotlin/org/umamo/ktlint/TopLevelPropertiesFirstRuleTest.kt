package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.EditorConfigOverride
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.RuleProvider
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.INDENT_STYLE_PROPERTY
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.INSERT_FINAL_NEWLINE_PROPERTY
import com.pinterest.ktlint.ruleset.standard.StandardRuleSetProvider
import org.ec4j.core.model.PropertyType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Drives TopLevelPropertiesFirstRule through the real ktlint engine: alone, so each case shows exactly what the
 * rule reports and moves, and beside the standard rules and the rest of the Umamo set, whose formatting its
 * output has to settle into within one format call.
 */
class TopLevelPropertiesFirstRuleTest {
	private val engine =
		KtLintRuleEngine(
			ruleProviders = setOf(RuleProvider { TopLevelPropertiesFirstRule() }),
			editorConfigOverride = EditorConfigOverride.from(INDENT_STYLE_PROPERTY to PropertyType.IndentStyleValue.tab),
		)

	private val engineWithEveryRule =
		KtLintRuleEngine(
			// A snippet has no file name of its own for the standard filename rule to judge.
			ruleProviders =
				StandardRuleSetProvider()
					.getRuleProviders()
					.filter { provider -> provider.ruleId.value != "standard:filename" }
					.toSet() + UmamoRuleSetProvider().getRuleProviders(),
			editorConfigOverride =
				EditorConfigOverride.from(
					INDENT_STYLE_PROPERTY to PropertyType.IndentStyleValue.tab,
					INSERT_FINAL_NEWLINE_PROPERTY to false,
				),
		)

	/**
	 * Formats a snippet with the given engine.
	 *
	 * @param String           code      Kotlin source.
	 * @param KtLintRuleEngine formatter The engine to format with.
	 * @param Boolean          script    True to parse the snippet as a .kts script.
	 * @return String The formatted source.
	 */
	private fun format(code: String, formatter: KtLintRuleEngine = engine, script: Boolean = false): String =
		formatter.format(Code.fromSnippet(code, script)) { _ -> AutocorrectDecision.ALLOW_AUTOCORRECT }

	/**
	 * Lints a snippet with the given engine and reduces each violation to where it is.
	 *
	 * @param String           code   Kotlin source.
	 * @param KtLintRuleEngine linter The engine to lint with.
	 * @param Boolean          script True to parse the snippet as a .kts script.
	 * @return List<String> One "line:column" per violation.
	 */
	private fun reported(code: String, linter: KtLintRuleEngine = engine, script: Boolean = false): List<String> {
		val positions = ArrayList<String>()
		linter.lint(Code.fromSnippet(code, script)) { error -> positions.add("${error.line}:${error.col}") }

		return positions
	}

	/**
	 * Asserts the rule neither reports nor changes a snippet.
	 *
	 * @param String  code   Kotlin source.
	 * @param Boolean script True to parse the snippet as a .kts script.
	 */
	private fun assertUnchanged(code: String, script: Boolean = false) {
		assertEquals(emptyList(), reported(code, script = script))
		assertEquals(code, format(code, script = script))
	}

	@Test
	fun leavesPropertiesBelowAFileCommentAndAboveTheCodeAlone() {
		assertUnchanged(
			"""
			package org.umamo.cli

			import java.io.File

			/*
			 * The mesh subcommand.
			 */

			/** The report's histogram bucket width, degrees. */
			private const val HISTOGRAM_BUCKET_DEGREES: Double = 5.0

			/** The options that override one setting each, by name. */
			private val SETTING_OPTIONS = setOf("--alpha-threshold")

			/** Runs the subcommand. */
			internal fun runMesh(arguments: List<String>): Int = arguments.size + File(".").name.length
			""".trimIndent(),
		)
	}

	@Test
	fun movesPropertiesBelowAClassAboveIt() {
		val code =
			"""
			package org.umamo.render.puppet

			import org.umamo.runtime.model.WarpLatticeLayout

			/**
			 * One warp's lattice.
			 */
			class LatticePoints(val layout: WarpLatticeLayout)

			/** The dots a slim outline draws. */
			private const val OUTLINE_DOT_COUNT = 4

			/** The four sides between a slim outline's dotted corners. */
			private val OUTLINE_CORNER_SIDES = intArrayOf(0, 1, 1, 2, 2, 3, 3, 0)

			/** A warp's lattice. */
			internal fun latticePointsOf(): LatticePoints? = null
			""".trimIndent()
		val expected =
			"""
			package org.umamo.render.puppet

			import org.umamo.runtime.model.WarpLatticeLayout

			/** The dots a slim outline draws. */
			private const val OUTLINE_DOT_COUNT = 4

			/** The four sides between a slim outline's dotted corners. */
			private val OUTLINE_CORNER_SIDES = intArrayOf(0, 1, 1, 2, 2, 3, 3, 0)

			/**
			 * One warp's lattice.
			 */
			class LatticePoints(val layout: WarpLatticeLayout)

			/** A warp's lattice. */
			internal fun latticePointsOf(): LatticePoints? = null
			""".trimIndent()

		assertEquals(listOf("11:19", "14:13"), reported(code))
		assertEquals(expected, format(code))
	}

	@Test
	fun gathersScatteredPropertiesInTheirOrderAndKeepsTheirGaps() {
		val code =
			"""
			package org.umamo.example

			fun first(): Int = FIRST

			private const val FIRST = 1
			private const val SECOND = 2

			private const val THIRD = 3

			fun second(): Int = SECOND + THIRD

			private val FOURTH = listOf(FIRST)
			""".trimIndent()
		val expected =
			"""
			package org.umamo.example

			private const val FIRST = 1
			private const val SECOND = 2

			private const val THIRD = 3

			private val FOURTH = listOf(FIRST)

			fun first(): Int = FIRST

			fun second(): Int = SECOND + THIRD
			""".trimIndent()

		assertEquals(listOf("5:19", "6:19", "8:19", "12:13"), reported(code))
		assertEquals(expected, format(code))
	}

	@Test
	fun takesTheCommentsAPropertyHoldsAndLeavesASetOffComment() {
		val code =
			"""
			package org.umamo.example

			fun first(): Int = LIMIT + SPREAD

			// Picked to keep the run short.
			private const val LIMIT = 8 // per side

			// A heading for what follows.

			private const val SPREAD = 2

			fun second(): Int = SPREAD
			""".trimIndent()
		val expected =
			"""
			package org.umamo.example

			// Picked to keep the run short.
			private const val LIMIT = 8 // per side

			private const val SPREAD = 2

			fun first(): Int = LIMIT + SPREAD

			// A heading for what follows.

			fun second(): Int = SPREAD
			""".trimIndent()

		assertEquals(expected, format(code))
	}

	@Test
	fun leavesGetterOnlyPropertiesBesideTheirCode() {
		assertUnchanged(
			"""
			package org.umamo.example

			enum class Mode { Edit, Pose }

			val Mode.pinsPose: Boolean get() = this == Mode.Edit

			val Mode.label: String
				get() = name.lowercase()

			val isDebug: Boolean get() = false
			""".trimIndent(),
		)
	}

	@Test
	fun readsAGetterOnlyPropertyAsCode() {
		val code =
			"""
			package org.umamo.example

			val String.shout: String get() = uppercase()

			private val GREETING = "hello"
			""".trimIndent()
		val expected =
			"""
			package org.umamo.example

			private val GREETING = "hello"

			val String.shout: String get() = uppercase()
			""".trimIndent()

		assertEquals(listOf("5:13"), reported(code))
		assertEquals(expected, format(code))
	}

	@Test
	fun leavesATypealiasAnywhere() {
		assertUnchanged(
			"""
			package org.umamo.example

			typealias Pose = Map<String, Float>

			val emptyPose: Pose = emptyMap()

			class Holder(val pose: Pose)

			typealias Poses = List<Pose>
			""".trimIndent(),
		)
	}

	@Test
	fun holdsEveryPropertyThatHoldsAValue() {
		val code =
			"""
			package org.umamo.example

			class Holder

			const val LIMIT = 8

			lateinit var shared: Holder

			expect val platformName: String

			actual val platformLabel: String = "jvm"

			@Volatile
			private var counter = 0

			val lazyHolder by lazy { Holder() }
			""".trimIndent()

		assertEquals(listOf("5:11", "7:14", "9:12", "11:12", "14:13", "16:5"), reported(code))
	}

	@Test
	fun movesAPropertyThatEndsAFileWithNoPackage() {
		val code =
			"""
			fun first(): Int = LIMIT

			private const val LIMIT = 8
			""".trimIndent()
		val expected =
			"""
			private const val LIMIT = 8

			fun first(): Int = LIMIT
			""".trimIndent()

		assertEquals(expected, format(code))
	}

	@Test
	fun leavesASuppressedPropertyWhereItIs() {
		val code =
			"""
			package org.umamo.example

			fun first(): Int = LIMIT + KEPT + SPREAD

			private const val LIMIT = 8

			@Suppress("ktlint:umamo:top-level-properties-first")
			private const val KEPT = 1

			private const val SPREAD = 2
			""".trimIndent()
		val expected =
			"""
			package org.umamo.example

			private const val LIMIT = 8

			private const val SPREAD = 2

			fun first(): Int = LIMIT + KEPT + SPREAD

			@Suppress("ktlint:umamo:top-level-properties-first")
			private const val KEPT = 1
			""".trimIndent()

		assertEquals(listOf("5:19", "10:19"), reported(code))
		assertEquals(expected, format(code))
	}

	@Test
	fun leavesAScriptInItsOrder() {
		assertUnchanged(
			"""
			plugins {
				id("base")
			}

			val greeting = "hello"

			fun shout(): String = greeting.uppercase()

			val loud = shout()
			""".trimIndent(),
			script = true,
		)
	}

	@Test
	fun settlesBesideEveryOtherRuleInOneFormat() {
		val code =
			"""
			package org.umamo.example

			/**
			 * Doubles a value.
			 *
			 * @param Int value The value.
			 * @return Int Twice the value.
			 */
			fun doubled(value: Int): Int = value * FACTOR
			private const val FACTOR = 2
			private const val LIMIT = 8
			""".trimIndent()
		val expected =
			"""
			package org.umamo.example

			private const val FACTOR = 2
			private const val LIMIT = 8

			/**
			 * Doubles a value.
			 *
			 * @param Int value The value.
			 * @return Int Twice the value.
			 */
			fun doubled(value: Int): Int = value * FACTOR
			""".trimIndent()

		val formatted = format(code, engineWithEveryRule)

		assertEquals(expected, formatted)
		assertEquals(emptyList(), reported(formatted, engineWithEveryRule))
	}
}