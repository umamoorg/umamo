package org.umamo.ui.workspace.spaces.viewport2d

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorMode
import org.umamo.edit.EditorSession
import org.umamo.edit.MeshOperatorKind
import org.umamo.edit.SelectionTarget
import org.umamo.edit.switchEditOwner
import org.umamo.edit.transform.beginBoxSelect
import org.umamo.edit.transform.beginBrush
import org.umamo.edit.transform.beginObjectOperator
import org.umamo.runtime.model.ElementOwner
import org.umamo.ui.action.CommandRegistry
import org.umamo.ui.action.LocalCommands
import org.umamo.ui.action.recordingRegistryOf
import org.umamo.ui.model.LocalEditorSession
import org.umamo.ui.theme.UmamoTheme
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_ART
import org.umamo.ui.viewport.viewport2d.LATTICE_RIG_TURN
import org.umamo.ui.viewport.viewport2d.latticeRigSession
import org.umamo.ui.workspace.commands.commandFixtureSession
import org.umamo.ui.workspace.commands.registerAll
import org.umamo.ui.workspace.commands.shellCommandTables
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies the viewport toolbar reflects the viewport tool family from the command registry.
 */
@OptIn(ExperimentalTestApi::class)
class ViewportToolbarTest {
	/**
	 * Mounts the toolbar over [commands], with [session] as the open document.
	 *
	 * @param EditorSession?  session  The open document's session, or null for none.
	 * @param CommandRegistry commands The registry the toolbar lists its tools from: the shell's tables over
	 *                                 [session] unless a case hands in its own.
	 */
	private fun ComposeUiTest.mountToolbar(
		session: EditorSession?,
		commands: CommandRegistry = CommandRegistry().also { registry -> registry.registerAll(shellCommandTables(session)) },
	) {
		setContent {
			UmamoTheme {
				CompositionLocalProvider(LocalCommands provides commands, LocalEditorSession provides session) {
					ViewportToolbarOverlay()
				}
			}
		}
		waitForIdle()
	}

	/**
	 * The tools whose buttons are lit, by accessible name.
	 *
	 * @return List<String> The lit tools.
	 */
	private fun ComposeUiTest.litTools(): List<String> = TOOLS.filter { tool -> onAllNodes(isSelected() and hasAnyDescendant(hasContentDescription(tool))).fetchSemanticsNodes().isNotEmpty() }

	@Test
	fun theStripIsTheToolFamilyTopToBottom() =
		runComposeUiTest {
			mountToolbar(commandFixtureSession(EditorMode.Edit))

			val tops = TOOLS.map { tool -> onNodeWithContentDescription(tool).assertIsEnabled().getUnclippedBoundsInRoot().top.value }

			assertEquals(tops.sorted(), tops, "the select tools, then Grab, Rotate, Scale, then the brushes")
			assertEquals(TOOLS.size, tops.toSet().size, "one button apiece")
		}

	/** A tool armed or begun anywhere - its key, the palette - is the one the strip lights. */
	@Test
	fun theArmedToolIsTheOneLit() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Object)
			mountToolbar(session)

			assertEquals(emptyList(), litTools())

			runOnIdle { session.beginBoxSelect("area") }
			waitForIdle()

			assertEquals(listOf("Box Select"), litTools())

			runOnIdle {
				session.clearSelectTool()
				session.beginObjectOperator(MeshOperatorKind.Rotate, "area")
			}
			waitForIdle()

			assertEquals(listOf("Rotate Vertices"), litTools())
		}

	/** An armed brush stays highlighted even while a select tool is active on top of it. */
	@Test
	fun theArmedBrushIsLit() =
		runComposeUiTest {
			val session = commandFixtureSession(EditorMode.Edit)
			mountToolbar(session)
			assertEquals(emptyList(), litTools())

			runOnIdle { session.beginBrush(BrushKind.Grab, "area") }
			waitForIdle()
			assertEquals(listOf("Grab Brush"), litTools())

			runOnIdle { session.beginBoxSelect("area") }
			waitForIdle()
			assertEquals(listOf("Box Select", "Grab Brush"), litTools())

			runOnIdle {
				session.clearSelectTool()
				session.clearBrush()
			}
			waitForIdle()
			assertEquals(emptyList(), litTools())
		}

	/** Brushes are disabled when there is nothing to brush, across mode and edit-owner changes. */
	@Test
	fun theBrushesAreGrayedWhereThereIsNothingToBrush() =
		runComposeUiTest {
			val session = latticeRigSession(listOf(SelectionTarget.Drawable(LATTICE_RIG_ART)))
			mountToolbar(session)
			onNodeWithContentDescription("Grab Brush").assertIsNotEnabled()

			runOnIdle { session.setMode(EditorMode.Edit) }
			waitForIdle()
			onNodeWithContentDescription("Grab Brush").assertIsEnabled()

			runOnIdle { session.switchEditOwner(ElementOwner.Bone(LATTICE_RIG_TURN)) }
			waitForIdle()
			assertTrue(session.meshSelection.value.editsBones, "fixture: Edit mode has moved to a bone")
			onNodeWithContentDescription("Grab Brush").assertIsNotEnabled()
			onNodeWithContentDescription("Grab Vertices").assertIsEnabled()
		}

	@Test
	fun aButtonRunsItsToolsCommand() =
		runComposeUiTest {
			val dispatched = ArrayList<String>()
			val session = commandFixtureSession(EditorMode.Edit)
			mountToolbar(session, recordingRegistryOf(shellCommandTables(session), dispatched))

			for (tool in TOOLS) {
				onNodeWithContentDescription(tool).performClick()
			}

			waitForIdle()

			assertEquals(listOf("mesh.boxSelect", "mesh.circleSelect", "mesh.grab", "mesh.rotate", "mesh.scale", "brush.grab", "brush.push", "brush.smooth", "brush.pinch"), dispatched)
		}

	/** With no open document the strip still shows its tools, grayed: the chrome reads the same before the first file opens. */
	@Test
	fun withNoDocumentTheToolsAreShownGrayed() =
		runComposeUiTest {
			mountToolbar(session = null)

			for (tool in TOOLS) {
				onNodeWithContentDescription(tool).assertIsNotEnabled()
			}
		}

	private companion object {
		/** The tools' accessible names, their commands' titles, in the strip's order. */
		val TOOLS = listOf("Box Select", "Circle Select", "Grab Vertices", "Rotate Vertices", "Scale Vertices", "Grab Brush", "Push Brush", "Smooth Brush", "Pinch Brush")
	}
}