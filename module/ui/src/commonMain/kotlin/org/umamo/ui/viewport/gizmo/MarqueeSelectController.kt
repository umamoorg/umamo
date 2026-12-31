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
import org.umamo.edit.ProportionalFalloff
import org.umamo.edit.brush.BrushDab
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.unfinishedStep
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.wheelSteps

/**
 * Generic marquee (box and circle) selection controller shared across gizmo overlays.
 *
 * @param BrushSettingsStore brushSettings    The application's brush settings, which hold the circle's size.
 * @param Function           seedStroke       Returns the starting selection for a new stroke.
 * @param Function           paintDabs        Applies some of a circle stroke's dabs, in world space (working, erasing, dabs).
 * @param Function           commitStroke     Commits the completed stroke as one undo step.
 * @param Function           applyBox         Applies a completed box drag (start, end, additive, camera, size).
 * @param Function           clearTool        Exits the armed select tool.
 * @param Function           onStrokeBegin    Runs before a stroke's first dab.
 * @param Function           previewStroke    Publishes live stroke updates and null on end.
 * @param Function           setGestureActive Toggles the session's select-drag flag.
 */
internal class MarqueeSelectController<StrokeSelection>(
	private val brushSettings: BrushSettingsStore,
	private val seedStroke: () -> StrokeSelection,
	private val paintDabs: (StrokeSelection, Boolean, List<BrushDab>) -> StrokeSelection,
	private val commitStroke: (StrokeSelection) -> Unit,
	private val applyBox: (Offset, Offset, Boolean, ViewportCamera, IntSize) -> Unit,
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

	// The path of the in-flight stroke since its last press, or null when no stroke is in flight.
	private var circlePath: BrushStroke? = null

	// How many of the path's dabs are in the stroke already.
	private var dabsPainted: Int = 0

	// Whether the in-flight stroke erases (a middle or Shift+primary drag) rather than adds.
	private var circleErasing: Boolean = false

	/** The box rubber-band's press corner in area-local pixels, or null when no drag is in flight. */
	var boxStart: Offset? by mutableStateOf(null)
		private set

	/** The box rubber-band's current corner, or null when no drag is in flight. */
	var boxCurrent: Offset? by mutableStateOf(null)
		private set

	/** The radius of the circle in screen pixels. */
	val circleSize: Float get() = brushSettings.circleSelectSize

	/** Whether a stroke or a box drag is held. */
	val isDragging: Boolean get() = circleStroke != null || boxStart != null

	/**
	 * Handles one pointer event of the live Circle-select tool, whose stroke commits once on release as
	 * one undo step.  Every event is consumed so the tool owns the pointer, except a wheel turn with Shift held and no
	 * stroke running, which is left for the view to zoom.
	 *
	 * @param PointerEvent       event  The full pointer event (buttons and modifiers).
	 * @param PointerInputChange change The event's first change (position and consumption).
	 * @param ViewportCamera     camera The area camera.
	 * @param IntSize            size   The area size in pixels.
	 */
	fun handleCircleEvent(event: PointerEvent, change: PointerInputChange, camera: ViewportCamera, size: IntSize) {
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
					beginPath(event.keyboardModifiers.isShiftPressed, sampleAt(change.position, camera, size))
				} else if (event.buttons.isTertiaryPressed) {
					beginPath(erasing = true, sampleAt(change.position, camera, size))
				}
			}

			PointerEventType.Move -> {
				circlePath?.let { path -> followPath(path, sampleAt(change.position, camera, size)) }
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
					// Wheel up (negative) grows the circle.
					brushSettings.stepCircleSelectSize(-wheelSteps)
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
	 * The pointer's place and the circle's size in world units, through the camera this event saw.
	 *
	 * @param Offset         position The pointer in area-local pixels.
	 * @param ViewportCamera camera   The area camera.
	 * @param IntSize        size     The area size in pixels.
	 * @return BrushSample The sample.
	 */
	private fun sampleAt(position: Offset, camera: ViewportCamera, size: IntSize): BrushSample {
		val (worldX, worldZ) = screenToWorld(position.x, position.y, camera, size)

		return BrushSample(worldX, worldZ, circleSize / camera.zoom)
	}

	/**
	 * Begins a stroke, or goes on with the one in flight from another place when a second button is pressed.
	 *
	 * @param Boolean     erasing True when the path removes elements.
	 * @param BrushSample press   Where the button went down.
	 */
	private fun beginPath(erasing: Boolean, press: BrushSample) {
		onStrokeBegin()
		val continues = circleStroke != null
		circleErasing = erasing
		dabsPainted = 0
		paintPath(circleStroke ?: seedStroke(), BrushStroke(listOf(press), strength = 1f, ProportionalFalloff.Constant))

		if (!continues) {
			setGestureActive(true)
		}
	}

	/**
	 * Paints the way from the path's last place to [next].
	 *
	 * @param BrushStroke path The path so far.
	 * @param BrushSample next Where the pointer is now.
	 */
	private fun followPath(path: BrushStroke, next: BrushSample) {
		val stroke = circleStroke ?: return
		val last = path.samples.last()
		// A new size counts from where the pointer was when it changed.  Without a sample there, it would come in
		// gradually over the whole move.
		val resized = if (last.radius == next.radius) emptyList() else listOf(last.copy(radius = next.radius))
		paintPath(stroke, path.copy(samples = path.samples + resized + next))
	}

	/**
	 * Paints the part of [path] that [stroke] does not have yet, up to where the pointer is.
	 *
	 * @param StrokeSelection stroke What is painted so far.
	 * @param BrushStroke     path   The path up to the pointer.
	 */
	private fun paintPath(stroke: StrokeSelection, path: BrushStroke) {
		val dabs = path.dabs()
		val painted = paintDabs(stroke, circleErasing, dabs.drop(dabsPainted) + listOfNotNull(path.unfinishedStep(dabs)))
		circlePath = path
		dabsPainted = dabs.size
		circleStroke = painted
		previewStroke(painted)
	}

	/**
	 * Drops any in-flight circle stroke or box drag without committing.  Clears preview state only if this
	 * controller owned an active stroke.
	 */
	fun discard() {
		val hadStroke = circleStroke != null
		circleStroke = null
		circlePath = null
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
		circlePath = null

		if (stroke == null) {
			return
		}

		commitStroke(stroke)
		circleStroke = null
		previewStroke(null)
		setGestureActive(false)
	}
}