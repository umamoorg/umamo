package org.umamo.ui.action

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.jetbrains.compose.resources.getString
import org.umamo.ui.kit.button.SEGMENT_GAP
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.cmd_vertex_group_remove_from_all
import org.umamo.ui.resources.menu_file_new
import org.umamo.ui.resources.menu_file_save
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.UmamoTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The buttons that stand for one command, over commands made up for each case: a button is its command's - the
 * title or the glyph, the pick, when it is grayed, and when it is lit - and reads the command's live state again
 * whenever its caller recomposes.
 */
@OptIn(ExperimentalTestApi::class)
class CommandControlsTest {
	/**
	 * Mounts [content] over [commands].
	 *
	 * @param CommandRegistry commands The registry the buttons read and dispatch through.
	 * @param Function        content  The buttons under test.
	 */
	private fun ComposeUiTest.mount(commands: CommandRegistry, content: @Composable () -> Unit) {
		setContent {
			UmamoTheme {
				CompositionLocalProvider(LocalCommands provides commands) {
					Column { content() }
				}
			}
		}
		waitForIdle()
	}

	/**
	 * How many nodes are lit: selected, and holding the button described as [description].
	 *
	 * @param String description The button's accessible label.
	 * @return Int The count.
	 */
	private fun ComposeUiTest.litButtons(description: String): Int = onAllNodes(isSelected() and hasAnyDescendant(hasContentDescription(description))).fetchSemanticsNodes().size

	@Test
	fun aCommandButtonIsLabeledByItsTitleAndRunsItsCommand() =
		runComposeUiTest {
			var runCount = 0
			val commands = CommandRegistry().also { registry -> registry.register(Command("test.save", title = Res.string.menu_file_save, handler = { runCount++ })) }
			mount(commands) { CommandButton("test.save") }

			onNodeWithText("Save").assertIsEnabled().performClick()
			waitForIdle()

			assertEquals(1, runCount)
		}

	/** Under its family's heading a button wears the label the command goes by there, and runs the same command. */
	@Test
	fun aButtonUnderItsFamilysHeadingWearsTheCommandsRowLabel() =
		runComposeUiTest {
			var runCount = 0
			val commands =
				CommandRegistry().also { registry ->
					registry.register(Command("test.save", title = Res.string.menu_file_save, group = CommandFamily.File, groupLabel = Res.string.menu_file_new, handler = { runCount++ }))
				}
			mount(commands) { CommandButton("test.save", underHeading = true) }

			onAllNodesWithText("Save").assertCountEquals(0)
			onNodeWithText("New").assertIsEnabled().performClick()
			waitForIdle()

			assertEquals(1, runCount)
		}

	/** A button whose command nothing has registered draws nothing, and appears when its command is registered. */
	@Test
	fun aButtonWithNoCommandDrawsNothingUntilItIsRegistered() =
		runComposeUiTest {
			val commands = CommandRegistry()
			mount(commands) {
				CommandButton("test.save")
				CommandIconButton("test.new")
			}

			assertEquals(0, onAllNodes(hasContentDescription("New")).fetchSemanticsNodes().size)

			runOnIdle {
				commands.register(Command("test.save", title = Res.string.menu_file_save, handler = {}))
				commands.register(Command("test.new", title = Res.string.menu_file_new, icon = LocalUmamoIcons.cursor, handler = {}))
			}
			waitForIdle()

			onNodeWithText("Save").assertExists()
			onNodeWithContentDescription("New").assertExists()
		}

	/**
	 * Whether a command applies cannot be observed, so a button reads it again whenever its caller recomposes - and is
	 * not skipped for being handed the same command id as last time.
	 */
	@Test
	fun aButtonIsGrayedWithItsCommandAndReadsItAgainWhenItsCallerRecomposes() =
		runComposeUiTest {
			var applies by mutableStateOf(false)
			val commands =
				CommandRegistry().also { registry ->
					registry.register(Command("test.save", title = Res.string.menu_file_save, availability = CommandAvailability { applies }, handler = {}))
					registry.register(Command("test.new", title = Res.string.menu_file_new, availability = CommandAvailability { applies }, icon = LocalUmamoIcons.cursor, handler = {}))
				}
			mount(commands) {
				ObserveForCommands(applies)
				CommandButton("test.save")
				CommandIconButton("test.new")
			}

			onNodeWithText("Save").assertIsNotEnabled()
			onNodeWithContentDescription("New").assertIsNotEnabled()

			runOnIdle { applies = true }
			waitForIdle()

			onNodeWithText("Save").assertIsEnabled()
			onNodeWithContentDescription("New").assertIsEnabled()
		}

