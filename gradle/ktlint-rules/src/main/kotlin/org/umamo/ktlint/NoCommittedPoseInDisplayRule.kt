package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import org.jetbrains.kotlin.com.intellij.lang.ASTNode

/**
 * Reports display code reading a session's committed pose (`pose`, `shownPose`) or importing a committed
 * gesture stage reader.
 *
 * Scrubs and gestures preview without committing until release, so panels in [DISPLAY_PACKAGES] must read
 * `rememberShownPlacement` or `rememberShownPose` instead.  Not autocorrected.
 */
public class NoCommittedPoseInDisplayRule :
	Rule(
		ruleId = RuleId("$UMAMO_RULE_SET_ID:no-committed-pose-in-display"),
		about = About(maintainer = "Umamo"),
	),
	RuleAutocorrectApproveHandler {
	private var displayCode = false

	/**
	 * Reports a session's committed pose read, or the committed stage imported, in a display package.
	 *
	 * @param ASTNode   node The node being visited.
	 * @param Function3 emit Reports a violation and answers whether to correct it.
	 */
	override fun beforeVisitChildNodes(
		node: ASTNode,
		emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
	) {
		when (node.elementType) {
			ElementType.FILE -> {
				val packageName = packageNameOf(node)
				displayCode = DISPLAY_PACKAGES.any { displayPackage -> isInPackage(packageName, displayPackage) }
			}

			ElementType.IMPORT_DIRECTIVE -> {
				if (displayCode && importedPathOf(node) in COMMITTED_STAGE_READERS) {
					emit(node.startOffset, STAGE_MESSAGE, false)
				}
			}

			ElementType.DOT_QUALIFIED_EXPRESSION, ElementType.SAFE_ACCESS_EXPRESSION -> {
				if (displayCode && node.lastChildNode?.text in COMMITTED_POSE_NAMES && isSession(node.firstChildNode)) {
					emit(node.startOffset, POSE_MESSAGE, false)
				}
			}
		}
	}

	/**
	 * Tells whether an expression names a session, as far as its spelling says.
	 *
	 * @param ASTNode? receiver The expression a `pose` is read from.
	 * @return Boolean True for a name ending in `session`, however it is reached, and for the session local's `current`.
	 */
	private fun isSession(receiver: ASTNode?): Boolean {
		val segments = receiver?.text.orEmpty().replace("?", "").split('.').map { segment -> segment.trim() }
		val last = segments.lastOrNull().orEmpty()

		if (last.endsWith("session", ignoreCase = true)) {
			return true
		}

		return last == "current" && segments.size >= 2 && segments[segments.size - 2].endsWith("session", ignoreCase = true)
	}

	private companion object {
		/** The packages whose panels show where an item is: the Properties panel and the viewport sidebars. */
		val DISPLAY_PACKAGES: List<String> = listOf("org.umamo.ui.properties", "org.umamo.ui.sidebar")

		/** The session's pose as it committed it, and that pose as its mode shows it. */
		val COMMITTED_POSE_NAMES: Set<String> = setOf("pose", "shownPose")

		/** The readers of the stage the viewport's gestures capture at, which is the committed pose by design. */
		val COMMITTED_STAGE_READERS: Set<String> = setOf("org.umamo.ui.transform.rememberElementEditStage", "org.umamo.ui.transform.elementEditStage")

		/** The violation for a pose read. */
		const val POSE_MESSAGE = "Display code must not read the session's committed pose, which a scrub leaves where the drag began; measure at `rememberShownPlacement` or `rememberShownPose`"

		/** The violation for the committed stage. */
		const val STAGE_MESSAGE = "Display code must not measure at the stage gestures capture at, which holds the committed pose; use `rememberShownEditStage`"
	}
}