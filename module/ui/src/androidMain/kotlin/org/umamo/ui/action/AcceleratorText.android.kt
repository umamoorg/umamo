package org.umamo.ui.action

/**
 * Returns `"Ctrl"`; hardware keyboards on Android use Ctrl as the primary modifier.
 *
 * @return String The primary modifier label.
 */
actual fun primaryModifierLabel(): String = "Ctrl"

/**
 * Returns false; Control is the primary modifier on Android.
 *
 * @return Boolean Always false.
 */
actual fun controlIsDistinctFromPrimary(): Boolean = false