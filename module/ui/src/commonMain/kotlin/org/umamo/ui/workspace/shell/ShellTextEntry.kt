package org.umamo.ui.workspace.shell

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import org.umamo.ui.kit.textentry.InlineEditController
import org.umamo.ui.workspace.ShellOverlayState

/**
 * Whether a completed press should end text entry and return focus to the shell root.
 *
 * @param Boolean textEntryActive         Whether a text editor has parked its cancel hook.
 * @param Boolean pressLandedOnTextEditor Whether the press landed on a text editor's own surface.
 * @param Boolean selfFocusedOverlayOpen  Whether an overlay that owns its own focus is open.
 * @return Boolean True when the shell should take focus back.
 */
internal fun shouldReleaseTextEntry(
	textEntryActive: Boolean,
	pressLandedOnTextEditor: Boolean,
	selfFocusedOverlayOpen: Boolean,
): Boolean = textEntryActive && !pressLandedOnTextEditor && !selfFocusedOverlayOpen

/**
 * Observes presses on one node, calling [beginPress] on the Initial pass and [settlePress] on the
 * Final pass without consuming events.
 *
 * @param Function beginPress  Runs on each press's Initial pass, before any descendant sees it.
 * @param Function settlePress Runs on the same press's Final pass, after every descendant has seen it.
 */
internal suspend fun PointerInputScope.observeTextEntryPresses(
	beginPress: () -> Unit,
	settlePress: () -> Unit,
) {
	awaitPointerEventScope {
		while (true) {
			if (awaitPointerEvent(PointerEventPass.Initial).type != PointerEventType.Press) {
				continue
			}

			beginPress()
			// The same press again, now that it has reached whatever it landed on.
			awaitPointerEvent(PointerEventPass.Final)
			settlePress()
		}
	}
}

/**
 * Moves keyboard focus to [focusRequester] after a press outside any live text editor.
 *
 * Requests focus instead of clearing it because a null focus owner disables shortcuts; the focus
 * transfer still triggers `onFocusChanged(hasFocus = false)` to commit inline edits.
 *
 * @param InlineEditController inlineEditController The text-entry seam holding the cancel hook and press claim.
 * @param ShellOverlayState    overlays             The modal chrome; self-focused overlays keep focus.
 * @param FocusRequester       focusRequester       The shell root's focus requester.
 * @return Modifier This modifier, observing the presses that end text entry.
 */
internal fun Modifier.releaseTextEntryOnPress(
	inlineEditController: InlineEditController,
	overlays: ShellOverlayState,
	focusRequester: FocusRequester,
): Modifier =
	pointerInput(Unit) {
		observeTextEntryPresses(
			beginPress = { inlineEditController.pressLandedOnTextEditor = false },
			settlePress = {
				val releases =
					shouldReleaseTextEntry(
						textEntryActive = inlineEditController.cancel != null,
						pressLandedOnTextEditor = inlineEditController.pressLandedOnTextEditor,
						selfFocusedOverlayOpen = overlays.selfFocusedOverlayOpen,
					)

				if (releases) {
					focusRequester.requestFocus()
				}
			},
		)
	}