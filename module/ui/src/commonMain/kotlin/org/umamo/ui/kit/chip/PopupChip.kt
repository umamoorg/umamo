package org.umamo.ui.kit.chip

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import org.umamo.ui.kit.BelowAnchorPositionProvider
import org.umamo.ui.kit.LocalPopupDismissOwned
import org.umamo.ui.kit.Surface
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.UmamoIcon

/**
 * A [DropdownChip] over a stay-open [Popup] panel dismissed only by an outside click or Escape, so
 * multiple controls can be changed in one visit.  Leave [expanded] null for chip-owned state, or hoist
 * it with [onExpandedChange] when the caller must close the panel programmatically.
 *
 * @param String            contentDescription The accessible label for the chip (the face is icon-only).
 * @param Modifier          modifier           The layout modifier.
 * @param UmamoIcon?        icon               The chip's leading glyph, or null for a chevron-only face.
 * @param Boolean?          expanded           The open state when hoisted; null to let the chip own it.
 * @param Function?         onExpandedChange   Open-state sink, required when [expanded] is hoisted.
 * @param Boolean           enabled            When false, the chip dims and ignores clicks.
 * @param DropdownChipStyle style              The face's role: Header chrome by default, Compact for a list row.
 * @param Color?            iconTint           A status color for the glyph at rest, or null for the chip's own content color.
 * @param ChipToggle?       iconToggle         A toggle splitting the face into the glyph button and the chevron (see [ChipToggle]).
 * @param UmamoIcon?        valueIcon          A glyph beside the chevron showing the panel's current value, or null for none.
 * @param Color?            valueIconTint      A status color for the value glyph at rest, or null for the chip's own content color.
 * @param Dp?               panelMinWidth      The minimum width of the panel's content, or null for no floor (see [PopupPanel]).
 * @param Function          content            The panel's rows.
 */
@Composable
fun PopupChip(
	contentDescription: String,
	modifier: Modifier = Modifier,
	icon: UmamoIcon? = null,
	expanded: Boolean? = null,
	onExpandedChange: ((Boolean) -> Unit)? = null,
	enabled: Boolean = true,
	style: DropdownChipStyle = DropdownChipStyle.Header,
	iconTint: Color? = null,
	iconToggle: ChipToggle? = null,
	valueIcon: UmamoIcon? = null,
	valueIconTint: Color? = null,
	panelMinWidth: Dp? = null,
	content: @Composable ColumnScope.() -> Unit,
) {
	var selfOpen by remember { mutableStateOf(false) }
	val open = expanded ?: selfOpen
	val setOpen: (Boolean) -> Unit = { next ->
		if (onExpandedChange != null) {
			onExpandedChange(next)
		} else {
			selfOpen = next
		}
	}
	DropdownChip(
		expanded = open,
		onExpandRequest = { setOpen(true) },
		contentDescription = contentDescription,
		modifier = modifier,
		icon = icon,
		enabled = enabled,
		style = style,
		iconTint = iconTint,
		iconToggle = iconToggle,
		valueIcon = valueIcon,
		valueIconTint = valueIconTint,
	) {
		PopupPanel(onDismissRequest = { setOpen(false) }, minContentWidth = panelMinWidth, content = content)
	}
}

/**
 * A stay-open [Popup] panel below its anchor, dismissed only by an outside click or Escape.  Provides
 * [LocalPopupDismissOwned] so nested menus and chips yield focus and dismissal to this popup.
 *
 * @param Function onDismissRequest Called on an outside click or Escape.
 * @param Dp?      minContentWidth  The minimum column width, or null to hug the widest row.
 * @param Function content          The panel's rows.
 */
@Composable
fun PopupPanel(onDismissRequest: () -> Unit, minContentWidth: Dp? = null, content: @Composable ColumnScope.() -> Unit) {
	val colors = LocalUmamoColors.current
	// Coerce the intrinsic max width up to the minimum floor when specified.
	val widthModifier =
		if (minContentWidth != null) {
			Modifier.widthIn(min = minContentWidth).width(IntrinsicSize.Max)
		} else {
			Modifier.width(IntrinsicSize.Max)
		}
	Popup(
		popupPositionProvider = BelowAnchorPositionProvider,
		onDismissRequest = onDismissRequest,
		properties = PopupProperties(focusable = true),
	) {
		CompositionLocalProvider(LocalPopupDismissOwned provides true) {
			Surface(color = colors.menuBackground, shape = LocalUmamoShapes.current.medium) {
				Column(modifier = widthModifier.padding(vertical = 4.dp), content = content)
			}
		}
	}
}