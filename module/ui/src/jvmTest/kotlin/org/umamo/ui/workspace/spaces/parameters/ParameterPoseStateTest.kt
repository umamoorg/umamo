package org.umamo.ui.workspace.spaces.parameters

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.parameter.createParameter
import org.umamo.edit.parameter.renameParameter
import org.umamo.edit.parameter.setParameterRange
import org.umamo.runtime.model.ParameterKind
import org.umamo.ui.viewport.MirrorSessionIntoLiveParams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Pins when the panel's pose state is kept and when it is replaced.  Every row holds the state, so a
 * replacement recomposes them all and a stale one writes through a lock that has since changed.
 */
@OptIn(ExperimentalTestApi::class)
class ParameterPoseStateTest {
	/**
	 * Composes the pose state under the host's pose mirror and collects each distinct instance it hands back.
	 *
	 * @param ParametersPanelHarness harness The session and seam the state is built over.
	 * @return List<ParameterPoseState> The instances, in the order composition produced them.
	 */
	private fun ComposeUiTest.collectPoseStates(harness: ParametersPanelHarness): List<ParameterPoseState> {
		val seen = mutableListOf<ParameterPoseState>()
		setContent {
			MirrorSessionIntoLiveParams(harness.liveParams, harness.session)
			val puppet by harness.session.model.collectAsState()
			val state = rememberParameterPoseState(puppet, harness.liveParamsHandle, harness.session)
			SideEffect {
				if (seen.lastOrNull() !== state) {
					seen += state
				}
			}
		}
		waitForIdle()

		return seen
	}

