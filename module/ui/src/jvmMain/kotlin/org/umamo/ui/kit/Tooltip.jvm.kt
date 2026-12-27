package org.umamo.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/** How long the pointer must dwell over the content before the tooltip appears. */
private const val TOOLTIP_DELAY_MILLIS = 500L

/** The gap between the cursor and a tooltip card left of or above it, where no arrow sits between them. */
private val TOOLTIP_GAP_BEFORE_CURSOR = 4.dp

/** The band along the window's edges the tooltip card stays out of. */
private val TOOLTIP_WINDOW_MARGIN = 4.dp

/**
 * What one tooltip tracks between pointer events: where the pointer rests over its content, whether its card shows,
 * and the wait that will show it.
 *
 * The content and the card sit in different layers, so a pointer crossing from one to the other leaves the first
 * before it reaches the second.  [leaving] holds that moment open: leaving either marks it, turning up over either
 * clears it, and only a mark still standing a frame later hides the card.
 */
private class TooltipDwell {
	/** Where the content is laid out, for telling whether a point over the card is over the content too. */
	var contentCoordinates: LayoutCoordinates? = null

	/** Where the card is laid out, for placing its own pointer events in the window. */
	var cardCoordinates: LayoutCoordinates? = null

	/** The pointer's last position over the content, relative to it: the point the card is placed beside. */
	var cursorPosition by mutableStateOf(Offset.Zero)
		private set

	/** Whether the card shows. */
	var cardShown by mutableStateOf(false)
		private set

	/** Whether the pointer has left the content or the card and has not turned up over either since. */
	var leaving by mutableStateOf(false)

	/** The wait before the card shows, while one runs. */
	private var wait: Job? = null

	/**
	 * Takes the pointer resting over the content: the card is placed beside it, and the wait to show the card starts
	 * unless one runs, the card already shows, or a button is held.
	 *
	 * @param Offset         position   The pointer, relative to the content.
	 * @param Boolean        buttonHeld Whether a pointer button is down, as during a drag across the content.
	 * @param CoroutineScope scope      The composition's scope, which the wait runs in.
	 */
	fun rest(position: Offset, buttonHeld: Boolean, scope: CoroutineScope) {
		leaving = false
		cursorPosition = position

		if (cardShown || buttonHeld || wait?.isActive == true) {
			return
		}

		wait =
			scope.launch {
				delay(TOOLTIP_DELAY_MILLIS.milliseconds)
				cardShown = true
			}
	}

	/**
	 * Takes the pointer over the card.  The card stays while that point is over the content too, which a card that
	 * overlaps its content allows, and goes otherwise: a card the pointer has come to rest on would take the press
	 * meant for the control under it.
	 *
	 * @param Offset position The pointer, relative to the card.
	 */
	fun overCard(position: Offset) {
		val inWindow = cardCoordinates?.takeIf { coordinates -> coordinates.isAttached }?.localToWindow(position)
		val content = contentCoordinates?.takeIf { coordinates -> coordinates.isAttached }?.boundsInWindow()

		if (inWindow != null && content != null && content.contains(inWindow)) {
			leaving = false
		} else {
			hide()
		}
	}

	/** Hides the card, and drops a wait that has not shown it yet. */
	fun hide() {
		wait?.cancel()
		wait = null
		cardShown = false
	}
}

/**
 * The placement of a tooltip card beside the cursor rather than against its content, matching the Blender-style
 * pointer focus, with the card moving to the cursor's other side near a window edge (see
 * [CursorClearPositionProvider]).
 *
 * @param Offset cursorPosition The cursor relative to the tooltip's content, in pixels.
 * @return PopupPositionProvider The provider placing the card clear of that point.
 */
@Composable
private fun rememberCursorClearPlacement(cursorPosition: Offset): PopupPositionProvider {
	val density = LocalDensity.current
	val gapAfterPx = with(density) { POINTER_ARROW_CLEARANCE.roundToPx() }
	val gapBeforePx = with(density) { TOOLTIP_GAP_BEFORE_CURSOR.roundToPx() }
	val windowMarginPx = with(density) { TOOLTIP_WINDOW_MARGIN.roundToPx() }

	return remember(cursorPosition, gapAfterPx, gapBeforePx, windowMarginPx) {
		CursorClearPositionProvider(cursorPosition.round(), gapAfterPx, gapBeforePx, windowMarginPx)
	}
}

/**
 * Desktop tooltip: the label shows beside the cursor, clear of it, once the pointer has rested over the content, and
 * goes when the pointer leaves the content, presses, or comes to rest on the card itself.  A blank label attaches
 * nothing (the content is wrapped only to carry [modifier]), so callers can pass an unconditional description.
 *
 * @param String   text     The tooltip label; blank attaches no tooltip.
 * @param Modifier modifier The layout modifier, applied to the wrapper.
 * @param Function content  The control the tooltip describes.
 */
@Composable
actual fun Tooltip(text: String, modifier: Modifier, content: @Composable () -> Unit) {
	if (text.isBlank()) {
		Box(modifier = modifier) {
			content()
		}

		return
	}

	val scope = rememberCoroutineScope()
	val dwell = remember { TooltipDwell() }
	LaunchedEffect(dwell) {
		snapshotFlow { dwell.leaving }.collectLatest { left ->
			if (left) {
				dwell.hide()
				dwell.leaving = false
			}
		}
	}
	Box(
		modifier =
			modifier
				.onGloballyPositioned { coordinates -> dwell.contentCoordinates = coordinates }
				.pointerInput(dwell) {
					awaitPointerEventScope {
						while (true) {
							val event = awaitPointerEvent()

							when (event.type) {
								PointerEventType.Enter, PointerEventType.Move -> dwell.rest(event.changes.first().position, event.buttons.areAnyPressed, scope)
								PointerEventType.Exit -> dwell.leaving = true
							}
						}
					}
				}
				// A press is the content's: the card goes ahead of it, and the press is left for the content to take.
				.pointerInput(dwell) {
					awaitPointerEventScope {
						while (true) {
							if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) {
								dwell.hide()
							}
						}
					}
				},
	) {
		content()

		if (dwell.cardShown) {
			Popup(popupPositionProvider = rememberCursorClearPlacement(dwell.cursorPosition), onDismissRequest = dwell::hide) {
				Box(
					modifier =
						Modifier
							.onGloballyPositioned { coordinates -> dwell.cardCoordinates = coordinates }
							.pointerInput(dwell) {
								awaitPointerEventScope {
									while (true) {
										val event = awaitPointerEvent()

										when (event.type) {
											PointerEventType.Enter, PointerEventType.Move -> dwell.overCard(event.changes.first().position)
											PointerEventType.Exit -> dwell.leaving = true
											PointerEventType.Press -> dwell.hide()
										}
									}
								}
							},
				) {
					TooltipCard(text)
				}
			}
		}
	}
}