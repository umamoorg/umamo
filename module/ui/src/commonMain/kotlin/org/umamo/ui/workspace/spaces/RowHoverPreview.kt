package org.umamo.ui.workspace.spaces

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.delay
import org.umamo.ui.workspace.rowdrag.RowCoordinatesHolder

/*
 * Shared hover art preview state for list spaces (Outliner and Sources).  Tracks the rested-on row
 * key and the pointer position in window pixels so previews without room beside a row anchor at the
 * pointer.
 */

/** Pause the pointer must rest on a row before its art preview pops, so a sweep down the list does not flicker. */
private const val ROW_HOVER_PREVIEW_DELAY_MILLIS = 10L

/**
 * A pending art preview: which row is hovered, the name shown under its art, and the row's window bounds
 * the preview anchors beside.
 *
 * @property Key    key       The hovered row's identity, which the space resolves back to its art.
 * @property String name      The row's display name (document data, not localized).
 * @property Rect   rowBounds The hovered row's bounds in window pixels.
 */
internal data class RowHoverPreview<Key>(val key: Key, val name: String, val rowBounds: Rect)

/**
 * Tracks a list space's hovered row, its delayed preview row, and the last pointer position.
 *
 * Only the owning row can clear [hovered], so a previous row's late exit cannot dismiss the next row.
 */
@Stable
internal class RowHoverPreviewState<Key> {
	/** The row under the pointer, or null when none reports one. */
	var hovered: RowHoverPreview<Key>? by mutableStateOf(null)
		private set

	/** The row whose preview shows: [hovered] once the pointer has rested on it, or null. */
	var shown: RowHoverPreview<Key>? by mutableStateOf(null)
		internal set

	/**
	 * Where the pointer last was over the space, in window pixels, or null before it has been over it.  The
	 * preview anchors here when there is no room for it beside its row.
	 */
	var pointerInWindow: Offset? by mutableStateOf(null)
		private set

	/**
	 * Reports a row the pointer is over, replacing whichever row was.
	 *
	 * @param RowHoverPreview preview The hovered row.
	 */
	fun report(preview: RowHoverPreview<Key>) {
		hovered = preview
	}

	/**
	 * Withdraws the row [key] reported, when it still owns the preview.
	 *
	 * @param Key key The row leaving.
	 */
	fun clear(key: Key) {
		if (hovered?.key == key) {
			hovered = null
		}
	}

	/**
	 * Records where the pointer is over the space.
	 *
	 * @param Offset windowPosition The pointer, in window pixels.
	 */
	fun reportPointer(windowPosition: Offset) {
		pointerInWindow = windowPosition
	}
}

/**
 * Remembers a [RowHoverPreviewState] whose [RowHoverPreviewState.shown] trails
 * [RowHoverPreviewState.hovered] by [ROW_HOVER_PREVIEW_DELAY_MILLIS].
 *
 * @return RowHoverPreviewState The preview state.
 */
@Composable
internal fun <Key> rememberRowHoverPreviewState(): RowHoverPreviewState<Key> {
	val state = remember { RowHoverPreviewState<Key>() }
	LaunchedEffect(state.hovered) {
		val pending = state.hovered

		if (pending == null) {
			state.shown = null
		} else {
			delay(ROW_HOVER_PREVIEW_DELAY_MILLIS)
			state.shown = pending
		}
	}

	return state
}

/**
 * Reports one row's hover into [state] while hovered and enabled, clearing it on exit, disable, or
 * disposal.
 *
 * @param RowHoverPreviewState state        The space's hover preview state.
 * @param Key                  key          The row's identity.
 * @param String               name         The row's display name, shown under its art.
 * @param Boolean              hovered      Whether the pointer is over the row.
 * @param Boolean              enabled      Whether the row has art to preview.
 * @param RowCoordinatesHolder boundsHolder The row's coordinates, read for its window bounds.
 */
@Composable
internal fun <Key> ReportRowHover(
	state: RowHoverPreviewState<Key>,
	key: Key,
	name: String,
	hovered: Boolean,
	enabled: Boolean,
	boundsHolder: RowCoordinatesHolder,
) {
	LaunchedEffect(hovered, enabled, key) {
		if (hovered && enabled) {
			val bounds = boundsHolder.coordinates?.boundsInWindow() ?: return@LaunchedEffect
			state.report(RowHoverPreview(key, name, bounds))
		} else {
			state.clear(key)
		}
	}
	DisposableEffect(state, key) {
		onDispose { state.clear(key) }
	}
}

/**
 * Observes pointer positions over a list space into [state] on the initial pass without consuming
 * events, so previews with no room beside their row can anchor to the pointer.
 *
 * @param RowHoverPreviewState state   The space's hover preview state.
 * @param Boolean              enabled Whether hover previews are enabled.
 * @return Modifier This modifier with the tracker attached.
 */
@Composable
internal fun Modifier.trackRowHoverPointer(state: RowHoverPreviewState<*>, enabled: Boolean): Modifier {
	// Plain holder, so a layout pass recomposes nothing; read only when an event arrives.
	val surface = remember { RowCoordinatesHolder() }

	if (!enabled) {
		return this
	}

	return this
		.onGloballyPositioned { coordinates -> surface.coordinates = coordinates }
		.pointerInput(state) {
			awaitPointerEventScope {
				while (true) {
					val event = awaitPointerEvent(PointerEventPass.Initial)
					val coordinates = surface.coordinates

					// An exit reports where the pointer left to, which is no longer over the space.
					if (event.type != PointerEventType.Exit && coordinates != null && coordinates.isAttached) {
						state.reportPointer(coordinates.localToWindow(event.changes.first().position))
					}
				}
			}
		}
}