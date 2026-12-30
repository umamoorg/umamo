package org.umamo.ui.kit.field

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.UmamoTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What typing in a number field hands its owner.  The field shows a rounded number, and one brought into its range, so
 * the text it opens on is not the value it stands for: only text the rigger changed is an entry.
 */
@OptIn(ExperimentalTestApi::class)
class NumberFieldEntryTest {
	/** Every value the field committed, in order. */
	private val committed = ArrayList<Float>()

	/** Something beside the field to give the focus to. */
	private val elsewhere = FocusRequester()

	/**
	 * Mounts a field over a third, shown as 0.333, and opens it to type in.
	 *
	 * @param Boolean plain Whether it is the bare type-in box, which stays the same one from one entry to the next.
	 */
	private fun ComposeUiTest.openField(plain: Boolean = false) {
		setContent {
			UmamoTheme {
				Column(modifier = Modifier.fillMaxSize().focusRequester(elsewhere).focusable()) {
					NumberField(value = 1f / 3f, onValueChange = { value -> committed.add(value) }, range = 0f..1f, modifier = Modifier.width(120.dp), decimals = 3, plain = plain)
				}
			}
		}
		onNodeWithText(SHOWN).performMouseInput { click() }
		waitForIdle()
	}

	/**
	 * Presses [key] in the open field.
	 *
	 * @param Key key The key to press.
	 */
	private fun ComposeUiTest.press(key: Key) {
		onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(key) }
		waitForIdle()
	}

	@Test
	fun leavingAFieldWithItsTextAsItWasCommitsNothing() =
		runComposeUiTest {
			openField()

			runOnIdle { elsewhere.requestFocus() }
			waitForIdle()

			assertEquals(emptyList<Float>(), committed)
			onNodeWithText(SHOWN).assertExists()
		}

	/** Neither Enter nor a moved caret makes an entry of the text the field opened on. */
	@Test
	fun confirmingTheTextAsItWasCommitsNothing() =
		runComposeUiTest {
			openField()

			press(Key.DirectionLeft)
			press(Key.Enter)

			assertEquals(emptyList<Float>(), committed)
			onNodeWithText(SHOWN).assertExists()
		}

	/** Typing the number the field shows sets that number: the rigger asked for it. */
	@Test
	fun typingTheShownNumberAgainCommitsIt() =
		runComposeUiTest {
			openField()

			onNode(hasSetTextAction() and isFocused()).performTextClearance()
			onNode(hasSetTextAction() and isFocused()).performTextInput(SHOWN)
			press(Key.Enter)

			assertEquals(listOf(0.333f), committed)
		}

	/** Leaving a field, a plain one too, commits what was typed in it, and the next time it is opened starts over. */
	@Test
	fun leavingAFieldCommitsWhatWasTyped() {
		for (plain in listOf(false, true)) {
			committed.clear()

			runComposeUiTest {
				openField(plain)

				onNode(hasSetTextAction() and isFocused()).performTextReplacement("0.5")
				runOnIdle { elsewhere.requestFocus() }
				waitForIdle()
				assertEquals(listOf(0.5f), committed, "plain: $plain")

				onNodeWithText(SHOWN).performMouseInput { click() }
				waitForIdle()
				press(Key.Enter)
				assertEquals(listOf(0.5f), committed, "the value did not take, and opening the field again is no entry, plain: $plain")
			}
		}
	}

	private companion object {
		/** A third as the field shows it. */
		const val SHOWN = "0.333"
	}
}