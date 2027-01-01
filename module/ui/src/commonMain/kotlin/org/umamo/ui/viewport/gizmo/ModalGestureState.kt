package org.umamo.ui.viewport.gizmo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.unit.IntSize
import org.umamo.edit.transform.TransformGestureParameters
import org.umamo.runtime.model.DrawableId
import org.umamo.ui.kit.CursorWrapState

/**
 * Per-area modal gesture state shared by gizmo overlays, created once per area.
 *
 * [TCapture] is the overlay's capture type and [TPreview] is its per-drawable preview value.
 */
internal class ModalGestureState<TCapture, TPreview> {
	/** The most recent pointer position in area-local pixels, tracked for the geometry-dependent effects. */
	var lastPointer by mutableStateOf(Offset.Zero)

	/**
	 * Whether the pointer is currently inside the overlay bounds (excluding overlaid chrome).  Drag move events
	 * delivered from outside the bounds leave this false.
	 */
	var pointerInside by mutableStateOf(false)
		private set

	/** The frozen gesture capture, or null when no modal gesture is in flight. */
	var capture by mutableStateOf<TCapture?>(null)

	/**
	 * The live preview the drive last published, holding the new rest shape (or UVs) per drawable, or null before the
	 * first publish.  A drive computes off the UI thread (ModalDriveWorker), so this trails [lastPointer] by
	 * up to one compute; a confirm settles it first.
	 */
	var preview by mutableStateOf<Map<DrawableId, TPreview>?>(null)

	/** The pointer position the gesture started at (the transform's origin), or null when idle. */
	var gestureStart by mutableStateOf<Offset?>(null)

	/** Whether the gesture began with the pointer off the surface and has not seen it arrive yet. */
	private var startsOnArrival = false

	/**
	 * The parameters of the most recently published drive, or null before the first: what the confirm hands
	 * the operation settings strip as the rows the rigger can then edit.  Plain state (no reader observes
	 * it), written as a drive publishes.
	 */
	var lastParameters: TransformGestureParameters? = null

	/**
	 * The current gesture counter, bumped as a gesture begins and as it ends, so a drive result computed for an
	 * earlier gesture, or one that landed after this one ended, is never published (ModalDriveWorker).
	 * Plain state, UI thread only.
	 */
	var epoch: Int = 0
		private set

	/** The area's top-left in absolute screen pixels, for converting a wrap target into screen space; null before first layout. */
	var areaScreenOrigin by mutableStateOf<Offset?>(null)

	/** The gesture's cursor-wrap bookkeeping (the virtual pointer, stale-event guard, actual-landing fold). */
	val cursorWrap = CursorWrapState()

	/** The shared pointer-side driver of the modal gesture (stale discard, drive, wrap, buttons). */
	val modalController = ModalTransformController(cursorWrap)

	/**
	 * Updates [lastPointer] and [pointerInside] from an overlay pointer event.
	 *
	 * @param PointerEvent       event  The pointer event.
	 * @param PointerInputChange change The event's first change.
	 * @param IntSize            size   The overlay's size in pixels.
	 */
	fun trackPointer(event: PointerEvent, change: PointerInputChange, size: IntSize) {
		lastPointer = change.position
		pointerInside = event.type != PointerEventType.Exit && !change.isOutOfBounds(size, Size.Zero)
	}

	/**
	 * Latches a fresh capture by starting a new gesture epoch, recording the capture, setting the gesture origin, clearing
	 * any stale preview, and resets the cursor wrap.
	 *
	 * @param TCapture fresh   The capture frozen at latch.
	 * @param Offset   pointer The pointer position the gesture starts at.
	 */
	fun begin(fresh: TCapture, pointer: Offset) {
		epoch++
		capture = fresh
		gestureStart = pointer
		startsOnArrival = !pointerInside
		preview = null
		lastParameters = null
		cursorWrap.reset()
	}

	/**
	 * Moves the origin to where the pointer arrives on the surface, for a gesture that began with it elsewhere.  Called
	 * with every pointer event of a running gesture; only the first one has an effect.
	 *
	 * @param Offset pointer The event's pointer position.
	 */
	fun startAtArrival(pointer: Offset) {
		if (startsOnArrival) {
			startsOnArrival = false
			gestureStart = pointer
		}
	}

	/**
	 * Tears the gesture down, ending its epoch so no drive in flight publishes after this.  The return is
	 * the resync gate every overlay's teardown repeats, so a bystander teardown (mount, another area
	 * latching) does not stomp a live preview.
	 *
	 * @return Boolean True when a gesture was in flight (the caller resyncs the renderer).
	 */
	fun end(): Boolean {
		val wasActive = capture != null
		epoch++
		capture = null
		preview = null
		gestureStart = null
		startsOnArrival = false
		lastParameters = null
		cursorWrap.reset()

		return wasActive
	}
}