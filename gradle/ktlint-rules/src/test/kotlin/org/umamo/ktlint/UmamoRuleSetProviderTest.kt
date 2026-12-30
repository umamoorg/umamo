package org.umamo.ktlint

import kotlin.test.Test
import kotlin.test.assertEquals

/** Verifies all `umamo` ktlint rules are registered in [UmamoRuleSetProvider]. */
class UmamoRuleSetProviderTest {
	@Test
	fun registersEveryUmamoRule() {
		val providers = UmamoRuleSetProvider().getRuleProviders()

		assertEquals(
			listOf(
				"umamo:blank-line-around-control-flow",
				"umamo:command-argument-wrapping",
				"umamo:comment-sentence-spacing",
				"umamo:docblock-tag-alignment",
				"umamo:docblock-tags",
				"umamo:function-docblock",
				"umamo:import-boundary",
				"umamo:no-command-outside-tables",
				"umamo:no-command-table-export",
				"umamo:no-comment-emphasis",
				"umamo:no-committed-pose-in-display",
				"umamo:no-fully-qualified-name",
				"umamo:no-hand-built-command-row",
				"umamo:no-main-dispatcher",
				"umamo:no-plan-citation",
				"umamo:no-print-and-return-gate",
				"umamo:no-single-letter-name",
				"umamo:no-unit-only-block",
				"umamo:session-extension-placement",
				"umamo:statement-if-braces",
				"umamo:top-level-properties-first",
			),
			providers.map { provider -> provider.createNewRuleInstance().ruleId.value },
		)
	}
}