	/** The state opens on the live pose, not on the defaults. */
	@Test
	fun theStateOpensOnTheLivePose() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)

			assertEquals(2f, runOnIdle { seen.single().valueOf(parameterOf(harness, PanelIds.bodyX)) })
		}

	/** An edit that keeps the set of parameters keeps the state, and with it every row's callbacks. */
	@Test
	fun anEditThatKeepsTheParametersKeepsTheState() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val modelBefore = harness.session.model.value

			runOnIdle { harness.session.renameParameter(PanelIds.bodyX, "Sway") }
			waitForIdle()

			assertNotSame(modelBefore, harness.session.model.value, "the rename must really have published a model")
			assertEquals(1, seen.size)
		}

	/** A change to the set of parameters replaces the state, which opens on the live pose again. */
	@Test
	fun aNewParameterReplacesTheState() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)

			runOnIdle { harness.session.createParameter("Extra", ParameterKind.NORMAL) }
			waitForIdle()

			assertEquals(2, seen.size)
			assertEquals(2f, runOnIdle { seen.last().valueOf(parameterOf(harness, PanelIds.bodyX)) })
		}

	/**
	 * A mode change replaces the state with one that holds the new lock.  Locked, it shows the rest pose, as
	 * the viewport does; the values it holds carry across, and show again once the lock is gone.
	 */
	@Test
	fun aModeChangeReplacesTheWriterAndKeepsTheValues() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			runOnIdle { seen.single().commitValue(PanelIds.bodyX, 5f) }
			waitForIdle()
			assertEquals(5f, harness.committed(PanelIds.bodyX))

			runOnIdle { harness.enterEditMode() }
			waitForIdle()
			assertEquals(2, seen.size, "the lock is a value of the state, so a new lock is a new state")
			val cursorLocked = harness.historyCursor
			runOnIdle { seen.last().commitValue(PanelIds.bodyX, 7f) }
			waitForIdle()
			assertEquals(0f, runOnIdle { seen.last().valueOf(parameterOf(harness, PanelIds.bodyX)) }, "a locked state shows the rest pose")
			assertEquals(5f, harness.committed(PanelIds.bodyX))
			assertEquals(cursorLocked, harness.historyCursor)

			runOnIdle { harness.leaveEditMode() }
			waitForIdle()
			assertEquals(3, seen.size)
			assertEquals(5f, runOnIdle { seen.last().valueOf(parameterOf(harness, PanelIds.bodyX)) }, "the value carried across, and the locked write left it")
			runOnIdle { seen.last().commitValue(PanelIds.bodyX, 7f) }
			waitForIdle()
			assertEquals(7f, harness.committed(PanelIds.bodyX))
		}

	/** A cancel puts back the value the session committed, which no preview reaches, and records nothing. */
	@Test
	fun aCancelPutsBackTheCommittedValue() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val bodyX = parameterOf(harness, PanelIds.bodyX)
			val cursorBefore = harness.historyCursor
			runOnIdle { seen.last().preview(PanelIds.bodyX, 7f) }
			waitForIdle()
			assertEquals(7f, harness.live(PanelIds.bodyX), "precondition: the preview reached the renderer")

			runOnIdle { seen.last().cancelPreview(bodyX) }
			waitForIdle()

			assertEquals(2f, harness.live(PanelIds.bodyX), "the renderer is handed the committed value back")
			assertEquals(2f, runOnIdle { seen.last().valueOf(bodyX) }, "and so is the panel")
			assertEquals(cursorBefore, harness.historyCursor, "a cancel records no step")
		}

	/** A parameter the committed pose names no value for is at its default, so that is where a cancel puts it. */
	@Test
	fun aCancelOfAParameterThePoseDoesNotNameGoesBackToItsDefault() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val extraId = runOnIdle { harness.session.createParameter("Extra", ParameterKind.NORMAL) }
			waitForIdle()
			val extra = parameterOf(harness, extraId)
			assertNull(harness.committed(extraId), "precondition: the pose names no value for a new parameter")
			assertNotEquals(extra.default, extra.max, "precondition: the preview below moves the parameter")
			runOnIdle { seen.last().preview(extraId, extra.max) }
			waitForIdle()

			runOnIdle { seen.last().cancelPreview(extra) }
			waitForIdle()

			assertEquals(extra.default, harness.live(extraId))
			assertEquals(extra.default, runOnIdle { seen.last().valueOf(extra) })
		}

	/**
	 * An undo back past a new parameter's first scrub lands on a pose that does not name it, which puts it at its
	 * default, in the panel as in the renderer.
	 */
	@Test
	fun anUndoOfANewParametersFirstScrubPutsItBackAtItsDefault() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val extraId = runOnIdle { harness.session.createParameter("Extra", ParameterKind.NORMAL) }
			waitForIdle()
			val extra = parameterOf(harness, extraId)
			assertNull(harness.committed(extraId), "precondition: the pose names no value for a new parameter")
			assertNotEquals(extra.default, extra.max, "precondition: the scrub below moves the parameter")

			repeat(2) { round ->
				runOnIdle { seen.last().commitValue(extraId, extra.max) }
				waitForIdle()
				assertEquals(extra.max, runOnIdle { seen.last().valueOf(extra) }, "round $round: the scrub shows")

				runOnIdle { harness.session.undo() }
				waitForIdle()
				assertNull(harness.committed(extraId), "round $round: the undo lands on the pose that does not name it")
				assertEquals(extra.default, runOnIdle { seen.last().valueOf(extra) }, "round $round: and the panel shows its default")
			}

			runOnIdle { harness.session.redo() }
			waitForIdle()
			assertEquals(extra.max, runOnIdle { seen.last().valueOf(extra) }, "a redo puts the scrub back")
		}

	/** A parameter the pose does not name follows its default when the default is edited, as the renderer does. */
	@Test
	fun aNewParameterFollowsAnEditOfItsDefault() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val extraId = runOnIdle { harness.session.createParameter("Extra", ParameterKind.NORMAL) }
			waitForIdle()
			val extra = parameterOf(harness, extraId)
			assertNotEquals(extra.default, extra.max, "precondition: the edit below moves the default")

			runOnIdle { harness.session.setParameterRange(extraId, extra.min, extra.max, extra.max) }
			waitForIdle()

			assertNull(harness.committed(extraId), "precondition: the edit names no value for it either")
			assertEquals(extra.max, runOnIdle { seen.last().valueOf(parameterOf(harness, extraId)) })
		}

	/** A new parameter's first scrub, still held when Edit mode locks the pose, is dropped: it shows its default on the way out. */
	@Test
	fun aFirstScrubHeldIntoEditModeIsDropped() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val extraId = runOnIdle { harness.session.createParameter("Extra", ParameterKind.NORMAL) }
			waitForIdle()
			val extra = parameterOf(harness, extraId)
			runOnIdle { seen.last().preview(extraId, extra.max) }
			waitForIdle()

			runOnIdle { harness.enterEditMode() }
			waitForIdle()
			runOnIdle { harness.leaveEditMode() }
			waitForIdle()

			assertEquals(extra.default, runOnIdle { seen.last().valueOf(extra) })
			assertEquals(2f, runOnIdle { seen.last().valueOf(parameterOf(harness, PanelIds.bodyX)) }, "and a posed parameter keeps its value")
		}

	/**
	 * A gesture elsewhere, a turning knob, keeps its value in the panel while another parameter's commit lands and while
	 * that commit is undone, whether or not the pose names the parameter yet.
	 */
	@Test
	fun aCommitLeavesWhatAnotherGesturePreviews() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val extraId = runOnIdle { harness.session.createParameter("Extra", ParameterKind.NORMAL) }
			waitForIdle()
			val extra = parameterOf(harness, extraId)
			val angleX = parameterOf(harness, PanelIds.angleX)
			val bodyX = parameterOf(harness, PanelIds.bodyX)
			assertNull(harness.committed(extraId), "precondition: the pose names no value for a new parameter")
			runOnIdle {
				harness.liveParamsHandle.preview(PanelIds.angleX, 20f)
				harness.liveParamsHandle.preview(extraId, extra.max)
			}
			waitForIdle()

			runOnIdle { seen.last().commitValue(PanelIds.bodyX, 5f) }
			waitForIdle()
			assertEquals(5f, runOnIdle { seen.last().valueOf(bodyX) })
			assertEquals(20f, runOnIdle { seen.last().valueOf(angleX) }, "the commit leaves a turning parameter where it is")
			assertEquals(extra.max, runOnIdle { seen.last().valueOf(extra) }, "and one the pose does not name")
			assertEquals(3f, harness.committed(PanelIds.angleX), "the commit records its own parameter alone")

			runOnIdle { harness.session.undo() }
			waitForIdle()
			assertEquals(2f, runOnIdle { seen.last().valueOf(bodyX) })
			assertEquals(20f, runOnIdle { seen.last().valueOf(angleX) }, "and so does its undo")
			assertEquals(extra.max, runOnIdle { seen.last().valueOf(extra) })

			runOnIdle { harness.liveParamsHandle.commit(setOf(PanelIds.angleX, extraId)) }
			waitForIdle()
			runOnIdle { harness.session.undo() }
			waitForIdle()
			assertEquals(3f, runOnIdle { seen.last().valueOf(angleX) }, "once the turn is committed, an undo takes it back")
			assertEquals(extra.default, runOnIdle { seen.last().valueOf(extra) })
		}

	/** A recomposition that changes nothing the state is keyed on hands back the same instance. */
	@Test
	fun aCommitKeepsTheState() =
		runComposeUiTest {
			val harness = ParametersPanelHarness()
			val seen = collectPoseStates(harness)
			val first = seen.single()

			runOnIdle { first.commitValue(PanelIds.bodyX, 5f) }
			waitForIdle()

			assertSame(first, seen.single(), "a commit publishes a pose, which recomposes the caller and must not rebuild the state")
		}
}