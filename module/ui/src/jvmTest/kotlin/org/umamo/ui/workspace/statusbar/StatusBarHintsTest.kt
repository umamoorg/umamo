package org.umamo.ui.workspace.statusbar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.umamo.edit.EditorMode
import org.umamo.edit.SelectionTarget
import org.umamo.edit.switchEditOwner
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.LocalKeymap
import org.umamo.ui.action.defaultKeymap
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.status_bind_brush
import org.umamo.ui.resources.status_bind_extrude
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.HoveredSurface
import org.umamo.ui.workspace.HoveredSurfaceTracker
import org.umamo.ui.workspace.LocalHoveredSurfaceTracker
import org.umamo.ui.workspace.SpaceKind
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.shellCommandTables
import kotlin.test.Test
import kotlin.test.assertEquals

/** The status bar's shortcut suggestions as they follow what is being edited. */
@OptIn(ExperimentalTestApi::class)
class StatusBarHintsTest {
	/**
	 * Whether the strip suggests [label].
	 *
	 * @param String label The suggestion's label.
	 * @return Boolean True when it is among the suggestions.
	 */
	private fun ComposeUiTest.suggests(label: String): Boolean = onAllNodesWithText(label, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

	/** Moving Edit mode from a mesh to a bone takes the brush off the bar and puts Extrude on it, with the mode unchanged. */
	@Test
	fun theSuggestionsFollowWhatIsBeingEdited() =
		runComposeUiTest {
			val brush = getString(Res.string.status_bind_brush)
			val extrude = getString(Res.string.status_bind_extrude)
			val session = latticeRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART)))
			session.setMode(EditorMode.Edit)
			val commands = CommandRegistry().also { registry -> registry.registerAll(shellCommandTables(session)) }
			val tracker = HoveredSurfaceTracker().also { tracker -> tracker.lastTouched = HoveredSurface("viewport", SpaceKind.Viewport2D) }
			setContent {
				UmamoTheme {
					CompositionLocalProvider(
						LocalCommands provides commands,
						LocalKeymap provides defaultKeymap(),
						LocalHoveredSurfaceTracker provides tracker,
						LocalEditorSession provides session,
					) {
						Box(modifier = Modifier.width(2400.dp)) {
							StatusBar(modifier = Modifier.fillMaxWidth())
						}
					}
				}
			}
			waitForIdle()
			assertEquals(true to false, suggests(brush) to suggests(extrude), "over a mesh")

			runOnIdle { session.switchEditOwner(ElementOwner.Bone(LATTICE_RIG_TURN)) }
			waitForIdle()
			assertEquals(EditorMode.Edit, session.mode.value)
			assertEquals(false to true, suggests(brush) to suggests(extrude), "over a bone")
		}
}