	/**
	 * A row of joined buttons shares its width equally, a seam apart, closes over a command nothing has registered, and
	 * reads each command's live state again whenever its caller recomposes.
	 */
	@Test
	fun aButtonRowJoinsItsRegisteredCommands() =
		runComposeUiTest {
			var applies by mutableStateOf(false)
			val commands =
				CommandRegistry().also { registry ->
					registry.register(Command("test.save", title = Res.string.menu_file_save, handler = {}))
					registry.register(Command("test.new", title = Res.string.menu_file_new, availability = CommandAvailability { applies }, handler = {}))
				}
			mount(commands) {
				ObserveForCommands(applies)
				Box(modifier = Modifier.width(201.dp)) {
					CommandButtonRow(listOf("test.save", "test.absent", "test.new"))
				}
			}

			val save = onNodeWithText("Save").getUnclippedBoundsInRoot()
			val new = onNodeWithText("New").getUnclippedBoundsInRoot()

			assertEquals(0f, save.left.value, 0.5f)
			assertEquals(100f, save.width.value, 0.5f)
			assertEquals(100f, new.width.value, 0.5f)
			assertEquals(SEGMENT_GAP.value, (new.left - save.right).value, 0.5f, "the second button follows the first past the seam alone")

			onNodeWithText("Save").assertIsEnabled()
			onNodeWithText("New").assertIsNotEnabled()

			runOnIdle { applies = true }
			waitForIdle()

			onNodeWithText("New").assertIsEnabled()
		}

	/** In a row too narrow for a label, every button still stands one line tall. */
	@Test
	fun aButtonRowKeepsOneHeightWhenItsLabelsDoNotFit() =
		runComposeUiTest {
			val commands =
				CommandRegistry().also { registry ->
					registry.register(Command("test.save", title = Res.string.menu_file_save, handler = {}))
					registry.register(Command("test.pin", title = Res.string.cmd_vertex_group_remove_from_all, handler = {}))
				}
			var rowWidth by mutableStateOf(600.dp)
			mount(commands) {
				Box(modifier = Modifier.width(rowWidth)) {
					CommandButtonRow(listOf("test.save", "test.pin"))
				}
			}
			val longLabel = getString(Res.string.cmd_vertex_group_remove_from_all)
			val roomyHeight = onNodeWithText(longLabel).getUnclippedBoundsInRoot().height

			runOnIdle { rowWidth = 120.dp }
			waitForIdle()

			assertEquals(roomyHeight.value, onNodeWithText(longLabel).getUnclippedBoundsInRoot().height.value, 0.5f, "the label is cut short, not wrapped")
			assertEquals(roomyHeight.value, onNodeWithText("Save").getUnclippedBoundsInRoot().height.value, 0.5f)
		}

	/** An icon button is lit while its command is the one in effect, read again whenever its caller recomposes. */
	@Test
	fun anIconButtonIsLitWhileItsCommandIsInEffect() =
		runComposeUiTest {
			var armed by mutableStateOf(false)
			var runCount = 0
			val tool = Command("test.tool", title = Res.string.menu_file_new, icon = LocalUmamoIcons.cursor, state = CommandState { armed }, handler = { runCount++ })
			val commands = CommandRegistry().also { registry -> registry.register(tool) }
			mount(commands) {
				ObserveForCommands(armed)
				CommandIconButton(tool)
			}

			assertEquals(0, litButtons("New"))

			runOnIdle { armed = true }
			waitForIdle()

			assertEquals(1, litButtons("New"))

			onNodeWithContentDescription("New").performClick()
			waitForIdle()

			assertEquals(1, runCount)
		}

	/**
	 * A button may say more than its command knows: a glyph and hover text of its own, and something done around the
	 * dispatch.  When it is grayed and what it runs are still the command's.
	 */
	@Test
	fun anIconButtonCanWearItsOwnFaceAndBracketItsDispatch() =
		runComposeUiTest {
			val order = ArrayList<String>()
			val commands =
				CommandRegistry().also { registry ->
					registry.register(Command("test.reload", title = Res.string.menu_file_new, icon = LocalUmamoIcons.cursor, handler = { order.add("run") }))
				}
			mount(commands) {
				CommandIconButton("test.reload", icon = LocalUmamoIcons.selection, description = "Files changed on disk") { dispatch ->
					order.add("before")
					dispatch()
				}
			}

			assertEquals(0, onAllNodes(hasContentDescription("New")).fetchSemanticsNodes().size, "the button's own description replaces the title")

			onNodeWithContentDescription("Files changed on disk").performClick()
			waitForIdle()

			assertEquals(listOf("before", "run"), order)
		}
}