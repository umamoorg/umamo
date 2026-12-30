package org.umamo.ui.kit.field

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.button.IconButton
import org.umamo.ui.kit.textentry.TextEntryControl
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons

/** Standard width of a header search box. */
val SEARCH_FIELD_WIDTH = 160.dp

/** Narrowest width a header search box shrinks to before moving into the overflow dropdown. */
val SEARCH_FIELD_MIN_WIDTH = 72.dp

/** The edge length of the icon controls inside a search box: the clear affordance and a caller's trailing action. */
private val SEARCH_FIELD_ICON_SIZE = 16.dp

/**
 * A filter box built from a [TextField] with a trailing clear button shown while non-empty, plus an optional
 * [trailingAction].
 *
 * [trailingAction] is overlaid outside the text editor (with its width reserved inside the field) so
 * key presses and focus on it are never treated as text entry.
 *
 * @param String    value                   The current query.
 * @param Function  onValueChange           Edit callback; the clear button reports an empty string.
 * @param Modifier  modifier                The layout modifier.
 * @param Dp        width                   The box's width; [SEARCH_FIELD_WIDTH] by default.
 * @param String    placeholder             The dimmed hint shown while the query is empty.
 * @param String    clearContentDescription The clear button's accessible label and hover tooltip.
 * @param Function? trailingAction          Optional icon control drawn after the clear slot, or null for none.
 */
@Composable
fun SearchField(
	value: String,
	onValueChange: (String) -> Unit,
	modifier: Modifier = Modifier,
	width: Dp = SEARCH_FIELD_WIDTH,
	placeholder: String = stringResource(Res.string.search_hint),
	clearContentDescription: String = stringResource(Res.string.search_clear),
	trailingAction: (@Composable () -> Unit)? = null,
) {
	val showsClear = value.isNotEmpty()
	val clear: @Composable () -> Unit = {
		IconButton(
			icon = LocalUmamoIcons.close,
			onClick = { onValueChange("") },
			contentDescription = clearContentDescription,
			size = DpSize(SEARCH_FIELD_ICON_SIZE, SEARCH_FIELD_ICON_SIZE),
			glyphSize = SEARCH_FIELD_ICON_SIZE,
		)
	}

	if (trailingAction == null) {
		TextField(
			value = value,
			onValueChange = onValueChange,
			modifier = modifier.width(width),
			placeholder = placeholder,
			trailing = if (showsClear) clear else null,
		)

		return
	}

	Box(modifier = modifier.width(width), contentAlignment = Alignment.CenterEnd) {
		TextField(
			value = value,
			onValueChange = onValueChange,
			modifier = Modifier.fillMaxWidth(),
			placeholder = placeholder,
			trailing = {
				Row(verticalAlignment = Alignment.CenterVertically) {
					if (showsClear) {
						clear()
					}

					// Reserve space for trailingAction, which the outer Box draws outside the text editor.
					Spacer(modifier = Modifier.size(SEARCH_FIELD_ICON_SIZE))
				}
			},
		)
		Box(modifier = Modifier.padding(end = TEXT_FIELD_HORIZONTAL_PADDING).size(SEARCH_FIELD_ICON_SIZE), contentAlignment = Alignment.Center) {
			TextEntryControl {
				trailingAction()
			}
		}
	}
}