package org.umamo.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography

/** Maximum tooltip width before text wraps. */
private val TOOLTIP_MAX_WIDTH = 280.dp

/**
 * Wraps [content] with a hover tooltip showing [text], revealed after a short mouse dwell; touch platforms
 * have no hover and render the content unchanged.  The caller's layout [modifier] rides on the wrapper
 * (the outermost node) so alignment and weight still resolve against the parent.
 *
 * The label is meant to double as the control's accessible description, so the on-screen hint and the
 * accessible name stay in lockstep.
 *
 * @param String   text     The tooltip label; blank attaches no tooltip.
 * @param Modifier modifier The layout modifier, applied to the wrapper.
 * @param Function content  The control the tooltip describes.
 */
@Composable
expect fun Tooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit)

/**
 * The tooltip's floating card, shared by [Tooltip] and other transient labels.
 *
 * @param String   text     The tooltip label.
 * @param Modifier modifier The layout modifier, applied to the card.
 */
@Composable
internal fun TooltipCard(text: String, modifier: Modifier = Modifier) {
	val colors = LocalUmamoColors.current
	Surface(
		modifier = modifier,
		color = colors.menuBackground,
		shape = LocalUmamoShapes.current.small,
		border = BorderStroke(1.dp, colors.panelBorder),
		shadowElevation = 4.dp,
	) {
		Text(
			text = text,
			style = LocalUmamoTypography.current.labelMedium,
			color = colors.text,
			modifier = Modifier.widthIn(max = TOOLTIP_MAX_WIDTH).padding(horizontal = 8.dp, vertical = 4.dp),
		)
	}
}