package org.umamo.ui.viewport.gizmo

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.drop
import org.umamo.edit.EditorSession
import org.umamo.render.ViewportCamera
import org.umamo.ui.action.controlIsDistinctFromPrimary
import org.umamo.ui.kit.CursorWrapState

/**
 * Commit-side seam for a modal G/S/R gesture.  [ModalTransformController] handles shared pointer mechanics;
 * implementations supply preview dispatch and commit behavior.
 */
internal interface ModalTransformTarget {
	/** The area's modal-gesture bookkeeping, holding the last pointer and the cursor wrap a re-drive starts from. */
	val gesture: ModalGestureState<*, *>

	/**
	 * Submits a drive of the live preview for the given wrap-continuous pointer: the request resolves here,
	 * on the UI thread, and the preview reaches the renderer when the target's drive worker publishes it
	 * (ModalDriveWorker), so this returns in microseconds however heavy the drive.
	 *
	 * @param Offset         virtualPointer The wrap-continuous pointer in screen pixels.
	 * @param ViewportCamera camera         The area camera.
	 * @param IntSize        size           The area size in pixels.
	 * @return Boolean True when a drive was submitted; false when there is nothing to drive yet (the
	 *                 gesture capture has not landed), which also skips the cursor wrap for the event.
	 */
	fun drivePreview(virtualPointer: Offset, camera: ViewportCamera, size: IntSize): Boolean

	/**
	 * Commits the in-flight gesture (a primary click; Enter arrives via the confirm-request bus), at the
	 * latest pointer: a drive the worker has not published yet is settled first.
	 */
	fun confirm()

	/** Cancels the in-flight gesture (a right-click; Escape arrives via the session's operator clear). */
	fun cancel()

	/**
	 * Handles a modal wheel scroll.  The Edit overlay resizes the proportional influence radius here, and with the
	 * primary modifier held pushes a depth rotation's pivot along Y; targets without a scroll behavior take the default
	 * no-op.
	 *
	 * @param Float          steps       The scroll delta in wheel steps (negative is wheel-up).
	 * @param Boolean        primaryHeld True while the primary modifier (Ctrl; Command on macOS) is held.
	 * @param ViewportCamera camera      The area camera.
	 * @param IntSize        size        The area size in pixels.
	 */
	fun onScroll(steps: Float, primaryHeld: Boolean, camera: ViewportCamera, size: IntSize) {}

	/**
	 * Re-drives the in-flight gesture at the last pointer, so a setting changed mid-gesture (an axis lock, the wheel's
	 * radius or depth, T's surface) shows - and confirms - without a pointer move.
	 *
	 * @param ViewportCamera camera The area camera.
	 * @param IntSize        size   The area size in pixels.
	 * @return Boolean True when a drive was submitted; false while no gesture is latched in this area.
	 */
	fun redrive(camera: ViewportCamera, size: IntSize): Boolean = drivePreview(gesture.cursorWrap.virtualPointer(gesture.lastPointer), camera, size)

	/**
	 * Handles the session's axis lock changing, whichever area's key press changed it: re-drives, so the lock lands on
	 * the preview at once.
	 *
	 * @param ViewportCamera camera The area camera.
	 * @param IntSize        size   The area size in pixels.
	 */
	fun onAxisLockChanged(camera: ViewportCamera, size: IntSize) {
		redrive(camera, size)
	}
}

/**
 * Drives the pointer side of a modal transform gesture over a [ModalTransformTarget], wired to [cursorWrap].
 *
 * @param CursorWrapState cursorWrap The gesture's cursor-wrap state.
 */
