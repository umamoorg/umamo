package org.umamo.edit

import org.umamo.edit.change.Change

/**
 * Where the shell displays a [Notice]: status bar, transient near-cursor label, or both.
 */
enum class NoticePlacement {
	StatusBar,
	NearCursor,
	StatusBarAndNearCursor,
}

/**
 * A transient user notice carrying a localization key and a monotonic [serial] so repeated messages
 * still re-trigger dismissal timing.
 *
 * @property String          messageKey Localization key resolved by the UI layer (same pattern as [Change.labelKey]).
 * @property Long            serial     Monotonic emission order (see [EditorSession.emitNotice]); higher is newer.
 * @property NoticePlacement placement  Where the shell surfaces this notice.
 * @property List<String>    arguments  Positional format arguments for the localized message.
 */
data class Notice(
	val messageKey: String,
	val serial: Long,
	val placement: NoticePlacement,
	val arguments: List<String> = emptyList(),
)