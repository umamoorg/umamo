package org.umamo.ui.settings

import org.umamo.edit.DEFAULT_HISTORY_LIMIT

/**
 * The settings key, bundled default, and commit clamp for the undo-history cap, applied to
 * [org.umamo.edit.EditorSession.historyLimit] from the shell because :edit has no settings dependency.
 */
internal object HistorySettings {
	const val HISTORY_LIMIT_KEY = "interface.historyLimit"

	/** Fallback for a missing or unparseable value; kept in sync with defaultSettings.json. */
	const val HISTORY_LIMIT_DEFAULT = DEFAULT_HISTORY_LIMIT

	/** Clamps committed history to at least one retained step (the live state) and up to 1000. */
	val HISTORY_LIMIT_RANGE = 1..1000
}