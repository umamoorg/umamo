package org.umamo.editor.desktop

import okio.Path
import org.umamo.storage.SessionLogLocks
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption

/**
 * Locks a single byte past the log file's maximum size to mark the session active.  On Windows,
 * mandatory locking would block writes and external editors if it covered log text; the lock clears
 * automatically on process exit.  On POSIX, closing any descriptor on the file drops the process's
 * record lock, so nothing else may open an active session's log.
 */
internal object FileChannelSessionLogLocks : SessionLogLocks {
	/** The locked byte's offset: 1 TiB, far past the session log's 3 MiB hard cap. */
	private const val MARK_OFFSET = 1L shl 40

	/**
	 * Locks [path]'s mark byte.  The returned release holds the channel open for the session's lifetime.
	 *
	 * @param Path path This session's log.
	 * @return Function? The release, or null when the lock could not be taken.
	 */
	override fun holdForSession(path: Path): (() -> Unit)? {
		val channel =
			try {
				FileChannel.open(path.toNioPath(), StandardOpenOption.WRITE)
			} catch (_: IOException) {
				return null
			}
		val mark =
			try {
				channel.tryLock(MARK_OFFSET, 1, false)
			} catch (_: IOException) {
				null
			} catch (_: OverlappingFileLockException) {
				null
			}

		if (mark == null) {
			closeQuietly(channel)

			return null
		}

		return {
			try {
				mark.release()
			} catch (_: IOException) {
				// Closing the channel below drops the lock regardless.
			}

			closeQuietly(channel)
		}
	}

	/**
	 * Whether another process holds [path]'s mark byte (acquires and immediately releases if free).
	 *
	 * @param Path path Another session's log.
	 * @return Boolean True when the mark is held.
	 */
	override fun isHeldElsewhere(path: Path): Boolean {
		val channel =
			try {
				FileChannel.open(path.toNioPath(), StandardOpenOption.WRITE)
			} catch (_: IOException) {
				return false
			}

		return try {
			val probe = channel.tryLock(MARK_OFFSET, 1, false)

			if (probe == null) {
				true
			} else {
				probe.release()
				false
			}
		} catch (_: OverlappingFileLockException) {
			// Held by this same process: only a test runs two sessions in one JVM.
			true
		} catch (_: IOException) {
			false
		} finally {
			closeQuietly(channel)
		}
	}

	/**
	 * Closes [channel], ignoring a failure: nothing is left to do about it.
	 *
	 * @param FileChannel channel The channel to close.
	 */
	private fun closeQuietly(channel: FileChannel) {
		try {
			channel.close()
		} catch (_: IOException) {
			// Nothing to recover.
		}
	}
}