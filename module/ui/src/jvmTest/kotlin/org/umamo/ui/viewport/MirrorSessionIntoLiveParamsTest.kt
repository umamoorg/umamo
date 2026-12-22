package org.umamo.ui.viewport

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorSession
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.ParameterId
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals

/** The hand-off keeps to the session's pose through steps that come and go between two of the mirror's runs. */
@OptIn(ExperimentalTestApi::class)
class MirrorSessionIntoLiveParamsTest {
	private val angleX = ParameterId("ParamAngleX")

	/**
	 * Undo pressed as a knob still turns commits the turn and takes it back in one go.  The session's pose then equals
	 * the one the mirror saw last, and the viewport must leave the value that was undone all the same, every time.
	 */
	@Test
	fun aTurnCommittedAndUndoneAtOnceLeavesTheViewport() =
		runComposeUiTest {
			val session =
				EditorSession(
					PuppetModel(
						parameters = listOf(Parameter(angleX, angleX.raw, min = -30f, max = 30f, default = 0f)),
						parts = emptyList(),
						deformers = emptyList(),
						drawables = emptyList(),
						rootChildren = emptyList(),
						rootPartId = null,
					),
					mapOf(angleX to 0f),
				)
			val liveParams = LiveParams(session.pose.value)
			val live = LiveParamsAdapter(liveParams, session)
			setContent { MirrorSessionIntoLiveParams(liveParams, session) }
			waitForIdle()

			repeat(2) { round ->
				runOnIdle {
					live.preview(angleX, 15f)
					live.commit(setOf(angleX))
					session.undo()
				}
				waitForIdle()

				assertEquals(0f, session.pose.value[angleX], "round $round: the turn is undone")
				assertEquals(0f, liveParams.values[angleX], "round $round: and the viewport shows it")
			}
		}
}