package org.umamo.ktlint

import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.rule.engine.core.api.RuleProvider
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Drives NoCommittedPoseInDisplayRule through the real ktlint engine, alone, so each case shows where it reads
 * a session's committed pose as read by display code.
 */
class NoCommittedPoseInDisplayRuleTest {
	private val engine = KtLintRuleEngine(ruleProviders = setOf(RuleProvider { NoCommittedPoseInDisplayRule() }))

	/**
	 * Lints a snippet with the rule alone and reduces each violation to where it is.
	 *
	 * @param String code Kotlin source.
	 * @return List<String> One "line:column" per violation.
	 */
	private fun reported(code: String): List<String> {
		val positions = ArrayList<String>()
		engine.lint(Code.fromSnippet(code)) { error -> positions.add("${error.line}:${error.col}") }

		return positions
	}

	@Test
	fun reportsTheSessionsPoseCollectedInAPanel() {
		val code =
			"""
			package org.umamo.ui.properties

			@Composable
			internal fun Rows(context: PropertyContext, session: EditorSession) {
				val pose by session.pose.collectAsState()
				val optional = context.session?.pose?.collectAsState()?.value
				val shown = session.shownPose
				val local = LocalEditorSession.current?.pose?.value
			}
			""".trimIndent()

		assertEquals(listOf("5:14", "6:17", "7:14", "8:14"), reported(code))
	}

	@Test
	fun reportsItInTheSidebarsAndUnderThem() {
		val sidebar =
			"""
			package org.umamo.ui.sidebar

			internal fun poseOf(activeSession: EditorSession) = activeSession.pose.value
			""".trimIndent()
		val nested =
			"""
			package org.umamo.ui.properties.rows

			internal fun poseOf(session: EditorSession) = session.pose.value
			""".trimIndent()

		assertEquals(listOf("3:53"), reported(sidebar))
		assertEquals(listOf("3:47"), reported(nested))
	}

	@Test
	fun reportsTheCommittedStageImportedIntoAPanel() {
		val code =
			"""
			package org.umamo.ui.sidebar

			import org.umamo.ui.model.rememberShownEditStage
			import org.umamo.ui.transform.rememberElementEditStage

			@Composable
			internal fun Panel(session: EditorSession, puppet: PuppetModel) {
				val stage = rememberElementEditStage(session)
				val shown = rememberShownEditStage(session, puppet)
			}
			""".trimIndent()

		assertEquals(listOf("4:1"), reported(code))
	}

	@Test
	fun leavesAPoseThatIsNotASessionsAlone() {
		val code =
			"""
			package org.umamo.ui.properties

			import org.umamo.edit.Pose
			import org.umamo.edit.shownPose

			internal class Memo {
				private var pose: Pose? = null

				fun holds(shown: ShownPlacement, stage: ElementEditStage, mode: EditorMode, puppet: PuppetModel): Boolean {
					val rest = mode.shownPose(puppet, shown.pose)

					return shown.pose == this.pose && stage.pose == rest
				}
			}
			""".trimIndent()

		assertEquals(emptyList(), reported(code))
	}

	@Test
	fun leavesTheSessionsOtherStateAlone() {
		val code =
			"""
			package org.umamo.ui.sidebar

			@Composable
			internal fun Panel(session: EditorSession) {
				val mode by session.mode.collectAsState()
				val pending by session.pendingDeformerForms.collectAsState()
				session.commitPose(change, pose)
			}
			""".trimIndent()

		assertEquals(emptyList(), reported(code))
	}

	@Test
	fun leavesTheCodeThatResolvesTheShownPoseAndTheGesturesAlone() {
		val model =
			"""
			package org.umamo.ui.model

			@Composable
			internal fun rememberShownPose(session: EditorSession?): Pose = session?.pose?.collectAsState()?.value ?: emptyMap()
			""".trimIndent()
		val viewport =
			"""
			package org.umamo.ui.viewport.viewport2d

			import org.umamo.ui.transform.rememberElementEditStage

			internal fun capturedAt(session: EditorSession) = session.pose.value
			""".trimIndent()

		assertEquals(emptyList(), reported(model))
		assertEquals(emptyList(), reported(viewport))
	}
}