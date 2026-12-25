package org.umamo.ui.viewport.viewport2d

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.EditorMode
import org.umamo.edit.SelectionTarget
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.ActiveMeshInfoLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the active-object chip over an active deformer: the 2D viewport shows "Part | Warp" with its parent deformer
 * below in Object and Pose mode, and a surface that shows no deformers (the UV editor) shows nothing.  A bone keeps
 * its chip while bones are posed, where the session holds no elements to name an owner by.
 */
@OptIn(ExperimentalTestApi::class)
class ActiveDeformerChipTest {
	@Test
	fun anActiveWarpHasItsChipWhereDeformersShow() =
		runComposeUiTest {
			val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_HEAD)))
			setContent {
				UmamoTheme {
					ActiveMeshInfoLabel(session = session, showsDeformers = true)
					ActiveMeshInfoLabel(session = session)
				}
			}
			waitForIdle()

			assertEquals(1, onAllNodesWithText("Body | head", useUnmergedTree = true).fetchSemanticsNodes().size, "the viewport's chip, and not the UV editor's")
			assertEquals(1, onAllNodesWithText("body", useUnmergedTree = true).fetchSemanticsNodes().size, "with the parent deformer below")

			session.togglePoseMode()
			waitForIdle()
			assertEquals(1, onAllNodesWithText("Body | head", useUnmergedTree = true).fetchSemanticsNodes().size, "Pose mode shows it too")
		}

	@Test
	fun anActiveBoneKeepsItsChipWhileBonesArePosed() =
		runComposeUiTest {
			val session = latticeRigSession(listOf(SelectionTarget.Deformer(LATTICE_RIG_TURN)))
			setContent {
				UmamoTheme {
					ActiveMeshInfoLabel(session = session, showsDeformers = true)
				}
			}
			waitForIdle()

			assertEquals(1, onAllNodesWithText("Body | turn", useUnmergedTree = true).fetchSemanticsNodes().size, "Object mode names the bone")

			session.togglePoseMode()
			waitForIdle()
			assertEquals(EditorMode.Pose, session.mode.value)
			assertTrue(session.meshSelection.value.owners.isEmpty(), "the bone is posed whole, with no elements in the session")
			assertEquals(1, onAllNodesWithText("Body | turn", useUnmergedTree = true).fetchSemanticsNodes().size, "and so does bone posing")
		}
}