package org.umamo.reimport

/**
 * Policy for reacting to changes in watched artwork files on disk (`import.watchMode`).
 *
 * @property String key The setting value.
 */
enum class WatchMode(val key: String) {
	/** Reload the changed files as soon as the editor is idle, as one undo step. */
	Auto("auto"),

	/** Say that files changed and light the Reload button; nothing changes until it is pressed. */
	Notify("notify"),

	/** Watch nothing. */
	Off("off"),
	;

	companion object {
		/** The mode a fresh install runs with. */
		val Default: WatchMode = Auto

		/**
		 * Resolves a setting value to its mode, falling back to [Default] for unknown or absent values.
		 *
		 * @param String? key The setting value.
		 * @return WatchMode The mode.
		 */
		fun fromKey(key: String?): WatchMode = entries.firstOrNull { mode -> mode.key == key } ?: Default
	}
}