package org.umamo.ui.kit.textentry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/*
 * The seams a text editor takes the keyboard through: the controller an inline editor announces itself
 * on (this file), the modifier that marks an editor's surface (TextEntrySurface.kt), the holder of a control
 * drawn in an editor (TextEntryControl.kt), the raw-key capture seam (KeyCaptureController.kt), and the
 * shared in-place rename field (InlineRenameField.kt).  Nothing here imports another kit package, so any
 * widget may use it.
 */

/**
 * Supplies the [InlineEditController] shared with nested inline editors.  Defaults to a standalone
 * instance for editors used without a coordinating host.
 */
val LocalInlineEditController = staticCompositionLocalOf { InlineEditController() }

/**
 * Coordination seam between an inline text editor and a host with its own keyboard dispatch.  While
 * open, the editor parks its cancel callback here so the host routes Escape to cancel and lets other
 * keys reach the field.  Also tracks whether the current pointer press hit a text editor.
 *
 * @property Function cancel                  Cancels the open inline editor, or null when none is open.
 * @property Boolean  pointerOnEditorControl  Whether the pointer rests on a control inside or over a text editor.
 * @property Boolean  pressLandedOnTextEditor Whether the press being dispatched hit a text editor.
 */
class InlineEditController {
	var cancel: (() -> Unit)? by mutableStateOf(null)

	/**
	 * Whether the pointer rests on a control drawn inside or over a text editor, a search field's clear button,
	 * say.  The host's text pointer covers the whole window while text entry is live, and gives way to the plain
	 * pointer over such a control, which is a click target rather than text.  Written by [TextEntryControl].
	 */
	var pointerOnEditorControl: Boolean by mutableStateOf(false)

	/**
	 * Whether the current press landed on a live text editor.  Cleared by the host on the Initial pass,
	 * set by editors on their Initial pass, and read by the host on the Final pass.  Kept as a plain var
	 * so presses do not recompose the shell.
	 */
	var pressLandedOnTextEditor: Boolean = false
}