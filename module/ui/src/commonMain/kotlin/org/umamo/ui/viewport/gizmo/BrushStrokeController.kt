package org.umamo.ui.viewport.gizmo

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.BrushKind
import org.umamo.edit.EditorSession
import org.umamo.edit.brush.BrushPass
import org.umamo.edit.brush.BrushSample
import org.umamo.edit.brush.BrushStroke
import org.umamo.edit.brush.adjusted
import org.umamo.edit.brush.strokeRows
import org.umamo.edit.editKind
import org.umamo.edit.worksInPlace
import org.umamo.render.ViewportCamera
import org.umamo.ui.viewport.BrushSettingsStore
import org.umamo.ui.viewport.ViewportSettings
import org.umamo.ui.viewport.wheelSteps
import kotlin.time.Duration.Companion.milliseconds

/** How often a stroke held still lays down another dab, in milliseconds. */
private const val HELD_DAB_INTERVAL_MILLIS = 50L

/**
 * Manages armed brush strokes for one area over what its [target] edits, previewing them through [drive] and committing
 * each stroke as a single adjustable undo step on release.
 *
 * One instance per area, created with `remember(areaId)`, because the pointer loop captures it for its lifetime.
 * [BrushStrokeEffects] runs what it needs beside the pointer loop.
 *
 * @param String             areaId        The area the overlay covers.
 * @param EditorSession      session       The session owning the model, selection, and armed brush.
 * @param BrushSettingsStore brushSettings The application's brush settings.
 * @param BrushTarget        target        What a stroke in this area edits.
 */
