package org.umamo.ui.kit.menu

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import org.umamo.ui.kit.AtPointPositionProvider
import kotlin.math.roundToInt

/**
 * Provides the innermost enclosing [ContextMenuArea]'s item builder to nested controls (such as text
 * fields) that build their own combined menu.  Returns an empty list outside any area.
 */
internal val LocalContextMenuItems = compositionLocalOf<() -> List<MenuItem>> { { emptyList() } }

/**
 * Wraps [content] so a context-menu request (right-click on desktop, long press on touch) opens [items]
 * at the pointer.  While [suppressed] is true, requests are swallowed without opening a menu.
 *
 * @param List     items      The menu entries (built in composition so labels can be localized).
 * @param Modifier modifier   The layout modifier for the wrapping box.
 * @param Boolean  suppressed Whether a request is swallowed without opening the menu.
 * @param Function content    The content the context menu is attached to.
 */
@Composable
fun ContextMenuArea(
	items: List<MenuItem>,
	modifier: Modifier = Modifier,
	suppressed: Boolean = false,
	content: @Composable () -> Unit,
) {
	ContextMenuArea(itemsOnOpen = { items }, modifier = modifier, suppressed = suppressed, content = content)
}

/**
 * Variant of [ContextMenuArea] that evaluates [itemsOnOpen] each time the menu opens, for callers that
 * do not recompose when the state read by their entries changes.  Resolve localized strings beforehand.
 *
 * @param Function itemsOnOpen  Builds the menu entries when the menu opens (also used by nested text menus).
 * @param Modifier modifier     The layout modifier for the wrapping box.
 * @param Boolean  suppressed   Whether a request is swallowed without opening the menu.
 * @param Function onOpenChange Called with true as the menu opens and false as it closes.
 * @param Function content      The content the context menu is attached to.
 */
@Composable
fun ContextMenuArea(
	itemsOnOpen: () -> List<MenuItem>,
	modifier: Modifier = Modifier,
	suppressed: Boolean = false,
	onOpenChange: (open: Boolean) -> Unit = {},
	content: @Composable () -> Unit,
) {
	var open by remember { mutableStateOf(false) }
	var anchorOffset by remember { mutableStateOf(IntOffset.Zero) }
	// Read through updated state: the gesture detector keeps the handler it started with.
	val swallowRequests by rememberUpdatedState(suppressed)
	val currentOnOpenChange by rememberUpdatedState(onOpenChange)
	Box(
		modifier =
			modifier.contextMenuGesture { localOffset ->
				if (!swallowRequests) {
					anchorOffset = localOffset
					open = true
					currentOnOpenChange(true)
				}
			},
	) {
		CompositionLocalProvider(LocalContextMenuItems provides itemsOnOpen) {
			content()
		}

		if (open) {
			// The branch leaves the composition when the menu closes, so each opening builds the entries afresh.
			val items = remember { itemsOnOpen() }
			Menu(
				items = items,
				onDismissRequest = {
					open = false
					currentOnOpenChange(false)
				},
				positionProvider = AtPointPositionProvider(anchorOffset),
				focusable = true,
			)
		}
	}
}

/**
 * Reports a context-menu request with the pointer position in the modified element's local space.  The
 * trigger is platform-specific - a secondary (right) click on desktop, a long press on a touch screen -
 * because pointer-button state is a desktop-only (skiko) detail, so the detector is provided per platform.
 *
 * @param Function onContextMenu Called with the request point in local coordinates.
 * @return Modifier The modifier with the platform's gesture detector attached.
 */
internal expect fun Modifier.contextMenuGesture(onContextMenu: (IntOffset) -> Unit): Modifier

/**
 * Platform-specific [contextMenuGesture] variant for text fields.  Runs in an earlier pointer pass so
 * it intercepts the request before the text-field primitive's built-in menu consumes it.
 *
 * @param Function onContextMenu Called with the request point in local coordinates.
 * @return Modifier The modifier with the detector attached.
 */
internal expect fun Modifier.textEditContextMenuGesture(onContextMenu: (IntOffset) -> Unit): Modifier

/**
 * Rounds a pointer [Offset] to the integer pixel offset the popup position providers work in.
 *
 * @return IntOffset The rounded offset.
 */
internal fun Offset.toIntOffset(): IntOffset = IntOffset(x.roundToInt(), y.roundToInt())