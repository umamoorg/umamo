package org.umamo.ui.viewport.gizmo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.CIRCLE_RADIUS_STEP_PX
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.wheelSteps

/**
 * Generic marquee (box and circle) selection controller shared across gizmo overlays.
 *
 * @param Function seedStroke       Returns the starting selection for a new stroke.
 * @param Function stampStroke      Applies one circle brush stamp (working, erasing, center, radiusPx, camera, size).
 * @param Function commitStroke     Commits the completed stroke as one undo step.
 * @param Function applyBox         Applies a completed box drag (start, end, additive, camera, size).
 * @param Function setCircleRadius  Updates the brush radius.
 * @param Function clearTool        Exits the armed select tool.
 * @param Function onStrokeBegin    Runs before a stroke's first stamp.
 * @param Function previewStroke    Publishes live stroke updates and null on end.
 * @param Function setGestureActive Toggles the session's select-drag flag.
 */
internal class MarqueeSelectController<StrokeSelection>(
	private val seedStroke: () -> StrokeSelection,
	private val stampStroke: (StrokeSelection, Boolean, Offset, Float, ViewportCamera, IntSize) -> StrokeSelection,
	private val commitStroke: (StrokeSelection) -> Unit,
	private val applyBox: (Offset, Offset, Boolean, ViewportCamera, IntSize) -> Unit,
	private val setCircleRadius: (Float) -> Unit,
	private val clearTool: () -> Unit,
	private val onStrokeBegin: () -> Unit = {},
	private val previewStroke: (StrokeSelection?) -> Unit = {},
	private val setGestureActive: (Boolean) -> Unit = {},
) {
	/**
	 * The live Circle-select stroke, seeded at press, painted on move, and committed
	 * once on release (one undo step); null when no stroke is in flight.
	 */
	var circleStroke: StrokeSelection? by mutableStateOf(null)
		private set

	// Whether the in-flight stroke erases (a middle or Shift+primary drag) rather than adds.
	private var circleErasing: Boolean = false

	/** The box rubber-band's press corner in area-local pixels, or null when no drag is in flight. */
	var boxStart: Offset? by mutableStateOf(null)
		private set

	/** The box rubber-band's current corner, or null when no drag is in flight. */
	var boxCurrent: Offset? by mutableStateOf(null)
		private set

	/** Whether a stroke or a box drag is held. */
	val isDragging: Boolean get() = circleStroke != null || boxStart != null

	/**
	 * Handles one pointer event of the live Circle-select tool, whose stroke commits once on release as
	 * one undo step.  Every event is consumed so the tool owns the pointer, except a wheel turn with Shift held and no
	 * stroke running, which is left for the view to zoom.
	 *
	 * @param PointerEvent       event    The full pointer event (buttons and modifiers).
	 * @param PointerInputChange change   The event's first change (position and consumption).
	 * @param Float              radiusPx The live brush radius in screen pixels.
	 * @param ViewportCamera     camera   The area camera.
	 * @param IntSize            size     The area size in pixels.
	 */
	fun handleCircleEvent(event: PointerEvent, change: PointerInputChange, radiusPx: Float, camera: ViewportCamera, size: IntSize) {
		if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isShiftPressed && circleStroke == null) {
			return
		}

		when (event.type) {
			PointerEventType.Press -> {
				if (event.buttons.isSecondaryPressed) {
					// Right-click leaves the tool; a held stroke keeps what it painted (Blender
					// parity), so commit it here before clearing rather than dropping it.
					endStroke()
					clearTool()
				} else if (event.buttons.isPrimaryPressed) {
					beginStamp(event.keyboardModifiers.isShiftPressed, change.position, radiusPx, camera, size)
				} else if (event.buttons.isTertiaryPressed) {
					beginStamp(erasing = true, change.position, radiusPx, camera, size)
				}
			}

			PointerEventType.Move -> {
				val stroke = circleStroke

				if (stroke != null) {
					val painted = stampStroke(stroke, circleErasing, change.position, radiusPx, camera, size)
					circleStroke = painted
					previewStroke(painted)
				}
			}

			PointerEventType.Release -> {
				// A consumed release is Compose's synthetic one as the pointer input is torn down, so the
				// stroke drops uncommitted.
				if (change.isConsumed) {
					discard()
				} else {
					endStroke()
				}
			}

			PointerEventType.Scroll -> {
				val wheelSteps = event.wheelSteps(change)

				if (wheelSteps != 0f) {
					// Wheel up (negative) grows the brush; the session clamps the radius.
					setCircleRadius(radiusPx - wheelSteps * CIRCLE_RADIUS_STEP_PX)
				}
			}

			else -> {}
		}

		change.consume()
	}

	/**
	 * Starts a box drag at [position] (both corners collapse onto the press point).
	 *
	 * @param Offset position The press position in area-local pixels.
	 */
	fun beginBox(position: Offset) {
		boxStart = position
		boxCurrent = position
	}

	/**
	 * Advances an in-flight box drag to [position].
	 *
	 * @param Offset position The current pointer position in area-local pixels.
	 * @return Boolean True when a drag was in flight (the caller consumes the event).
	 */
	fun dragBox(position: Offset): Boolean {
		if (boxStart == null) {
			return false
		}

		boxCurrent = position

		return true
	}

	/**
	 * Lands a box drag that passed the click threshold: the band clears and the box applies through the
	 * callback.  The threshold and the press corner are the flow's (kit's BoxGestureFlow); this
	 * controller's corners are only the drawn band.
	 *
	 * @param Offset         start    The press corner in area-local pixels.
	 * @param Offset         end      The release corner in area-local pixels.
	 * @param Boolean        additive True to add to the current selection (Shift held).
	 * @param ViewportCamera camera   The area camera.
	 * @param IntSize        size     The area size in pixels.
	 */
	fun landBox(start: Offset, end: Offset, additive: Boolean, camera: ViewportCamera, size: IntSize) {
		boxStart = null
		boxCurrent = null
		applyBox(start, end, additive, camera, size)
	}

	/**
	 * Resolves any in-flight gesture on an exit (Escape, right-click, a tool switch, or leaving the
	 * mode), Blender-style: a circle stroke keeps what it painted and commits, while a box rubber-band
	 * is abandoned with no selection change.
	 */
	fun cancel() {
		endStroke()
		boxStart = null
		boxCurrent = null
	}

	/**
	 * Begins (or continues) a stroke with one stamp.
	 *
	 * @param Boolean        erasing  True when this stroke removes elements.
	 * @param Offset         center   The brush center in area-local pixels.
	 * @param Float          radiusPx The brush radius in screen pixels.
	 * @param ViewportCamera camera   The area camera.
	 * @param IntSize        size     The area size in pixels.
	 */
	private fun beginStamp(erasing: Boolean, center: Offset, radiusPx: Float, camera: ViewportCamera, size: IntSize) {
		onStrokeBegin()
		circleErasing = erasing
		val live = circleStroke
		val painted = stampStroke(live ?: seedStroke(), erasing, center, radiusPx, camera, size)
		circleStroke = painted
		previewStroke(painted)

		if (live == null) {
			setGestureActive(true)
		}
	}

	/**
	 * Drops any in-flight circle stroke or box drag without committing.  Clears preview state only if this
	 * controller owned an active stroke.
	 */
	fun discard() {
		val hadStroke = circleStroke != null
		circleStroke = null
		circleErasing = false
		boxStart = null
		boxCurrent = null

		if (hadStroke) {
			previewStroke(null)
			setGestureActive(false)
		}
	}

	/**
	 * Ends the active circle stroke, committing its selection and clearing preview state.
	 */
	private fun endStroke() {
		val stroke = circleStroke
		circleErasing = false

		if (stroke == null) {
			return
		}

		commitStroke(stroke)
		circleStroke = null
		previewStroke(null)
		setGestureActive(false)
	}
}