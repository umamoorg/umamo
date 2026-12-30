package org.umamo.ui.viewport

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import org.umamo.edit.SelectionTarget
import org.umamo.ui.kit.AtPointPositionProvider
import org.umamo.ui.kit.DefaultThumbnailSize
import org.umamo.ui.kit.Surface
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.ThumbnailSlot
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.UmamoIcon
import org.umamo.ui.theme.drawIcon

/**
 * One row of the overlap picker: a selectable target, label, and optional thumbnail or deformer icon.
 *
 * @property SelectionTarget target    The target to select.
 * @property String          label     The display label.
 * @property ImageBitmap?    thumbnail Layer-art thumbnail, or null.
 * @property UmamoIcon?      icon      Fallback icon when there is no thumbnail, or null.
 */
data class OverlapEntry(
	val target: SelectionTarget,
	val label: String,
	val thumbnail: ImageBitmap? = null,
	val icon: UmamoIcon? = null,
)

/**
 * Popup listing stacked art meshes and deformers under the cursor with a single keyboard/pointer highlight.
 *
 * @param IntOffset anchor       Cursor position local to the popup's parent layout node.
 * @param List      entries      Candidates in stack order.
 * @param Int       defaultIndex Initially highlighted row index.
 * @param Function  onPick       Called with the chosen target.
 * @param Function  onDismiss    Called when dismissed without choosing.
 */
@Composable
fun OverlapPickerPopup(
	anchor: IntOffset,
	entries: List<OverlapEntry>,
	defaultIndex: Int,
	onPick: (SelectionTarget) -> Unit,
	onDismiss: () -> Unit,
) {
	if (entries.isEmpty()) {
		return
	}

	val colors = LocalUmamoColors.current
	val typography = LocalUmamoTypography.current
	var highlighted by remember(entries) { mutableStateOf(defaultIndex.coerceIn(0, entries.size - 1)) }
	val focusRequester = remember { FocusRequester() }
	// Grab focus on open so navigation keys reach onPreviewKeyEvent (no text field holds focus).
	LaunchedEffect(Unit) {
		focusRequester.requestFocus()
	}
	Popup(
		popupPositionProvider = AtPointPositionProvider(anchor),
		onDismissRequest = onDismiss,
		properties = PopupProperties(focusable = true),
	) {
		Surface(
			modifier =
				Modifier
					.focusRequester(focusRequester)
					.focusable()
					.onPreviewKeyEvent { event ->
						if (event.type != KeyEventType.KeyDown) {
							false
						} else {
							when (event.key) {
								Key.DirectionDown -> {
									highlighted = (highlighted + 1) % entries.size
									true
								}

								Key.DirectionUp -> {
									highlighted = (highlighted - 1 + entries.size) % entries.size
									true
								}

								Key.Enter, Key.NumPadEnter -> {
									onPick(entries[highlighted].target)
									true
								}

								Key.Escape -> {
									onDismiss()
									true
								}

								else -> {
									false
								}
							}
						}
					},
			color = colors.menuBackground,
			shape = LocalUmamoShapes.current.medium,
			border = BorderStroke(1.dp, colors.panelBorder),
			shadowElevation = 8.dp,
		) {
			Column(modifier = Modifier.width(IntrinsicSize.Max)) {
				entries.forEachIndexed { index, entry ->
					val isHighlighted = index == highlighted
					Row(
						modifier =
							Modifier
								.fillMaxWidth()
								.padding(horizontal = 4.dp, vertical = 4.dp)
								.background(
									if (isHighlighted) colors.selection else Color.Transparent,
									shape = LocalUmamoShapes.current.small,
								)
								.pointerInput(index) {
									awaitPointerEventScope {
										while (true) {
											val event = awaitPointerEvent()

											// Move only, not Enter: a synthesized hover on open would override defaultIndex.
											if (event.type == PointerEventType.Move) {
												highlighted = index
											}
										}
									}
								}
								.clickable { onPick(entry.target) }
								.padding(horizontal = 12.dp, vertical = 8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						// Show deformer icon when no thumbnail exists; otherwise keep ThumbnailSlot for alignment.
						val icon = entry.icon

						if (entry.thumbnail == null && icon != null) {
							Box(modifier = Modifier.size(DefaultThumbnailSize), contentAlignment = Alignment.Center) {
								Canvas(modifier = Modifier.size(20.dp)) {
									drawIcon(icon, colors.outlinerDeformTint)
								}
							}
						} else {
							ThumbnailSlot(thumbnail = entry.thumbnail)
						}

						Spacer(modifier = Modifier.width(8.dp))
						Text(
							text = entry.label,
							style = typography.bodyMedium,
							color = if (isHighlighted) colors.selectionText else colors.text,
							modifier = Modifier.weight(1f),
						)
					}
				}
			}
		}
	}
}