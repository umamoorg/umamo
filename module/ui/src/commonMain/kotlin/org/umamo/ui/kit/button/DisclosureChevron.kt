package org.umamo.ui.kit.button

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.resources.*
import org.umamo.ui.theme.LocalUmamoIcons

/**
 * Shared expand/collapse chevron showing a down glyph when open and a right glyph when closed.  Defaults its
 * accessible name to the click action (Expand/Collapse) and leaves the hover tooltip blank since
 * disclosure rows usually carry an adjacent label; pass [hoverLabel] for icon-only chevrons.
 *
 * @param Boolean  expanded           Whether the section is open (down glyph) or closed (right glyph).
 * @param Color    tint               The glyph color, resolved by the caller against its own row state.
 * @param Modifier modifier           Applied to the glyph's box, so a caller's toggle gesture covers it.
 * @param Dp       glyphSize          The drawn chevron size; the hit box matches it.
 * @param String   contentDescription The accessible name, defaulting to the action the chevron performs.
 * @param String   hoverLabel         The tooltip text; blank (the default) attaches none.
 */
@Composable
fun DisclosureChevron(
	expanded: Boolean,
	tint: Color,
	modifier: Modifier = Modifier,
	glyphSize: Dp = 12.dp,
	contentDescription: String =
		stringResource(if (expanded) Res.string.common_collapse else Res.string.common_expand),
	hoverLabel: String = "",
) {
	val icons = LocalUmamoIcons
	IconSlot(
		icon = if (expanded) icons.chevronDown else icons.chevronRight,
		contentDescription = contentDescription,
		tint = tint,
		modifier = modifier,
		slotSize = DpSize(glyphSize, glyphSize),
		glyphSize = glyphSize,
		hoverLabel = hoverLabel,
	)
}