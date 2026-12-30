package org.umamo.storage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.Instant

/** Maximum number of recent log lines retained in memory. */
private const val MAX_LOG_ENTRIES = 2000

/** Severity level for a logged line. */
enum class LogLevel {
	Info,
	Warn,
	Error,
}

/**
 * One retained log line with its severity and composed message.
 *
 * @property LogLevel level   The severity the call site named.
 * @property String   message The final, fully-composed message text.
 */
data class LogEntry(val level: LogLevel, val message: String)

/**
 * One logged line delivered to a [LogSink], including timestamp and optional cause.
 *
 * @property Instant    timestamp When the line was logged.
 * @property LogLevel   level     The severity the call site named.
 * @property String     message   The fully-composed message, identical to the retained entry's.
 * @property Throwable? cause     The failure an error was logged with, or null.
 */
class LogRecord(
	val timestamp: Instant,
	val level: LogLevel,
	val message: String,
	val cause: Throwable?,
)

/**
 * Additional synchronous destination for logged lines, such as a session log file.
 * Invoked on the logging thread.
 */
fun interface LogSink {
	/**
	 * Accepts one logged line.  Must not throw; a failing sink should disable itself.
	 *
	 * @param LogRecord record The line to take.
	 */
	fun write(record: LogRecord)
}

/**
 * Diagnostic logger routing lines to stdout (`[Umamo]` prefix), a bounded in-memory buffer
 * ([entries]) for the Logs panel, and any sinks attached via [addSink].
 *
 * For diagnostics only.  User-facing errors belong in a UI notice or dialog.
 */
object UmamoLog {
	/** Retained log lines, oldest first, capped at [MAX_LOG_ENTRIES].  Thread-safe and lock-free. */
	val entries: StateFlow<List<LogEntry>>
		get() = mutableEntries.asStateFlow()

	private val mutableEntries = MutableStateFlow<List<LogEntry>>(emptyList())

	/** Replaced atomically on attach/detach so emitters observe a consistent snapshot. */
	private val sinks = MutableStateFlow<List<LogSink>>(emptyList())

	/**
	 * Attaches a sink that receives every line logged from now on.
	 *
	 * @param LogSink sink The sink to attach.
	 * @return Function Detaches the sink again.
	 */
	fun addSink(sink: LogSink): () -> Unit {
		sinks.update { attached -> attached + sink }

		return { sinks.update { attached -> attached - sink } }
	}

	/**
	 * Logs a routine status line (startup info, a completed save/export).
	 *
	 * @param String message The already-formatted message.
	 */
	fun info(message: String) {
		emit(LogLevel.Info, message, null)
	}

	/**
	 * Logs an unexpected-but-recovered condition (a rejected file, a refused platform call).
	 *
	 * @param String message The already-formatted message.
	 */
	fun warn(message: String) {
		emit(LogLevel.Warn, message, null)
	}

	/**
	 * Logs a failure worth investigating, with the throwable's message appended when present.
	 *
	 * @param String     message The already-formatted message.
	 * @param Throwable? cause   The originating failure, or null when there is none.
	 */
	fun error(message: String, cause: Throwable? = null) {
		// Compose once so the terminal and the retained buffer show the cause identically.
		val composed =
			if (cause != null) {
				"$message: ${cause.message}"
			} else {
				message
			}
		emit(LogLevel.Error, composed, cause)
	}

	/**
	 * Sends one line to every transport.  Sinks run first so crash output reaches disk before stdout
	 * or buffer updates can fail.
	 *
	 * @param LogLevel   level    The line's severity.
	 * @param String     composed The fully-composed message text.
	 * @param Throwable? cause    The failure an error was logged with, or null.
	 */
	private fun emit(level: LogLevel, composed: String, cause: Throwable?) {
		val attached = sinks.value

		if (attached.isNotEmpty()) {
			val logged = LogRecord(Clock.System.now(), level, composed, cause)

			for (sink in attached) {
				sink.write(logged)
			}
		}

		println("[Umamo] $composed")
		record(level, composed)
	}

	/**
	 * Appends one entry to the retained buffer, dropping the oldest entries past [MAX_LOG_ENTRIES].
	 *
	 * @param LogLevel level   The entry's severity.
	 * @param String   message The fully-composed message text.
	 */
	private fun record(level: LogLevel, message: String) {
		mutableEntries.update { existing -> (existing + LogEntry(level, message)).takeLast(MAX_LOG_ENTRIES) }
	}

	/** Empties the retained buffer between tests. */
	internal fun clear() {
		mutableEntries.value = emptyList()
	}
}