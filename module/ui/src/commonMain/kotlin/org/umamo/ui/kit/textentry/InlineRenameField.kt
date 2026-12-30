package org.umamo.ui.kit.textentry

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Shared single-line inline rename field.  Starts with [initialName] selected, commits on Enter or
 * click-away, and cancels on Escape via [LocalInlineEditController] or when left blank.
 *
 * @param String    initialName The current name, pre-selected for replacement.
 * @param TextStyle textStyle   The text style (the caller supplies the color to match its context).
 * @param Color     cursorColor The text-cursor color.
 * @param Function  onCommit    Called with the trimmed new name when the edit is confirmed (never blank).
 * @param Function  onCancel    Called when the edit is abandoned (Escape or a blank name).
 * @param Modifier  modifier    The layout modifier for the field.
 */
@Composable
fun InlineRenameField(
	initialName: String,
	textStyle: TextStyle,
	cursorColor: Color,
	onCommit: (String) -> Unit,
	onCancel: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val controller = LocalInlineEditController.current
	val focusRequester = remember { FocusRequester() }
	var fieldValue by remember {
		mutableStateOf(TextFieldValue(initialName, selection = TextRange(0, initialName.length)))
	}
	// Guards against resolving twice: e.g. Enter commits, then the editor's disposal fires onFocusChanged,
	// which would otherwise commit again.
	var resolved by remember { mutableStateOf(false) }
	var hasFocused by remember { mutableStateOf(false) }

	/** Resolves the edit once, committing the trimmed text or canceling when it is empty. */
	fun commit() {
		if (resolved) {
			return
		}

		resolved = true
		val trimmed = fieldValue.text.trim()

		if (trimmed.isEmpty()) {
			onCancel()
		} else {
			onCommit(trimmed)
		}
	}

	/** Resolves the edit once, as a cancel. */
	fun cancel() {
		if (resolved) {
			return
		}

		resolved = true
		onCancel()
	}

	// Lend cancel to the shell so intercepted Escape routes here; clear on dispose.
	DisposableEffect(Unit) {
		controller.cancel = { cancel() }
		onDispose { controller.cancel = null }
	}
	LaunchedEffect(Unit) {
		focusRequester.requestFocus()
	}

	BasicTextField(
		value = fieldValue,
		onValueChange = { newValue -> fieldValue = newValue },
		singleLine = true,
		textStyle = textStyle,
		cursorBrush = SolidColor(cursorColor),
		keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
		keyboardActions = KeyboardActions(onDone = { commit() }),
		modifier =
			modifier
				.textEntrySurface(controller)
				.focusRequester(focusRequester)
				.onFocusChanged { focusState ->
					// hasFocus (not isFocused): BasicTextField focuses an internal child node.
					if (focusState.hasFocus) {
						hasFocused = true
					} else if (hasFocused) {
						// Clicking away commits, mirroring renaming a file in an explorer.
						commit()
					}
				}
				.onKeyEvent { event ->
					// Hardware Enter confirms (the soft-keyboard Done action is wired above).  Escape is left for
					// the shell to route into cancel(), so it is deliberately not handled here.
					if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
						commit()
						true
					} else {
						false
					}
				},
	)
}