internal class BrushStrokeController<TShare : Any, TResult : Any>(
	private val areaId: String,
	private val session: EditorSession,
	private val brushSettings: BrushSettingsStore,
	private val target: BrushTarget<TShare, TResult>,
) {
	private val gesture = ModalGestureState<BrushGesture<TShare, TResult>, Nothing>()

	// Last published result, committed on release.
	private var published: BrushStrokeResult<TResult>? = null

	/** Background worker that computes strokes off the UI thread, driven by `ModalDriveEffect`. */
	val drive =
		ModalDriveWorker<BrushStrokeRequest<TShare, TResult>, BrushStrokeResult<TResult>>(
			gesture = gesture,
			computeSequential = { request -> computeBrushStroke(request) },
			computeOffThread = { request -> computeBrushStrokeParallel(request) },
			publish = { request, result ->
				published = result
				gesture.capture?.advanceTo(result)
				target.show(request.baseModel, result.landed)
			},
		)

	/** Whether a brush stroke is currently active. */
	val isRunning: Boolean get() = gesture.capture != null

	/**
	 * Handles a pointer event while [brush] is armed in this area.
	 *
	 * @param BrushKind          brush  The armed brush.
	 * @param PointerEvent       event  The full pointer event (buttons and modifiers).
	 * @param PointerInputChange change The event's first change (position and consumption).
	 * @param ViewportCamera     camera The area camera.
	 * @param IntSize            size   The area size in pixels.
	 * @return Boolean True if the brush consumed the event; false for middle-drag, Shift+Wheel, and right-click when idle.
	 */
	fun handleEvent(brush: BrushKind, event: PointerEvent, change: PointerInputChange, camera: ViewportCamera, size: IntSize): Boolean {
		val stroke = gesture.capture

		when (event.type) {
			PointerEventType.Press -> {
				if (stroke == null) {
					// Defer right- or middle-button presses so navigation and context actions work while idle.
					if (!event.buttons.isPrimaryPressed || event.buttons.isSecondaryPressed || event.buttons.isTertiaryPressed) {
						return false
					}

					begin(brush, change.position, camera, size, isInverted = event.keyboardModifiers.holdsPrimary())
				} else if (event.buttons.isSecondaryPressed) {
					cancel()
				}
			}

			PointerEventType.Move -> {
				if (stroke == null) {
					return false
				}

				follow(stroke, sampleAt(stroke.brush, change.position, camera, size), camera)
			}

			PointerEventType.Release -> {
				if (stroke == null) {
					return false
				}

				// A consumed release indicates a synthetic teardown event from Compose, so cancel the stroke.
				if (change.isConsumed) {
					cancel()
				} else if (!event.buttons.isPrimaryPressed) {
					follow(stroke, sampleAt(stroke.brush, change.position, camera, size), camera)
					finish(stroke)
				}
			}

			PointerEventType.Scroll -> {
				val modifiers = event.keyboardModifiers

				if (stroke == null && modifiers.isShiftPressed) {
					return false
				}

				// Wheel up (negative) makes the brush stronger or larger.
				val steps = -event.wheelSteps(change)

				// Strength is fixed for the duration of a stroke, so scrolling mid-stroke always resizes.
				if (stroke == null && modifiers.holdsPrimary()) {
					brushSettings.stepBrushStrength(brush, steps)
				} else {
					brushSettings.stepBrushSize(stroke?.brush ?: brush, steps)
					followSize()
				}
			}

			else -> {
				return stroke != null
			}
		}

		change.consume()

		return true
	}

	/** Updates the active stroke with the brush's current radius if it has changed. */
	private fun followSize() {
		val stroke = gesture.capture ?: return
		follow(stroke, stroke.stroke.samples.last().copy(radius = brushSettings[stroke.brush].size / stroke.camera.zoom, isHeld = false), stroke.camera)
	}

	/** Observes non-pointer brush radius changes (such as keyboard shortcuts) while the overlay is mounted. */
	suspend fun followSizeChanges() {
		snapshotFlow { gesture.capture?.let { stroke -> brushSettings[stroke.brush].size } }.collect { followSize() }
	}

	/**
	 * Keeps a brush that works in place going while the pointer is held still during a stroke.  Runs while the overlay is
	 * mounted.
	 */
	suspend fun repeatWhileHeld() {
		snapshotFlow { gesture.capture }.collectLatest { stroke ->
			if (stroke == null || !stroke.brush.worksInPlace) {
				return@collectLatest
			}

			var lastCount = 0

			while (true) {
				delay(HELD_DAB_INTERVAL_MILLIS.milliseconds)

				// A stroke can end before this flow hears of it.
				if (gesture.capture !== stroke) {
					return@collectLatest
				}

				val dabCount = stroke.stroke.dabs().size

				// Travel lays down dabs of its own, so a held one is only due when there was none since the last check.
				if (dabCount == lastCount) {
					follow(stroke, stroke.stroke.samples.last().copy(isHeld = true), stroke.camera)
					lastCount = dabCount + 1
				} else {
					lastCount = dabCount
				}
			}
		}
	}

	/** Cancels the active stroke and clears its preview; no-op when no stroke is active. */
	fun cancel() {
		if (!gesture.end()) {
			return
		}

		published = null
		session.setBrushStrokeRunning(false)
		target.clear()
	}

	/**
	 * Starts a stroke over what the area's target edits now.
	 *
	 * @param BrushKind      brush      The brush.
	 * @param Offset         position   The press in area-local pixels.
	 * @param ViewportCamera camera     The area camera.
	 * @param IntSize        size       The area size in pixels.
	 * @param Boolean        isInverted Whether the stroke is inverted, which holds until its release.
	 */
	private fun begin(brush: BrushKind, position: Offset, camera: ViewportCamera, size: IntSize, isInverted: Boolean) {
		val settings = brushSettings[brush]
		val stroke = BrushStroke(listOf(sampleAt(brush, position, camera, size)), settings.strength, settings.falloff, settings.connectedOnly, settings.lockBorders, isInverted, settings.relaxMethod)
		val begun = BrushGesture(brush, target.capture(settings), stroke, settings.size, camera)
		gesture.begin(begun, position)
		session.setBrushStrokeRunning(true)

		// The press is a dab of its own, which a brush that works in place already shows.
		if (brush.worksInPlace) {
			drive.submit(begun.request(session.model.value))
		}
	}

	/**
	 * Converts pointer position and brush radius into the space [camera] looks at: the world, or a page's texels.
	 *
	 * @param BrushKind      brush    The brush.
	 * @param Offset         position The pointer position in area-local pixels.
	 * @param ViewportCamera camera   The area camera.
	 * @param IntSize        size     The area size in pixels.
	 * @return BrushSample The brush sample.
	 */
	private fun sampleAt(brush: BrushKind, position: Offset, camera: ViewportCamera, size: IntSize): BrushSample {
		val (x, y) = screenToWorld(position.x, position.y, camera, size)

		return BrushSample(x, y, brushSettings[brush].size / camera.zoom)
	}

	/**
	 * Advances [stroke] to [next] and submits a preview drive if the sample changed.
	 *
	 * @param BrushGesture   stroke The active stroke.
	 * @param BrushSample    next   The updated pointer position and brush radius.
	 * @param ViewportCamera camera The camera used to compute [next].
	 */
	private fun follow(stroke: BrushGesture<TShare, TResult>, next: BrushSample, camera: ViewportCamera) {
		stroke.lookThrough(camera)

		// A held sample always counts, since it lays down a dab where the pointer already is.
		if (!next.isHeld && next == stroke.stroke.samples.last().copy(isHeld = false)) {
			return
		}

		stroke.follow(next, brushSettings[stroke.brush].size)
		drive.submit(stroke.request(session.model.value))
	}

	/**
	 * Finishes [stroke] and commits its result as one undo step if it left any point somewhere else.
	 *
	 * @param BrushGesture stroke The active stroke.
	 */
	private fun finish(stroke: BrushGesture<TShare, TResult>) {
		drive.settle()

		val result = published

		if (result != null && result.moved.isNotEmpty() && stroke.captured.commit(session, result.landed, result.moved, stroke.brush.editKind)) {
			registerBrushStrokeAdjustment(session, areaId, stroke)
		}

		// Once committed, tear down the preview and resync the renderer to the committed model.
		cancel()
	}
}

/**
 * Registers a committed brush stroke on the operation strip.  Each adjustment runs the whole stroke again from the press.
 *
 * @param EditorSession session The editor session.
 * @param String        areaId  The area hosting the strip.
 * @param BrushGesture  gesture The committed stroke.
 */
private fun <TShare : Any, TResult : Any> registerBrushStrokeAdjustment(session: EditorSession, areaId: String, gesture: BrushGesture<TShare, TResult>) {
	// Taken out of the gesture, so that the strip does not keep the points it was partway through.
	val brush = gesture.brush
	val stroke = gesture.stroke
	val captured = gesture.captured
	val pixelsPerUnit = gesture.shownZoom
	val rows = stroke.strokeRows(brush, gesture.shownSize, ViewportSettings.BRUSH_SIZE_RANGE)

	session.registerAdjustableOperation(AdjustableOperationKind.BrushStroke, session.model.value, areaId, rows) { record ->
		val pass = BrushPass(brush, stroke.adjusted(brush, record.parameters, pixelsPerUnit), captured.meshes)
		captured.amend(session, record, computeBrushStroke(BrushStrokeRequest(pass, captured, record.baseSnapshot.model)).landed)
	}
}