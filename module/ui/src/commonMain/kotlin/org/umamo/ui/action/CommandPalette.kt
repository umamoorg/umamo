package org.umamo.ui.action

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.umamo.ui.kit.Surface
import org.umamo.ui.kit.Text
import org.umamo.ui.kit.field.TextField
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.search_hint
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoShapes
import org.umamo.ui.theme.LocalUmamoTypography
import org.umamo.ui.theme.drawIcon

/** Row glyph size, matching menus. */
private val PALETTE_ICON_SIZE = 16.dp

/** Gap between a row's glyph slot and its label, matching menus. */
private val PALETTE_ICON_LABEL_GAP = 8.dp

/**
 * Searchable command overlay showing registered [Command]s with their glyph and bound shortcut.
 * Up/Down navigate, Enter invokes, and Escape or an outside click dismisses.
 *
 * @param List     commands  Titled commands to list, in registry order.
 * @param Function onDismiss Called to close the palette without invoking.
 * @param Function onInvoke  Called with the chosen command.
 */
@Composable
fun CommandPalette(commands: List<Command>, onDismiss: () -> Unit, onInvoke: (Command) -> Unit) {
	val colors = LocalUmamoColors.current
	val typography = LocalUmamoTypography.current
	val keymap = LocalKeymap.current

	var query by remember { mutableStateOf("") }
	// Clamped at read because filtering can shrink the list; reset on query change below.
	var selectedIndex by remember { mutableStateOf(0) }
	val searchFocus = remember { FocusRequester() }
	val listState = rememberLazyListState()

	// Resolve string resources here so filtering stays plain Kotlin.
	val labeled =
		commands.map { command ->
			command to (command.titleText() ?: command.id)
		}
	val filtered =
		if (query.isBlank()) {
			labeled
		} else {
			// Ranked match over visible label or dotted id; see CommandSearch.
			rankCommandMatches(labeled, query, labelOf = { entry -> entry.second }, idOf = { entry -> entry.first.id })
		}
	val safeIndex = selectedIndex.coerceIn(0, maxOf(0, filtered.size - 1))

	// Reset the highlight to the top result whenever the query (and thus the filtered list) changes.
	LaunchedEffect(query) {
		selectedIndex = 0
	}
	// Autofocus the search field on open.  The palette is composed fresh each time it opens, so Unit keys
	// the effect to that single open.
	LaunchedEffect(Unit) {
		searchFocus.requestFocus()
	}
	// Keep the highlighted row scrolled into view as Up/Down move it.
	LaunchedEffect(safeIndex) {
		if (filtered.isNotEmpty()) {
			listState.scrollToItem(safeIndex)
		}
	}

	Box(
		// Use pointer tap rather than clickable so Space/Enter typed in the search field cannot trigger dismiss.
		modifier =
			Modifier
				.fillMaxSize()
				.pointerInput(Unit) { detectTapGestures { onDismiss() } },
		contentAlignment = Alignment.TopCenter,
	) {
		Surface(
			modifier =
				Modifier.padding(top = 80.dp).width(480.dp).clickable(enabled = false, onClick = {})
					// Intercept navigation keys before the focused search field receives them.
					.onPreviewKeyEvent { event ->
						if (event.type != KeyEventType.KeyDown) {
							false
						} else {
							when (event.key) {
								Key.DirectionDown -> {
									if (filtered.isNotEmpty()) {
										selectedIndex = (safeIndex + 1) % filtered.size
									}

									true
								}

								Key.DirectionUp -> {
									if (filtered.isNotEmpty()) {
										selectedIndex = (safeIndex - 1 + filtered.size) % filtered.size
									}

									true
								}

								Key.Enter, Key.NumPadEnter -> {
									filtered.getOrNull(safeIndex)?.let { (command, _) -> onInvoke(command) }
									true
								}

								// Also handled here so the palette works standalone if reused outside the shell.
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
			Column(modifier = Modifier.fillMaxWidth()) {
				TextField(
					value = query,
					onValueChange = { newQuery -> query = newQuery },
					modifier = Modifier.fillMaxWidth().focusRequester(searchFocus).padding(8.dp),
					placeholder = stringResource(Res.string.search_hint),
				)
				LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
					itemsIndexed(filtered) { index, entry ->
						val command = entry.first
						val label = entry.second
						val isSelected = index == safeIndex
						Row(
							modifier =
								Modifier.fillMaxWidth()
									.padding(horizontal = 4.dp, vertical = 4.dp)
									.background(
										when {
											isSelected -> colors.selection
											else -> Color.Transparent
										},
										shape = LocalUmamoShapes.current.small,
									)
									.clickable { onInvoke(command) }
									.padding(horizontal = 4.dp, vertical = 4.dp),
							verticalAlignment = Alignment.CenterVertically,
						) {
							val rowColor = if (isSelected) colors.selectionText else colors.text
							// Reserve the glyph slot on every row so labels stay aligned.
							val rowIcon = command.icon
							Canvas(modifier = Modifier.size(PALETTE_ICON_SIZE)) {
								if (rowIcon != null) {
									drawIcon(rowIcon, rowColor)
								}
							}
							Spacer(modifier = Modifier.width(PALETTE_ICON_LABEL_GAP))
							Text(
								text = label,
								style = typography.bodyMedium,
								color = rowColor,
								modifier = Modifier.weight(1f),
							)
							// The command's bound accelerator (canonical chord), dimmed; omitted when unbound.
							keymap.chordFor(command.id)?.let { chord ->
								Text(
									text = formatAccelerator(chord),
									style = typography.bodySmall,
									color = if (isSelected) colors.selectionText else colors.textMuted,
								)
							}
						}
					}
				}
			}
		}
	}
}