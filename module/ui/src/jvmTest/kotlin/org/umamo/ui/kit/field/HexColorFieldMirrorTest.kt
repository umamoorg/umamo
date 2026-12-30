package org.umamo.ui.kit.field

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Verifies that [HexColorField] follows external value changes even while focused.
 * Its swatch picker, parameter scrubs, and undo all update the value underneath it, and focus is not
 * automatically cleared after a click.
 */
class HexColorFieldMirrorTest {
	private val green = "#FF3DFF00"
	private val magenta = "#FFFF00FF"

	/** An external change lands in the field even though the field is focused. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun anExternalChangeReachesAFocusedField() =
		runComposeUiTest {
			var value by mutableStateOf(green)
			setContent {
				Box(modifier = Modifier.width(240.dp)) {
					HexColorField(
						value = value,
						onValueChange = { hex -> value = hex },
					)
				}
			}
			// Focus the field, then change the value externally.
			field().performClick()
			waitForIdle()
			value = magenta
			waitForIdle()
			field().assertTextEquals(magenta)
		}

	/** Typing is not fought: the user's own edit round-trips and the field keeps what they typed. */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun typingIsNotClobberedByItsOwnRoundTrip() =
		runComposeUiTest {
			var value by mutableStateOf(green)
			setContent {
				Box(modifier = Modifier.width(240.dp)) {
					HexColorField(
						value = value,
						onValueChange = { hex -> value = hex },
					)
				}
			}
			field().performClick()
			field().performTextClearance()
			field().performTextInput(magenta)
			waitForIdle()
			field().assertTextEquals(magenta)
			assertEquals(magenta, value, "a parseable edit commits out through onValueChange")
		}

	/**
	 * Moving the caret or selection is not an edit and must not invoke `onValueChange`.
	 *
	 * `BasicTextField`'s `TextFieldValue` overload reports selection moves through the same callback as
	 * typing; committing those on a keyed channel creates an undo step and an uncommitted-edit tint.
	 */
	@OptIn(ExperimentalTestApi::class)
	@Test
	fun movingTheSelectionPersistsNothing() =
		runComposeUiTest {
			var value by mutableStateOf(green)
			var commits = 0
			setContent {
				Box(modifier = Modifier.width(240.dp)) {
					HexColorField(
						value = value,
						onValueChange = { hex ->
							commits++
							value = hex
						},
					)
				}
			}
			field().performClick()
			waitForIdle()
			// Count from here because the click itself places a caret, which is the very thing under test.
			val commitsBeforeSelecting = commits

			field().performTextInputSelection(TextRange(0, value.length))
			waitForIdle()
			assertEquals(commitsBeforeSelecting, commits, "selecting the text is not an edit of it")

			field().performTextClearance()
			field().performTextInput(magenta)
			waitForIdle()
			assertEquals(magenta, value, "but a real edit still persists")
		}

	/**
	 * Returns the editable text node inside the field.
	 * Selected by its set-text action because the caller's modifier lands on the outer row containing the swatch.
	 *
	 * @return SemanticsNodeInteraction The text node.
	 */
	@OptIn(ExperimentalTestApi::class)
	private fun ComposeUiTest.field() = onNode(hasSetTextAction())
}