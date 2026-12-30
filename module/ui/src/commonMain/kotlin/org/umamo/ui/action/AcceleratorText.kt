package org.umamo.ui.action

/**
 * Formats [chord] as an accelerator hint (e.g. `"Ctrl+Shift+P"`, `"⌘O"`) using the platform's
 * [primaryModifierLabel].
 *
 * @param KeyChord chord The chord to format.
 * @return String The display hint.
 */
fun formatAccelerator(chord: KeyChord): String = formatAccelerator(chord, primaryModifierLabel())

/**
 * Formats [chord] using an explicit [primaryLabel], ordering modifiers as Control, primary, Alt, Shift.
 *
 * @param KeyChord chord        The chord to format.
 * @param String   primaryLabel The platform label for the primary modifier ("Ctrl" or "⌘").
 * @return String The display hint.
 */
internal fun formatAccelerator(chord: KeyChord, primaryLabel: String): String {
	val parts =
		buildList {
			// A literal Control only appears on macOS, where Control is not the primary modifier.
			if (chord.controlKey) {
				add("⌃")
			}

			if (chord.primaryModifier) {
				add(primaryLabel)
			}

			if (chord.alt) {
				add("Alt")
			}

			if (chord.shift) {
				add("Shift")
			}

			add(keyGlyph(chord.keyName))
		}

	return parts.joinToString(separator = "+")
}

/**
 * Maps a position-based key token (e.g. `"KeyO"`, `"Digit0"`) to its display glyph.
 * Unrecognized tokens are returned verbatim.
 *
 * @param String keyName The position-based key token.
 * @return String The display glyph.
 */
internal fun keyGlyph(keyName: String): String =
	when (keyName) {
		"Space" -> {
			"Space"
		}

		"Escape" -> {
			"Esc"
		}

		"Equals" -> {
			"="
		}

		"Minus" -> {
			"−"
		}

		"Comma" -> {
			","
		}

		"Period" -> {
			"."
		}

		"Semicolon" -> {
			";"
		}

		"Quote" -> {
			"'"
		}

		"BracketLeft" -> {
			"["
		}

		"BracketRight" -> {
			"]"
		}

		"Backslash" -> {
			"\\"
		}

		"Slash" -> {
			"/"
		}

		"Backquote" -> {
			"`"
		}

		"PageUp" -> {
			"Page Up"
		}

		"PageDown" -> {
			"Page Down"
		}

		"NumpadAdd" -> {
			"Num +"
		}

		"NumpadSubtract" -> {
			"Num −"
		}

		"NumpadMultiply" -> {
			"Num *"
		}

		"NumpadDivide" -> {
			"Num /"
		}

		"NumpadDecimal" -> {
			"Num ."
		}

		"NumpadEnter" -> {
			"Num Enter"
		}

		else -> {
			when {
				keyName.startsWith("Key") -> keyName.removePrefix("Key")

				keyName.startsWith("Digit") -> keyName.removePrefix("Digit")

				// The remaining numpad tokens are the digits: "Numpad7" reads as "Num 7".
				keyName.startsWith("Numpad") -> "Num " + keyName.removePrefix("Numpad")

				else -> keyName
			}
		}
	}

/**
 * Returns the platform label for the primary accelerator modifier (`"⌘"` on macOS, `"Ctrl"` elsewhere).
 * Not localized.
 *
 * @return String The primary modifier label.
 */
expect fun primaryModifierLabel(): String

/**
 * Whether Control is distinct from the primary modifier: true on macOS (Command is primary),
 * false elsewhere (Control is primary).  See [KeyChord.controlKey].
 *
 * @return Boolean True when Control is distinct from the primary modifier.
 */
expect fun controlIsDistinctFromPrimary(): Boolean