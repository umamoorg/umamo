package org.umamo.ui.kit.field

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.Text
import org.umamo.ui.theme.LocalUmamoIcons
import org.umamo.ui.theme.UmamoTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The relation list's rows: one of them can be the active row, which a click on another moves and which the list
 * keeps in view; a row can be one that is never removed; and a row can carry a control of its own.  A list given none
 * of that is the plain add-and-remove list.
 */
@OptIn(ExperimentalTestApi::class)
class RelationListFieldTest {
	private val removeDescription = "Remove"

	/**
	 * Mounts a list of [entries] whose active row is held by the test.
	 *
	 * @param List<String> entries The rows, by name.
	 * @param String?      active  The row active at first, or null for a list with no active row.
	 * @param Function     onState Receives the active row after each click, and each removed row.
	 */
	private fun ComposeUiTest.mount(entries: List<String>, active: String?, onState: (activated: String?, removed: String?) -> Unit = { _, _ -> }) {
		setContent {
			UmamoTheme {
				var activeRow by remember { mutableStateOf(active) }
				Box(modifier = Modifier.width(240.dp)) {
					RelationListField(
						entries = entries,
						candidates = emptyList(),
						label = { entry -> entry },
						keyOf = { entry -> entry },
						icon = { LocalUmamoIcons.bone },
						onAdd = {},
						onRemove = { entry -> onState(null, entry) },
						removeDescription = removeDescription,
						activeKey = activeRow,
						onActivate =
							if (active != null) {
								{ entry ->
									activeRow = entry
									onState(entry, null)
								}
							} else {
								null
							},
						removable = { entry -> entry != "parent" },
						entryControl = { entry ->
							if (entry != "parent") {
								Text("lock of $entry")
							}
						},
					)
				}
			}
		}
		waitForIdle()
	}

	/**
	 * How many rows are marked as the active one and read [name].
	 *
	 * @param String name The row's name.
	 * @return Int The count.
	 */
	private fun ComposeUiTest.activeRowsReading(name: String): Int = onAllNodes(isSelected() and hasText(name)).fetchSemanticsNodes().size

	@Test
	fun aClickMovesTheActiveRow() =
		runComposeUiTest {
			var activated: String? = null
			mount(listOf("parent", "upper", "lower"), active = "upper") { entry, _ -> activated = entry ?: activated }

			assertEquals(1, activeRowsReading("upper"))
			assertEquals(0, activeRowsReading("lower"))

			onNodeWithText("lower").performClick()
			waitForIdle()

			assertEquals("lower", activated)
			assertEquals(1, activeRowsReading("lower"))
			assertEquals(0, activeRowsReading("upper"), "one row is active at a time")
		}

	@Test
	fun aRowThatCannotBeRemovedHasNoRemoveButtonAndARowCarriesItsOwnControl() =
		runComposeUiTest {
			var removed: String? = null
			mount(listOf("parent", "upper", "lower"), active = "parent") { _, entry -> removed = entry ?: removed }

			onAllNodesWithContentDescription(removeDescription).assertCountEquals(2)
			onNodeWithText("lock of upper").assertIsDisplayed()
			onAllNodes(hasText("lock of parent")).assertCountEquals(0)

			onAllNodesWithContentDescription(removeDescription)[0].performClick()
			waitForIdle()

			assertEquals("upper", removed, "the first remove button is the first removable row's")
		}

	/** A list with no active row marks none, and a click on a row does nothing. */
	@Test
	fun aListWithNoActiveRowIsThePlainList() =
		runComposeUiTest {
			var activated: String? = null
			mount(listOf("upper", "lower"), active = null) { entry, _ -> activated = entry ?: activated }

			onAllNodes(isSelected()).assertCountEquals(0)
			onNodeWithText("lower").performClick()
			waitForIdle()

			assertEquals(null, activated)
			onAllNodes(isSelected()).assertCountEquals(0)
		}

	/** The list opens about four rows tall, so a ninth row is out of view until it is the active one. */
	@Test
	fun theActiveRowIsScrolledIntoView() =
		runComposeUiTest {
			val rows = (1..9).map { index -> "row $index" }
			mount(rows, active = "row 9")

			onNodeWithText("row 9").assertIsDisplayed()
			onNodeWithText("row 1").assertIsNotDisplayed()

			// The first row is out of reach of the pointer, so it is made active through its own click action.
			onNodeWithText("row 1").performSemanticsAction(SemanticsActions.OnClick)
			waitForIdle()

			onNodeWithText("row 1").assertIsDisplayed()
			onNodeWithText("row 9").assertIsNotDisplayed()
		}
}