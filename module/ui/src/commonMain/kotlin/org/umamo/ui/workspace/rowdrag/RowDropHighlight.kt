package org.umamo.ui.workspace.rowdrag

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.unit.dp
import org.umamo.ui.theme.UmamoColors

/** Inset keeping the ring's outer edge inside flush neighbor edges. */
private val RING_INSET = 1.dp

/** Ring stroke width. */
private val RING_STROKE = 2.dp

/**
 * Draws the drop-target fill and inset accent ring behind a row while [active].
 *
 * @param Boolean     active Whether this row is the drop target right now.
 * @param Shape       shape  The row's shape, so the fill and the ring follow its corners.
 * @param UmamoColors colors The palette the fill and the ring come from.
 * @return Modifier This modifier with the highlight behind it, or unchanged when inactive.
 */
fun Modifier.rowDropHighlight(active: Boolean, shape: Shape, colors: UmamoColors): Modifier {
	if (!active) {
		return this
	}

	return drawBehind {
		drawOutline(shape.createOutline(size, layoutDirection, this), colors.dropTargetBackground)
		val stroke = RING_STROKE.toPx()
		// The stroke is centered on the inset outline, so its outer edge sits RING_INSET inside the row.
		inset(RING_INSET.toPx() + stroke / 2f) {
			drawOutline(shape.createOutline(size, layoutDirection, this), colors.accent, style = Stroke(width = stroke))
		}
	}
}