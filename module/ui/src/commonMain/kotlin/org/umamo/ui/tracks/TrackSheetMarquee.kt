package org.umamo.ui.tracks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import org.umamo.ui.kit.BoxGestureFlow
import org.umamo.ui.kit.BoxGestureSurface
import org.umamo.ui.theme.LocalUmamoColors
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.drawCrosshairGuides
import org.umamo.ui.theme.drawCursor
import org.umamo.ui.theme.drawRubberBand
import org.umamo.ui.theme.hiddenPointerIcon
import org.umamo.ui.theme.selectionOverlayStyle

/**
 * Armed box-select marquee overlay that reports the enclosed region in window coordinates.
 *
 * Armed via command rather than always-on so unmodified lane drags remain free for key drags and scrubbing.
 *
 * @param Boolean  armed     Whether a marquee is awaiting its drag.
 * @param Function onSelect  Receives the enclosed region and whether the gesture was additive (Shift).
 * @param Function onDismiss Called when the gesture ends, landed or abandoned, so the caller can disarm.
 * @param Modifier modifier  The layout modifier.
 */
@Composable
fun TrackSheetMarqueeOverlay(
	armed: Boolean,
	onSelect: (Rect, Boolean) -> Unit,
	onDismiss: () -> Unit,
	modifier: Modifier = Modifier,
) {
	if (!armed) {
		return
	}

	val style = selectionOverlayStyle(LocalUmamoColors.current)
	val crosshairCursor = LocalUmamoCursors.crosshair
	val latestSelect by rememberUpdatedState(onSelect)
	val latestDismiss by rememberUpdatedState(onDismiss)
	var windowOffset by remember { mutableStateOf(Offset.Zero) }
	// Disarming unmounts the overlay after the flow receives the release and clears any active band.
	val band =
		remember {
			TrackMarqueeBand(
				onLand = { region, additive -> latestSelect(region, additive) },
				onDisarm = { latestDismiss() },
				windowOffset = { windowOffset },
			)
		}
	val flow = remember { BoxGestureFlow(band) }
	// Null until the pointer is first seen, so an arm from the keyboard does not paint guides through the
	// top-left corner before the hand has arrived.
	var hoverPoint by remember { mutableStateOf<Offset?>(null) }
	Canvas(
		modifier =
			modifier
				.fillMaxSize()
				.onGloballyPositioned { coordinates -> windowOffset = coordinates.boundsInWindow().topLeft }
				// Hide the OS cursor so only the drawn crosshair shows, matching the armed viewport gesture.
				.pointerHoverIcon(hiddenPointerIcon(), overrideDescendants = true)
				// Separate Initial-pass observer because the gesture flow only reads pointers while a button is down.
				.pointerInput(Unit) {
					awaitPointerEventScope {
						while (true) {
							val event = awaitPointerEvent(PointerEventPass.Initial)

							if (event.type == PointerEventType.Exit) {
								hoverPoint = null
							} else {
								event.changes.lastOrNull()?.let { change -> hoverPoint = change.position }
							}
						}
					}
				}
				.pointerInput(Unit) {
					awaitPointerEventScope {
						while (true) {
							val event = awaitPointerEvent()
							val change = event.changes.firstOrNull() ?: continue
							// Always armed, as the overlay composes only while it is.
							flow.handleEvent(event, change, armed = true, Unit)
						}
					}
				},
	) {
		val pointer = band.current ?: hoverPoint

		// Hide guides once the rubber band starts drawing.
		if (band.origin == null && pointer != null) {
			drawCrosshairGuides(pointer, size, style)
		}

		drawRubberBand(band.origin, band.current, style)

		if (pointer != null) {
			drawCursor(crosshairCursor, pointer)
		}
	}
}

/**
 * The marquee's side of the box gesture, holding the band's two corners as snapshot state so the draw pass
 * follows the drag, and what a landed box and a disarm mean to the sheet's owner.
 *
 * @param Function onLand       Receives the enclosed region, in window coordinates, and whether Shift added.
 * @param Function onDisarm     Invoked as the gesture ends, landed or abandoned.
 * @param Function windowOffset Reads the overlay's window origin, which the reported region is offset by.
 */
private class TrackMarqueeBand(
	private val onLand: (Rect, Boolean) -> Unit,
	private val onDisarm: () -> Unit,
	private val windowOffset: () -> Offset,
) : BoxGestureSurface<Unit> {
	/** The press corner, or null while no band is in flight. */
	var origin: Offset? by mutableStateOf(null)
		private set

	/** The corner under the pointer, or null while no band is in flight. */
	var current: Offset? by mutableStateOf(null)
		private set

	override fun beginBox(position: Offset) {
		origin = position
		current = position
	}

	override fun dragBox(position: Offset) {
		current = position
	}

	override fun landBox(start: Offset, end: Offset, additive: Boolean, frame: Unit) {
		origin = null
		current = null
		val offset = windowOffset()
		onLand(
			Rect(
				topLeft = Offset(minOf(start.x, end.x), minOf(start.y, end.y)) + offset,
				bottomRight = Offset(maxOf(start.x, end.x), maxOf(start.y, end.y)) + offset,
			),
			additive,
		)
	}

	override fun abandonBox() {
		origin = null
		current = null
	}

	override fun click(event: PointerEvent, change: PointerInputChange) {
		// Unreachable because the overlay composes only while armed, and an armed click only disarms.
	}

	override fun disarm() {
		onDisarm()
	}
}