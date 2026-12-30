package org.umamo.ui.settings

/** Settings keys for preferences window UI state. */
internal object PreferencesSettings {
	/**
	 * Folded section ids ([PreferencesSection.id] and [keybindingFoldId]) as a JSON string array; unlisted
	 * sections default to expanded.
	 */
	const val COLLAPSED_SECTIONS_KEY = "interface.preferences.collapsedSections"
}