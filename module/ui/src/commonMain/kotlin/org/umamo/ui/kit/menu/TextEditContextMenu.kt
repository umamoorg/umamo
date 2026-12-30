package org.umamo.ui.kit.menu

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.AtPointPositionProvider
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.text_menu_copy
import org.umamo.ui.resources.text_menu_cut
import org.umamo.ui.resources.text_menu_paste
import org.umamo.ui.resources.text_menu_select_all

/*
 * The context menu for the kit's text fields.
 *
 * Compose's own text fields carry a built-in Cut / Copy / Paste / Select All menu, and because that menu is
 * installed on the innermost node it would win the right-click outright, leaving a Properties row's Insert /
 * Remove Keyframe menu and a panel header's area menu unreachable over any field.  Rather than suppress
 * the built-in menu and lose the clipboard entries, this replaces it with ONE menu drawn in the kit's own
 * chrome: whatever the enclosing ContextMenuArea offers, a rule, then the four clipboard actions (Copy and
 * Select All alone over read-only text).
 *
 * The clipboard actions are re-implemented here rather than delegated back to the built-in menu, which is
 * why the fields that use this hold a TextFieldValue rather than a String - Cut, Copy and Select All are all
 * statements about a selection range, and the String-shaped BasicTextField overload does not expose one.
 */

/**
 * Wraps a text field so a context-menu request opens the kit menu (enclosing area items followed by
 * clipboard actions) instead of Compose's built-in menu.
 *
 * Pass the gesture modifier provided to [content] ahead of the field's own modifiers so focus
 * requesters and layout stay on the field itself.
 *
 * @param TextFieldValue value         The field's current text and selection.
 * @param Function       onValueChange Applies a clipboard action's result back to the field.
 * @param Modifier       modifier      Layout for the wrapping box, where the field itself cannot carry it.
 * @param Boolean        readOnly      When true, offers Copy and Select All only.
 * @param Function       content       The text field, given the modifier that opens the menu.
 */
@Composable
internal fun TextEditContextMenuArea(
	value: TextFieldValue,
	onValueChange: (TextFieldValue) -> Unit,
	modifier: Modifier = Modifier,
	readOnly: Boolean = false,
	content: @Composable (Modifier) -> Unit,
) {
	var open by remember { mutableStateOf(false) }
	var anchorOffset by remember { mutableStateOf(IntOffset.Zero) }
	val gesture =
		Modifier.textEditContextMenuGesture { localOffset ->
			anchorOffset = localOffset
			open = true
		}
	Box(modifier = modifier) {
		// Prevent nested areas from duplicating the ambient items already prepended to this menu.
		CompositionLocalProvider(LocalContextMenuItems provides { emptyList() }) {
			content(gesture)
		}

		if (open) {
			// Build only while open to avoid reading the system clipboard on every recomposition.
			val surroundingItems = LocalContextMenuItems.current()
			val clipboardItems = textEditMenuItems(value, onValueChange, readOnly)
			Menu(
				items =
					if (surroundingItems.isEmpty()) {
						clipboardItems
					} else {
						surroundingItems + MenuItem.Separator + clipboardItems
					},
				onDismissRequest = { open = false },
				positionProvider = AtPointPositionProvider(anchorOffset),
				focusable = true,
			)
		}
	}
}

/**
 * Builds the clipboard entries, disabling inapplicable actions so positions stay stable.  Read-only
 * fields include Copy and Select All only.
 *
 * @param TextFieldValue value         The field's current text and selection.
 * @param Function       onValueChange Applies the result back to the field.
 * @param Boolean        readOnly      Whether the text can only be selected and copied.
 * @return List<MenuItem> The clipboard entries.
 */
@Composable
private fun textEditMenuItems(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, readOnly: Boolean): List<MenuItem> {
	@Suppress("DEPRECATION")
	val clipboard = LocalClipboardManager.current
	val hasSelection = !value.selection.collapsed
	val copy =
		MenuItem.Action(
			label = stringResource(Res.string.text_menu_copy),
			onSelect = { clipboard.setText(AnnotatedString(value.selectedText())) },
			enabled = hasSelection,
		)
	val selectAll =
		MenuItem.Action(
			label = stringResource(Res.string.text_menu_select_all),
			onSelect = { onValueChange(value.copy(selection = TextRange(0, value.text.length))) },
			enabled = value.text.isNotEmpty(),
		)

	if (readOnly) {
		return listOf(copy, selectAll)
	}

	// One clipboard read for both the Paste entry's enablement and its action; the caller only builds this
	// while the menu is opening, so the cross-process query happens once per right-click.
	val hasClipboardText = clipboard.hasText()
	val cut =
		MenuItem.Action(
			label = stringResource(Res.string.text_menu_cut),
			onSelect = {
				clipboard.setText(AnnotatedString(value.selectedText()))
				onValueChange(value.withSelectionReplaced(""))
			},
			enabled = hasSelection,
		)
	val paste =
		MenuItem.Action(
			label = stringResource(Res.string.text_menu_paste),
			onSelect = { onValueChange(value.withSelectionReplaced(clipboard.getText()?.text.orEmpty())) },
			enabled = hasClipboardText,
		)

	return listOf(cut, copy, paste, selectAll)
}

/**
 * The text covered by this value's selection, or "" when the selection is a bare caret.
 *
 * @return String The selected text.
 */
internal fun TextFieldValue.selectedText(): String = text.substring(selection.min, selection.max)

/**
 * This value with its selection replaced by [replacement], the caret left after the inserted text.
 *
 * @param String replacement The text to put in the selection's place.
 * @return TextFieldValue The edited value.
 */
internal fun TextFieldValue.withSelectionReplaced(replacement: String): TextFieldValue {
	val edited = text.replaceRange(selection.min, selection.max, replacement)
	val caret = selection.min + replacement.length

	return copy(text = edited, selection = TextRange(caret))
}