package org.umamo.editor.desktop

import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import org.umamo.storage.SessionLogFile
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Helper process for [SessionLogLockTest]: locks the given session log, prints status to stdout,
 * and holds the lock until stdin closes.
 */
object SessionLogLockHolder {
	/**
	 * Marks the log and waits.
	 *
	 * @param Array<String> args The session log's path.
	 */
	@JvmStatic
	fun main(args: Array<String>) {
		val release = FileChannelSessionLogLocks.holdForSession(args.single().toPath())
		println(
			if (release == null) {
				"not held"
			} else {
				"held"
			},
		)
		System.out.flush()
		System.`in`.readBytes()
		release?.invoke()
	}
}

/**
 * Tests cross-process session log locking: a log locked by another process survives pruning, allows
 * reads and appends, and releases when that process exits.
 */
class SessionLogLockTest {
	@Test
	fun aLogAnotherProcessMarksSurvivesPruningUntilThatProcessEnds() {
		val directory = Files.createTempDirectory("umamo-session-log-lock")

		try {
			val heldLog = directory.resolve("session-2026-09-24T01-00-00Z-0001.log")
			Files.writeString(heldLog, "# a running session's log\n")
			val javaExecutable = File(System.getProperty("java.home"), "bin/java").absolutePath
			val holder =
				ProcessBuilder(javaExecutable, "-cp", System.getProperty("java.class.path"), SessionLogLockHolder::class.java.name, heldLog.toString())
					.redirectErrorStream(true)
					.start()

			try {
				assertEquals("held", holder.inputStream.bufferedReader().readLine(), "the second process marks the log")
				assertTrue(FileChannelSessionLogLocks.isHeldElsewhere(heldLog.toOkioPath()))
				// The locked byte lies past EOF, so reads and appends remain unblocked.
				assertTrue(Files.readString(heldLog).startsWith("# a running session's log"))
				Files.writeString(heldLog, "appended\n", StandardOpenOption.APPEND)

				val sessionLog = SessionLogFile.open(FileSystem.SYSTEM, directory.toOkioPath(), Instant.parse("2026-09-24T03:12:45Z"), keptSessions = 1, locks = FileChannelSessionLogLocks)
				sessionLog.close()

				assertTrue(Files.exists(heldLog), "pruning leaves the log another running session marks")
			} finally {
				holder.outputStream.close()

				if (!holder.waitFor(30, TimeUnit.SECONDS)) {
					holder.destroyForcibly()
				}
			}

			assertFalse(FileChannelSessionLogLocks.isHeldElsewhere(heldLog.toOkioPath()), "the mark ends with the process")
		} finally {
			directory.toFile().deleteRecursively()
		}
	}
}