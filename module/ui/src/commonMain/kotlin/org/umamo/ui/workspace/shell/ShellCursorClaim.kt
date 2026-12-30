package org.umamo.ui.workspace.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.input.pointer.PointerIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.umamo.ui.progress.ProgressTracker
import org.umamo.ui.theme.LocalUmamoCursors
import org.umamo.ui.theme.hiddenPointerIcon
import org.umamo.ui.theme.umamoPointerIcon

/** How long (ms) a tracked operation runs before the pointer says the window is busy, so a quick one never flickers it. */
internal const val BUSY_POINTER_GRACE_MS = 300L

/**
 * Window-wide cursor claim applied at the shell root.
 */
internal enum class ShellCursorClaim {
	// No mode is running; each panel, splitter, and gizmo keeps its own cursor.
	None,

	// When a relation pick is armed, the OS pointer is hidden and the shell draws the eyedropper itself.
	Hidden,

	// While text entry is live, show the platform's own text pointer everywhere until the field lets go.
	TextEdit,

	// Once a tracked operation runs past the grace period, show the wait pointer wherever no control asks for its own.
	Busy,
}

/**
 * Whether this claim overrides descendant cursors.  Modes do; background busy work yields to interactive controls.
 */
internal val ShellCursorClaim.overridesDescendants: Boolean
	get() =
		when (this) {
			ShellCursorClaim.Hidden, ShellCursorClaim.TextEdit -> true
			ShellCursorClaim.Busy, ShellCursorClaim.None -> false
		}

/**
 * Resolves the shell root's cursor claim with priority: relation pick, text entry, busy, then none.
 * Text entry yields when the pointer rests on an inline control inside the text editor.
 *
 * @param Boolean relationPickArmed      Whether a relation pick is waiting for its target.
 * @param Boolean textEntryActive        Whether a text editor has parked its cancel hook.
 * @param Boolean pointerOnEditorControl Whether the pointer rests on a control inside or over a text editor.
 * @param Boolean busy                   Whether a tracked operation has run past the grace period.
 * @return ShellCursorClaim The claim the root applies to the whole window.
 */
internal fun shellCursorClaim(
	relationPickArmed: Boolean,
	textEntryActive: Boolean,
	pointerOnEditorControl: Boolean,
	busy: Boolean,
): ShellCursorClaim =
	when {
		relationPickArmed -> ShellCursorClaim.Hidden
		textEntryActive && !pointerOnEditorControl -> ShellCursorClaim.TextEdit
		busy -> ShellCursorClaim.Busy
		else -> ShellCursorClaim.None
	}

/**
 * The pointer icon this claim puts on the whole window: none of the OS's for a pick, the platform's text
 * pointer for text entry, the wait pointer while busy, and the plain pointer when nothing is claimed.
 *
 * @return PointerIcon The icon the shell root applies.
 * @note The hidden icon is a native cursor built on every call, so a caller remembers the result per claim.
 */
internal fun ShellCursorClaim.pointerIcon(): PointerIcon =
	when (this) {
		ShellCursorClaim.Hidden -> hiddenPointerIcon()
		ShellCursorClaim.TextEdit -> PointerIcon.Text
		ShellCursorClaim.Busy -> umamoPointerIcon(LocalUmamoCursors.wait)
		ShellCursorClaim.None -> PointerIcon.Default
	}

/**
 * Returns the icon for `LocalRestingPointerIcon`.  Yielding claims supply their icon; overriding claims
 * return [PointerIcon.Default] so toggling a mode does not recompose consumers.
 *
 * @return PointerIcon The resting icon for regions without a cursor of their own.
 */
internal fun ShellCursorClaim.restingPointerIcon(): PointerIcon = if (overridesDescendants) PointerIcon.Default else pointerIcon()

/**
 * Whether the pointer says the window is busy, becoming true once some task of [tracker] has run for
 * [BUSY_POINTER_GRACE_MS], false the moment none runs.  The state changes only when that answer flips, so
 * the steps a task reports do not recompose its reader.
 *
 * @param ProgressTracker? tracker The app's tracker, or null where none is provided (the standalone shell, tests).
 * @return State<Boolean> Whether the busy pointer shows.
 */
@Composable
internal fun collectBusyPointerAsState(tracker: ProgressTracker?): State<Boolean> =
	produceState(initialValue = false, tracker) {
		val tasks = tracker?.tasks ?: return@produceState

		tasks.map { running -> running.isNotEmpty() }.distinctUntilChanged().collectLatest { running ->
			// A task that ends inside the grace cancels this wait, so it never shows at all.
			if (running) {
				delay(BUSY_POINTER_GRACE_MS)
			}

			value = running
		}
	}