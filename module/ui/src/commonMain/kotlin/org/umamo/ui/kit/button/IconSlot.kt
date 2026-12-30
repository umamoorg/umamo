package org.umamo.ui.kit.button

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.Tooltip
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.theme.drawIcon

/**
 * A themed glyph centered in a fixed-size box with an accessible name and optional hover tooltip.
 *
 * Used in slots whose caller owns the press gesture and must avoid taking keyboard focus (for example,
 * tree-row toggles and disclosure chevrons).
 *
 * @param UmamoIcon icon               The glyph to draw.
 * @param String    contentDescription The accessible name (the face is only a glyph).
 * @param Color     tint               The glyph color, resolved by the caller against its own row state.
 * @param Modifier  modifier           Applied to the sized face, so the caller's gesture covers the whole slot.
 * @param DpSize    slotSize           The hit box; set it equal to [glyphSize] for a bare inline glyph.
 * @param Dp        glyphSize          The drawn glyph size inside the box.
 * @param String    hoverLabel         The tooltip text, defaulting to [contentDescription].  Pass "" when
 *                                     adjacent visible text already labels the slot.
 */
@Composable
fun IconSlot(
	icon: UmamoIcon,
	contentDescription: String,
	tint: Color,
	modifier: Modifier = Modifier,
	slotSize: DpSize = DpSize(20.dp, 20.dp),
	glyphSize: Dp = 16.dp,
	hoverLabel: String = contentDescription,
) {
	// Apply the caller's modifier to the face box so its gesture covers the exact hit box.
	Tooltip(text = hoverLabel) {
		Box(
			modifier =
				Modifier
					.size(slotSize)
					.then(modifier)
					.semantics { this.contentDescription = contentDescription },
			contentAlignment = Alignment.Center,
		) {
			Canvas(modifier = Modifier.size(glyphSize)) {
				drawIcon(icon, tint)
			}
		}
	}
}