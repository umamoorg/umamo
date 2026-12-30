package org.umamo.edit

/**
 * Bundles the collaborators an [EditorSession] delegates to so [ToolSettings] can receive [notices]
 * before the session's primary constructor delegates them with `by`.
 */
internal class SessionCollaborators {
	/** The notice channel, declared first: the tool settings below post through it. */
	val notices = SessionNotices()

	/** The transient tool latches. */
	val latches = ToolLatches()

	/** The saved tool settings: the cursors, the pivot mode, the grid, and proportional editing. */
	val settings = ToolSettings(notify = notices::emit)

	/** The area-request buses. */
	val requestBus = SessionRequestBus()
}