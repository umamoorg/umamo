package org.umamo.ui.model.clipboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.IOException
import org.umamo.edit.EditorSession
import org.umamo.storage.UmamoLog
import org.umamo.ui.progress.ProgressLabels
import org.umamo.ui.progress.ProgressTracker
import org.umamo.ui.progress.track
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.measureTimedValue

/** Maximum time to wait for a pending shared clipboard document before timing out. */
private val DOCUMENT_WAIT = 5.seconds

/** Polling interval while waiting for a pending clipboard document. */
private const val DOCUMENT_POLL_MILLIS = 100L

/**
 * Synchronizes clipboard payloads between running editor instances via [files].
 *
 * Methods are called on the UI thread and dispatch disk IO onto [background].
 *
 * @param ClipboardFiles      files      Backing file store.
 * @param CoroutineScope      scope      Scope for background writes, outliving individual documents.
 * @param TimeSource          time       Clock used for document wait timeouts.
 * @param CoroutineDispatcher background Dispatcher for IO and serialization.
 */
internal class ClipboardSharing(
	private val files: ClipboardFiles,
	private val scope: CoroutineScope,
	private val time: TimeSource = TimeSource.Monotonic,
	private val background: CoroutineDispatcher = Dispatchers.Default,
) {
	/**
	 * Copy ids created or observed by this instance.  Own copies are recorded before writing so a failed write is not
	 * overwritten by an older index entry.
	 */
	private val seen = HashSet<String>()

	/** Count of copies created by this instance. */
	private var ownCopies = 0

	/** Serializes index writes in copy order. */
	private val indexWrites = background.limitedParallelism(1)

	/** In-flight write job, or null when idle. */
	var writing: Job? by mutableStateOf(null)
		private set

	/**
	 * Publishes [copied] to other editor instances in the background, canceling any prior in-flight write.
	 *
	 * @param ClipboardContent copied The item to share.
	 */
	fun share(copied: ClipboardContent) {
		val index = clipboardIndexOf(Random.nextBytes(16).toHexString(), copied) ?: return
		val before = writing
		seen.add(index.id)
		ownCopies++
		before?.cancel()

		val write = scope.launch { write(index, copied, before) }
		writing = write
		write.invokeOnCompletion {
			if (writing === write) {
				writing = null
			}
		}
	}

	/**
	 * Checks for a copy published by another editor since the last check.
	 *
	 * @return FoundCopy? The newer copy, or null if none exists or this instance copied again meanwhile.
	 */
	suspend fun newerCopy(): FoundCopy? {
		val ownCopiesBefore = ownCopies
		val found =
			try {
				withContext(background) { files.newest() }
			} catch (failure: IOException) {
				UmamoLog.warn("clipboard: what another editor copied could not be looked up: ${failure.message}")

				null
			}

		if (found == null || !seen.add(found.key) || ownCopies != ownCopiesBefore) {
			return null
		}

		if (found is FoundCopy.Unreadable) {
			UmamoLog.warn("clipboard: what another editor copied cannot be read: ${found.reason}")
		}

		return found
	}

	/**
	 * Reads a copy returned by [newerCopy], waiting up to [DOCUMENT_WAIT] if its document is still being written.
	 *
	 * @param ClipboardContent.InFile held The pending copy reference.
	 * @return ClipboardContent? The loaded copy, or null if reading failed.
	 */
	suspend fun contentOf(held: ClipboardContent.InFile): ClipboardContent? =
		try {
			val (copied, elapsed) = measureTimedValue { withContext(background) { contentIn(held) { documentOnceWritten(held.index) } } }
			UmamoLog.info("clipboard: read ${describeCopy(copied)} another editor copied, in ${elapsed.inWholeMilliseconds} ms")

			copied
		} catch (failure: CancellationException) {
			throw failure
		} catch (failure: Throwable) {
			// Catch all failures including OOM so paste aborts cleanly and the editor stays usable.
			UmamoLog.error("clipboard: what another editor copied could not be read", failure)

			null
		}

	/**
	 * Writes [index] and its backing document to shared storage.
	 *
	 * @param ClipboardIndex   index  Index metadata for the copy.
	 * @param ClipboardContent copied Payload to serialize.
	 * @param Job?             before Previous write job to join after updating the index.
	 */
	private suspend fun write(index: ClipboardIndex, copied: ClipboardContent, before: Job?) {
		try {
			withContext(indexWrites) { files.writeIndex(index) }
			// Join after writing the index so other editors do not read the superseded copy.
			before?.join()

			val started = TimeSource.Monotonic.markNow()

			if (!withContext(background) { files.deleteReplacedDocuments(index.id) }) {
				return
			}

			val document = documentOf(copied)

			withContext(background) {
				if (files.isNewest(index.id)) {
					document?.let { bytes -> files.writeDocument(index.id, bytes) }
					UmamoLog.info("clipboard: wrote ${describeCopy(copied)} for other editors, ${(document?.size ?: 0) / 1024} KiB, in ${started.elapsedNow().inWholeMilliseconds} ms")
				}
			}
		} catch (failure: CancellationException) {
			throw failure
		} catch (failure: Throwable) {
			// Catch all failures including OOM; the copy remains usable within this editor.
			UmamoLog.error("clipboard: what was copied can only be pasted in this window, as it could not be written for others", failure)
		}
	}

	/**
	 * Polls until the backing document for [index] appears, is superseded, or exceeds [DOCUMENT_WAIT].
	 *
	 * @param ClipboardIndex index Index entry for the copy.
	 * @return ByteArray Document bytes.
	 * @throws UnreadableCopyException If another copy supersedes it or [DOCUMENT_WAIT] elapses.
	 */
	private suspend fun documentOnceWritten(index: ClipboardIndex): ByteArray {
		val started = time.markNow()

		while (true) {
			withContext(background) { files.readDocument(index.id) }?.let { document -> return document }

			if (!withContext(background) { files.isNewest(index.id) }) {
				throw UnreadableCopyException("something else has been copied since")
			}

			if (started.elapsedNow() >= DOCUMENT_WAIT) {
				throw UnreadableCopyException("the editor it was copied in has not finished writing it")
			}

			delay(DOCUMENT_POLL_MILLIS.milliseconds)
		}
	}
}

