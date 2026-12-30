package org.umamo.ui.action

import androidx.compose.ui.input.key.Key

/**
 * Returns [key] unchanged; Android key codes carry no location distinction (numpad keys have distinct codes).
 *
 * @param Key key The key from a key event.
 * @return Key The key unchanged.
 */
internal actual fun normalizeKeyPosition(key: Key): Key = key