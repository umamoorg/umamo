package org.umamo.storage

import okio.Path

/**
 * Marks a running session's log file as in use so pruning in another session leaves it alone.
 *
 * On POSIX systems an open file can still be unlinked, so hosts that can acquire an OS lock supply
 * an implementation to [SessionLogFile.open].  The default [None] relies on file-system behavior.
 */
interface SessionLogLocks {
	/**
	 * Marks [path] as this session's until the returned release runs.  Never throws.
	 *
	 * @param Path path The session log this session writes.
	 * @return Function? The release, or null when no mark could be taken; the session runs on unmarked.
	 */
	fun holdForSession(path: Path): (() -> Unit)?

	/**
	 * Whether another running session holds [path].  Never throws: a log whose state cannot be read counts as
	 * not held, so the delete is attempted as it would be without a lock.
	 *
	 * @param Path path A session log another session may be writing.
	 * @return Boolean True when another session holds it.
	 */
	fun isHeldElsewhere(path: Path): Boolean

	companion object {
		/** Places no marks, so pruning leaves a log only when the file system refuses to delete it. */
		val None: SessionLogLocks =
			object : SessionLogLocks {
				override fun holdForSession(path: Path): (() -> Unit)? = null

				override fun isHeldElsewhere(path: Path): Boolean = false
			}
	}
}