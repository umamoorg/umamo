package org.umamo.ui.app

import org.umamo.settings.Settings
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.alert_export_out_of_memory
import org.umamo.ui.resources.alert_export_out_of_memory_jar
import org.umamo.ui.resources.alert_low_memory_jar
import org.umamo.ui.resources.dialog_dont_show_again
import org.umamo.ui.workspace.AlertRequest
import org.umamo.ui.workspace.DialogAlternative

/**
 * JVM flag allowing the editor to use half of system memory.  Must match the installed launcher
 * (`app/desktop/build.gradle.kts`) and docs; verified by `LauncherHeapOptionTest`.
 */
const val JAR_HEAP_OPTION = "-XX:MaxRAMPercentage=50"

/**
 * Heap threshold below which a jar launch relaunches with [JAR_HEAP_OPTION] or warns.  Leaves headroom
 * above the ~1.3 GB peak of a large export (modelG, three 8192² pages) plus the open document and viewport.
 */
const val LOW_HEAP_NOTICE_BELOW_BYTES = 3L * 1024 * 1024 * 1024

/** The setting the low-memory alert's Don't Show Again turns off. */
internal const val SHOW_LOW_MEMORY_NOTICE_KEY = "app.showLowMemoryNotice"

/** The jar's name in the printed command when the launch did not reveal it. */
private const val JAR_FILE_NAME_PLACEHOLDER = "umamo-<target>-<version>.jar"

/**
 * JVM heap limit reported by the desktop host at launch.  Installed launchers set it explicitly; jar
 * launches default to a quarter of system memory, which can OOM on large exports.  Null on Android.
 *
 * @property Long    maxBytes          The most the heap may grow to.
 * @property Boolean packagedLaunch    Whether the installed launcher started the editor; false for a jar or a
 *                                     development run.
 * @property String? jarFileName       The jar's file name when the editor was started from one, which the
 *                                     command the alerts print names; null otherwise.
 * @property Boolean heapOptionApplied Whether [JAR_HEAP_OPTION] already sets a jar's limit - it relaunched itself
 *                                     with the option, or the rigger started it with that option: its limit is then what the installed launcher
 *                                     would give it, and printing the option again would offer nothing.
 */
class HostHeap(
	val maxBytes: Long,
	val packagedLaunch: Boolean,
	val jarFileName: String?,
	val heapOptionApplied: Boolean = false,
)

/**
 * Whether the low-memory alert should show at launch.
 *
 * @param HostHeap? hostHeap      The launch's heap, or null where the host reports none.
 * @param Boolean   noticeEnabled Whether the alert is still wanted.
 * @return Boolean Whether to show it.
 */
internal fun lowHeapNoticeDue(hostHeap: HostHeap?, noticeEnabled: Boolean): Boolean = hostHeap != null && hostHeap.canRaiseHeapWithOption() && noticeEnabled && hostHeap.maxBytes < LOW_HEAP_NOTICE_BELOW_BYTES

/**
 * Whether launching with [JAR_HEAP_OPTION] would raise this process's heap limit.
 *
 * @return Boolean Whether the option would help.
 */
internal fun HostHeap.canRaiseHeapWithOption(): Boolean = !packagedLaunch && !heapOptionApplied

/**
 * The command that starts this jar with [JAR_HEAP_OPTION].
 *
 * @return String The command, e.g. `java -XX:MaxRAMPercentage=50 -jar umamo-linux-x64-0.4.0.jar`.
 */
internal fun HostHeap.jarLaunchCommand(): String = "java $JAR_HEAP_OPTION -jar ${jarFileName ?: JAR_FILE_NAME_PLACEHOLDER}"

/**
 * Formats a memory limit as the alerts print it, in gigabytes rounded to one decimal.
 *
 * @param Long maxBytes The limit in bytes.
 * @return String The limit, e.g. `2.0 GB`.
 */
internal fun describeHeapLimit(maxBytes: Long): String {
	// Mebibytes first, so the multiplication cannot overflow even for Long.MAX_VALUE's "no limit".
	val tenthsOfGigabyte = (maxBytes / (1024L * 1024) * 10 + 512) / 1024

	return "${tenthsOfGigabyte / 10}.${tenthsOfGigabyte % 10} GB"
}

/**
 * The launch-time low-memory alert with a Don't Show Again option, or null when not due.
 *
 * @param HostHeap? hostHeap The launch's heap, or null where the host reports none.
 * @param Settings  settings The settings holding [SHOW_LOW_MEMORY_NOTICE_KEY].
 * @return AlertRequest? The alert, or null when it is not due.
 */
internal fun lowMemoryNoticeRequest(hostHeap: HostHeap?, settings: Settings): AlertRequest? {
	// Absent reads as wanted, so a settings file from before the key existed still shows it.
	if (hostHeap == null || !lowHeapNoticeDue(hostHeap, settings.getBoolean(SHOW_LOW_MEMORY_NOTICE_KEY) != false)) {
		return null
	}

	return AlertRequest(
		message = Res.string.alert_low_memory_jar,
		arguments = listOf(describeHeapLimit(hostHeap.maxBytes), hostHeap.jarLaunchCommand()),
		alternative = DialogAlternative(Res.string.dialog_dont_show_again) { settings.setBoolean(SHOW_LOW_MEMORY_NOTICE_KEY, false) },
	)
}

/**
 * Alert for an export that ran out of memory, including [JAR_HEAP_OPTION] when it would raise the limit.
 *
 * @param String    destinationName The file the export was writing.
 * @param HostHeap? hostHeap        The launch's heap, or null where the host reports none.
 * @return AlertRequest The alert.
 */
internal fun exportOutOfMemoryAlert(destinationName: String, hostHeap: HostHeap?): AlertRequest =
	if (hostHeap != null && hostHeap.canRaiseHeapWithOption()) {
		AlertRequest(Res.string.alert_export_out_of_memory_jar, listOf(destinationName, describeHeapLimit(hostHeap.maxBytes), hostHeap.jarLaunchCommand()))
	} else {
		AlertRequest(Res.string.alert_export_out_of_memory, listOf(destinationName))
	}