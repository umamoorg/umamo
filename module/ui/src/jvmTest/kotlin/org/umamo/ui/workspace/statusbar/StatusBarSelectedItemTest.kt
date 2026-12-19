package org.umamo.ui.workspace.statusbar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.SelectionTarget
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.defaultKeymap
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.model.LocalPuppet
import org.umamo.ui.model.LocalSelection
import org.umamo.ui.model.rememberSessionEditorState
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_HEAD
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.HoveredSurfaceTracker
import org.umamo.ui.workspace.LocalHoveredSurfaceTracker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The status strip's selected-item zone names what is selected as the session selects it: the active object where
 * whole objects are selected, a posed bone included, and nothing for a lattice whose points are all unselected.
 */
@OptIn(ExperimentalTestApi::class)
class StatusBarSelectedItemTest {
	/** How many text nodes on the strip read exactly [name]. */
	private fun ComposeUiTest.namedCount(name: String): Int = onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().size

	/**
	 * Composes the strip over a rig session with [target] selected and active, with no commands registered so the
	 * hint zone is empty.
	 */
	private fun ComposeUiTest.composeStripOver(target: SelectionTarget): EditorSession =
		latticeRigSession(listOf(target)).also { session ->
			setContent {
				UmamoTheme {
					val puppet by session.model.collectAsState()
					CompositionLocalProvider(
						LocalCommands provides CommandRegistry(),
						LocalKeymap provides defaultKeymap(),
						LocalHoveredSurfaceTracker provides HoveredSurfaceTracker(),
						LocalEditorSession provides session,
						LocalPuppet provides puppet,
						LocalSelection provides rememberSessionEditorState(session),
					) {
						Box(modifier = Modifier.width(1200.dp)) {
							StatusBar(modifier = Modifier.fillMaxWidth())
						}
					}
				}
			}
			waitForIdle()
		}

	@Test
	fun aPosedBoneIsNamedAsInObjectMode() =
		runComposeUiTest {
			val session = composeStripOver(SelectionTarget.Deformer(LATTICE_RIG_TURN))
			assertEquals(1, namedCount("turn"), "Object mode names the active bone")

			session.togglePoseMode()
			waitForIdle()
			assertEquals(EditorMode.Pose, session.mode.value)
			assertTrue(session.meshSelection.value.owners.isEmpty(), "the bone is posed whole, with no elements in the session")
			assertEquals(1, namedCount("turn"), "and so does bone posing")
		}

	@Test
	fun aPosedLatticeCountsItsPointsInstead() =
		runComposeUiTest {
			val session = composeStripOver(SelectionTarget.Deformer(LATTICE_RIG_HEAD))
			assertEquals(1, namedCount("head"), "Object mode names the active warp")

			session.togglePoseMode()
			waitForIdle()
			assertEquals(EditorMode.Pose, session.mode.value)
			assertTrue(session.meshSelection.value.owners.isNotEmpty(), "the lattice is the session's owner")
			assertEquals(0, namedCount("head"), "a lattice session shows its element count, and none is selected yet")
		}
}