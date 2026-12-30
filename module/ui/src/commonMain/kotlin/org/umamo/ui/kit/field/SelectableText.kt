package org.umamo.ui.kit.field

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import org.umamo.ui.kit.menu.TextEditContextMenuArea
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoTypography

/**
 * Selectable, copyable read-only text backed by [BasicTextField] so [TextEditContextMenuArea] can own
 * the selection state and context menu.
 *
 * @param String    text     The text to show.
 * @param Modifier  modifier Layout modifier.
 * @param TextStyle style    The text style; its color defaults to the theme's text color.
 */
@Composable
fun SelectableText(
	text: String,
	modifier: Modifier = Modifier,
	style: TextStyle = LocalUmamoTypography.current.bodyMedium,
) {
	var value by remember(text) { mutableStateOf(TextFieldValue(text)) }
	val resolvedStyle = style.copy(color = style.color.takeOrElse { LocalUmamoColors.current.text })
	// The text never changes here; only the selection does, from a drag, a double-click, or Select All.
	val keepSelection: (TextFieldValue) -> Unit = { edited -> value = value.copy(selection = edited.selection) }
	TextEditContextMenuArea(value = value, onValueChange = keepSelection, modifier = modifier, readOnly = true) { gesture ->
		BasicTextField(
			value = value,
			onValueChange = keepSelection,
			readOnly = true,
			textStyle = resolvedStyle,
			cursorBrush = SolidColor(Color.Transparent),
			modifier = gesture,
		)
	}
}