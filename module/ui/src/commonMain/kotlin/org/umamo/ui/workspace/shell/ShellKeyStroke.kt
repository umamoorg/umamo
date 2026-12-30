package org.umamo.ui.workspace.shell

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import org.umamo.ui.action.pressHoldsLiteralControl
import org.umamo.ui.action.pressHoldsPrimary

/**
 * Key event fields read by the shell's modal ladder and keymap dispatch.
 *
 * Keeping this as a common value type lets commonTest drive key precedence without constructing a
 * platform KeyEvent.  Modifiers are decoded via [pressHoldsPrimary] and [pressHoldsLiteralControl]
 * so keymap chords reuse these fields directly.
 *
 * @property Key     key             The key that moved.
 * @property Boolean isDown          True on key-down.
 * @property Boolean primaryModifier True when Command (macOS) or Ctrl/Meta (elsewhere) is held.
 * @property Boolean shift           True when Shift is held.
 * @property Boolean alt             True when Alt / Option is held.
 * @property Boolean controlKey      True when literal Control is held where it is not the primary modifier (macOS).
 */
internal data class ShellKeyStroke(
	val key: Key,
	val isDown: Boolean,
	val primaryModifier: Boolean = false,
	val shift: Boolean = false,
	val alt: Boolean = false,
	val controlKey: Boolean = false,
) {
	/** True while any modifier is held - the primary, Shift, Alt, or a literal Control. */
	val hasModifier: Boolean
		get() = primaryModifier || shift || alt || controlKey
}

/**
 * Decodes a Compose key event into a [ShellKeyStroke].
 *
 * @return ShellKeyStroke The decoded stroke.
 */
internal fun KeyEvent.toShellKeyStroke(): ShellKeyStroke =
	ShellKeyStroke(
		key = key,
		isDown = type == KeyEventType.KeyDown,
		primaryModifier = pressHoldsPrimary(isCtrlPressed, isMetaPressed),
		shift = isShiftPressed,
		alt = isAltPressed,
		controlKey = pressHoldsLiteralControl(isCtrlPressed),
	)