/**
 * Summarizes the size and kind of [copied] for log output.
 *
 * @param ClipboardContent copied The clipboard payload.
 * @return String Count and kind description.
 */
private fun describeCopy(copied: ClipboardContent): String =
	when (copied) {
		is ClipboardContent.Objects -> "${copied.objects.targets.size} object(s)"
		is ClipboardContent.Keys -> "${copied.keys.count} key(s)"
		is ClipboardContent.Vertices -> "${copied.vertices.vertices.size} vertices"
		is ClipboardContent.InFile -> "a copy"
	}

/**
 * Polls the shared clipboard on startup and whenever the editor window gains focus.
 *
 * @param EditorClipboard clipboard The application clipboard.
 */
@Composable
internal fun FollowSharedClipboard(clipboard: EditorClipboard) {
	val windowInfo = LocalWindowInfo.current

	LaunchedEffect(clipboard, windowInfo) {
		clipboard.lookForNewerCopy()

		snapshotFlow { windowInfo.isWindowFocused }.collect { focused ->
			if (focused) {
				clipboard.lookForNewerCopy()
			}
		}
	}
}

/**
 * Returns a launcher that loads an unread shared copy and invokes [onRead], ignoring overlapping calls.
 *
 * @param EditorSession    session   Target document session.
 * @param EditorClipboard  clipboard Application clipboard holding the copy.
 * @param PasteRunState    runState  Window-scoped guard for in-flight pastes.
 * @param CoroutineScope   scope     Coroutine scope for loading.
 * @param ProgressTracker? progress  Optional progress tracker.
 * @return Function Action accepting the unread copy and completion callback.
 */
internal fun readCopyLauncher(
	session: EditorSession,
	clipboard: EditorClipboard,
	runState: PasteRunState,
	scope: CoroutineScope,
	progress: ProgressTracker? = null,
): (held: ClipboardContent.InFile, onRead: (ClipboardContent) -> Unit) -> Unit =
	launcher@{ held, onRead ->
		if (runState.running) {
			return@launcher
		}

		runState.running = true

		scope.launch(start = CoroutineStart.UNDISPATCHED) {
			val copied =
				try {
					progress.track(ProgressLabels.CLIPBOARD_READING) { clipboard.read(held) }
				} finally {
					runState.running = false
				}

			if (copied == null) {
				session.emitNotice("notice.clipboard.unreadableCopy")
			} else {
				onRead(copied)
			}
		}
	}