internal class ModalTransformController(
	private val cursorWrap: CursorWrapState,
) {
	/**
	 * Feeds one pointer event of an active modal gesture to [target], consuming every event since a
	 * modal gesture owns the pointer.
	 *
	 * @param PointerEvent         event            The full pointer event (buttons and type).
	 * @param PointerInputChange   change           The event's first change (position and consumption).
	 * @param ModalTransformTarget target           The gesture's commit-side seam.
	 * @param ViewportCamera       camera           The area camera.
	 * @param IntSize              size             The area size in pixels.
	 * @param Offset?              areaScreenOrigin The area's top-left in absolute screen pixels, or null before
	 *                                              first layout.
	 * @return Offset The pointer position the overlay should record: the frozen stale landing, the
	 *                wrap landing, or the event position.
	 */
	fun handleEvent(
		event: PointerEvent,
		change: PointerInputChange,
		target: ModalTransformTarget,
		camera: ViewportCamera,
		size: IntSize,
		areaScreenOrigin: Offset?,
	): Offset {
		var pointer = change.position
		target.gesture.startAtArrival(pointer)

		when (event.type) {
			PointerEventType.Move, PointerEventType.Exit -> {
				// Exit runs with Move so a fast flick that clears the trigger band before its last in-bounds
				// Move still wraps.  Discard stale pre-warp events, keeping the HUD anchored at the landing
				// instead of flicking back to the old edge (see CursorWrapState.resolveArrival).
				val staleLanding = cursorWrap.resolveArrival(change.position, size)

				if (staleLanding != null) {
					change.consume()

					return staleLanding
				}

				// Drive from the virtual pointer so the transform stays continuous across wraps (what
				// makes Scale / Rotate unbounded), then wrap at the viewport edge, folding the ACTUAL
				// landing into the wrap offset (see CursorWrapState.maybeWrap).
				if (target.drivePreview(cursorWrap.virtualPointer(change.position), camera, size)) {
					val landed = cursorWrap.maybeWrap(change.position, size, areaScreenOrigin)

					if (landed != null) {
						pointer = landed
					}
				}
			}

			PointerEventType.Press -> {
				if (event.buttons.isSecondaryPressed) {
					target.cancel()
				} else if (event.buttons.isPrimaryPressed) {
					target.confirm()
				}
			}

			PointerEventType.Scroll -> {
				target.onScroll(change.scrollDelta.y, event.keyboardModifiers.holdsPrimary(), camera, size)
			}

			else -> {}
		}

		change.consume()

		return pointer
	}
}

/**
 * Whether these pointer-event modifiers hold the logical primary modifier: Command where Control is a modifier of its
 * own (macOS), Control everywhere else - the keymap's primary, read off a pointer event.
 *
 * @return Boolean True when the primary modifier is held.
 */
internal fun PointerKeyboardModifiers.holdsPrimary(): Boolean = if (controlIsDistinctFromPrimary()) isMetaPressed else isCtrlPressed

/**
 * Collects Enter-confirm requests and calls [confirm] only when [isGestureActiveHere] holds so split
 * viewports commit once.
 *
 * @param EditorSession session             The editor session.
 * @param Function      isGestureActiveHere True while this area owns the active operator.
 * @param Function      confirm             Commits the in-flight gesture.
 */
internal suspend fun collectModalConfirmRequests(
	session: EditorSession,
	isGestureActiveHere: () -> Boolean,
	confirm: () -> Unit,
) {
	session.meshConfirmRequests.collect {
		if (isGestureActiveHere()) {
			confirm()
		}
	}
}

/**
 * Collects axis-lock changes (skipping the initial value) and forwards them to [target] so the preview
 * updates immediately without waiting for a pointer move.
 *
 * @param EditorSession        session    The editor session.
 * @param ModalTransformTarget target     The modal transform target.
 * @param State                liveCamera Current area camera.
 * @param State                liveSize   Current area size in pixels.
 */
internal suspend fun collectAxisLockChanges(
	session: EditorSession,
	target: ModalTransformTarget,
	liveCamera: State<ViewportCamera>,
	liveSize: State<IntSize>,
) {
	session.axisConstraint.drop(1).collect {
		target.onAxisLockChanged(liveCamera.value, liveSize.value)
	}
}