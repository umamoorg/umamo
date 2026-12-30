package org.umamo.editor.desktop

import okio.FileSystem
import okio.IOException
import okio.Path
import org.umamo.storage.AppStorage
import org.umamo.storage.SessionLogFile
import org.umamo.storage.UmamoLog
import org.umamo.ui.app.HostHeap
import org.umamo.ui.help.ProjectInfo
import java.awt.Desktop
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.time.Clock

/*
 * Early launch diagnostics: session log setup, uncaught-exception logging, and host heap detection.
 */

/** The logs directory's name under the app's data directory. */
private const val LOG_DIRECTORY_NAME = "logs"

/** How long `xdg-open` may take to hand the log folder to the file manager before it counts as failed. */
private const val XDG_OPEN_TIMEOUT_SECONDS = 10L

/** The system property the installed launcher sets (its umamo.cfg); a jar or development launch has none. */
internal const val PACKAGED_VERSION_PROPERTY = "jpackage.app-version"

/** Bytes in a mebibyte, for the memory limits the launch logs. */
internal const val BYTES_PER_MEBIBYTE = 1024L * 1024

/**
 * Opens this session's locked log file under the data directory and attaches it to [UmamoLog].
 *
 * @param AppStorage storage The app's directories.
 * @return SessionLogFile? The open session log, or null when it could not be created; the editor runs on
 *                         without one.
 */
internal fun attachSessionLog(storage: AppStorage): SessionLogFile? =
	try {
		SessionLogFile.open(FileSystem.SYSTEM, logDirectoryOf(storage), Clock.System.now(), locks = FileChannelSessionLogLocks).also { sessionLog -> UmamoLog.addSink(sessionLog) }
	} catch (failure: IOException) {
		UmamoLog.warn("no session log this time: ${failure.message}")
		null
	}

/**
 * The folder the session logs are written to, under the app's data directory.
 *
 * @param AppStorage storage The app's directories.
 * @return Path The logs folder.
 */
internal fun logDirectoryOf(storage: AppStorage): Path = storage.dataDirectory / LOG_DIRECTORY_NAME

/**
 * Opens the session-log folder in the system file manager, falling back to `xdg-open` on Linux.
 * Call off the UI thread.
 *
 * @param AppStorage storage The app's directories.
 * @return String? Null once the folder was handed over; otherwise its path, which the failure alert names.
 */
internal fun openLogFolder(storage: AppStorage): String? {
	val folder = logDirectoryOf(storage).toFile()

	return try {
		folder.mkdirs()

		if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
			Desktop.getDesktop().open(folder)
		} else {
			check(System.getProperty("os.name").orEmpty().startsWith("Linux")) { "this desktop cannot open a folder" }
			check(runFolderOpener(listOf("xdg-open", folder.absolutePath), XDG_OPEN_TIMEOUT_SECONDS)) { "xdg-open did not open it" }
		}

		null
	} catch (failure: Exception) {
		UmamoLog.warn("could not open the log folder ${folder.absolutePath}: ${failure.message}")
		folder.absolutePath
	}
}

/**
 * Runs a folder-opener command with discarded output (preventing pipe-buffer deadlocks) and a timeout.
 *
 * @param List command        The opener and its arguments.
 * @param Long timeoutSeconds How long it may run.
 * @return Boolean True when it exited in time with status 0.
 */
internal fun runFolderOpener(command: List<String>, timeoutSeconds: Long): Boolean {
	val opener =
		ProcessBuilder(command)
			.redirectErrorStream(true)
			.redirectOutput(ProcessBuilder.Redirect.DISCARD)
			.start()
	opener.outputStream.close()

	if (!opener.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
		opener.destroy()

		return false
	}

	return opener.exitValue() == 0
}

/**
 * Installs a default uncaught-exception handler that logs to [UmamoLog] before chaining to the previous handler.
 *
 * @return Thread.UncaughtExceptionHandler? The handler that was installed before, or null when there was none.
 */
internal fun installUncaughtExceptionLogging(): Thread.UncaughtExceptionHandler? {
	val previous = Thread.getDefaultUncaughtExceptionHandler()
	Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
		try {
			UmamoLog.error("uncaught exception on thread ${thread.name}", throwable)
		} catch (_: Throwable) {
			// Logging must never stand between a failure and the handler that reports it.
		}

		if (previous != null) {
			previous.uncaughtException(thread, throwable)
		} else {
			// With no default handler the JVM prints the trace itself; installing one takes that over.
			System.err.print("Exception in thread \"${thread.name}\" ")
			throwable.printStackTrace()
		}
	}

	return previous
}

/**
 * The memory limit this JVM started with, and how it was started.
 *
 * @param JarLaunchFacts? jarLaunch What a jar launch knows about itself ([gatherJarLaunchFacts]), or null for the
 *                                  installed launcher or a development class path.
 * @return HostHeap The launch's heap.
 */
internal fun detectHostHeap(jarLaunch: JarLaunchFacts?): HostHeap =
	HostHeap(
		maxBytes = Runtime.getRuntime().maxMemory(),
		packagedLaunch = System.getProperty(PACKAGED_VERSION_PROPERTY) != null,
		jarFileName = launchedJarFileName(System.getProperty("java.class.path").orEmpty()),
		heapOptionApplied = jarLaunch != null && (jarLaunch.relaunchedFrom != null || jarHeapOptionGoverns(jarLaunch.inputArguments)),
	)

/**
 * The file name of the jar the editor was started from (see [launchedJarPath]).
 *
 * @param String classPath     The `java.class.path` value.
 * @param String pathSeparator The class path's entry separator.
 * @return String? The jar's file name, or null when the class path is not a single jar.
 */
internal fun launchedJarFileName(classPath: String, pathSeparator: String = File.pathSeparator): String? = launchedJarPath(classPath, pathSeparator)?.let { jarPath -> File(jarPath).name }

/**
 * Logs runtime version, launch mode, heap limit, relaunch note, and session log path.
 *
 * @param HostHeap        hostHeap   The launch's heap.
 * @param SessionLogFile? sessionLog The session log, or null when there is none.
 */
internal fun logLaunchFacts(hostHeap: HostHeap, sessionLog: SessionLogFile?) {
	UmamoLog.info(
		"Umamo ${ProjectInfo.VERSION} on Java ${System.getProperty("java.version")} (${System.getProperty("java.vendor")}), " +
			"${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}",
	)
	val launch =
		when {
			hostHeap.packagedLaunch -> "the installed launcher"
			hostHeap.jarFileName != null -> "the jar ${hostHeap.jarFileName}"
			else -> "a development class path"
		}

	UmamoLog.info("started from $launch; the heap may grow to ${hostHeap.maxBytes / BYTES_PER_MEBIBYTE} MiB")
	relaunchLogLine(System.getProperty(RELAUNCHED_PROPERTY))?.let { relaunchLine -> UmamoLog.info(relaunchLine) }
	sessionLog?.let { openLog -> UmamoLog.info("session log: ${openLog.path}") }
}