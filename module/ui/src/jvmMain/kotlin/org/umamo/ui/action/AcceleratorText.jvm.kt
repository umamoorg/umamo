package org.umamo.ui.action

/**
 * Whether the desktop host is macOS, read from the `os.name` system property.
 *
 * @return Boolean True on macOS.
 */
private fun hostIsMac(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac")

/**
 * Returns the desktop primary-modifier label, using the Apple Command glyph on macOS and "Ctrl" on Windows and Linux.
 *
 * @return String The primary modifier label.
 */
actual fun primaryModifierLabel(): String =
	if (hostIsMac()) {
		"⌘"
	} else {
		"Ctrl"
	}

/**
 * Desktop: Control is distinct from the primary modifier on macOS, where Command is primary;
 * on Windows and Linux, Control is the primary modifier.
 *
 * @return Boolean True on macOS.
 */
actual fun controlIsDistinctFromPrimary(): Boolean = hostIsMac()