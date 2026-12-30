package org.umamo.ui.tracks

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.umamo.ui.kit.dragResizes
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.umamoPointerIcon

/** The draggable width of the column separator; wider than the hairline it draws so it is easy to grab. */
private val SEPARATOR_GRAB_WIDTH: Dp = 5.dp

/**
 * Full-height background splitting the label column and track region behind scrolled rows.
 *
 * @param Dp       labelColumnWidth The label column's current width, so the split lines up with the rows.
 * @param Modifier modifier         The layout modifier.
 */
@Composable
fun TrackSheetBackdrop(labelColumnWidth: Dp, modifier: Modifier = Modifier) {
	val colors = LocalUmamoColors.current
	Row(modifier = modifier.fillMaxSize()) {
		Box(modifier = Modifier.width(labelColumnWidth).fillMaxHeight().background(colors.panelBackground))
		Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(colors.divider))
		Box(modifier = Modifier.weight(1f).fillMaxHeight().background(colors.trackRegionBackground))
	}
}

/**
 * Full-height draggable column separator overlaid in front of a scrolling sheet.
 *
 * @param Dp       labelColumnWidth         The current width, which the drag is applied to.
 * @param Function onLabelColumnWidthChange Receives the new width, clamped to the sheet's bounds.
 * @param Modifier modifier                 The layout modifier.
 * @param Function onDraggingChange         Reports whether a resize is in flight, so the caller can hold the cursor.
 */
@Composable
fun TrackSheetSeparatorOverlay(
	labelColumnWidth: Dp,
	onLabelColumnWidthChange: (Dp) -> Unit,
	modifier: Modifier = Modifier,
	onDraggingChange: (Boolean) -> Unit = {},
) {
	Row(modifier = modifier.fillMaxSize()) {
		// A transparent spacer positions the grab band; it must not intercept anything, so the band is
		// offset back by half its width to straddle the hairline the rows draw.
		Spacer(modifier = Modifier.width(labelColumnWidth + 1.dp - SEPARATOR_GRAB_WIDTH / 2))
		Box(
			modifier =
				Modifier
					.width(SEPARATOR_GRAB_WIDTH)
					.fillMaxHeight()
					.dragResizes(
						size = { labelColumnWidth },
						min = TRACK_LABEL_COLUMN_MIN_WIDTH,
						max = TRACK_LABEL_COLUMN_MAX_WIDTH,
						orientation = Orientation.Horizontal,
						hoverIcon = umamoPointerIcon(LocalUmamoCursors.ewScroll),
						onResize = onLabelColumnWidthChange,
						onDraggingChange = onDraggingChange,
					),
		)
	}
}