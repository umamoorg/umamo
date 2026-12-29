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

/** How long a paste waits for a document that is still being written.  A longer one looks as if nothing will come. */
private val DOCUMENT_WAIT = 5.seconds

/** The pause between two looks for a document that is on its way. */
private const val DOCUMENT_POLL_MILLIS = 100L

/**
 * Passes copies between the running editors, through [files].
 *
 * Everything is called on the UI thread, and hops off it to read and write.
 *
 * @param ClipboardFiles files The shared files.
 * @param CoroutineScope scope Where the writing runs, which has to outlast a document.
 * @param TimeSource     time  What the wait for a document is measured by.
 */
internal class ClipboardSharing(
	private val files: ClipboardFiles,
	private val scope: CoroutineScope,
	private val time: TimeSource = TimeSource.Monotonic,
	private val background: CoroutineDispatcher = Dispatchers.Default,
) {
	/**
	 * The copies this editor made or has found.  None is taken over again: its own copies are here before they are written,
	 * so one that could not be written is not replaced by the older one still in the file.
	 */
	private val seen = HashSet<String>()

	/** How many copies this editor has made. */
	private var ownCopies = 0

	/** The index is written by one copy at a time, in the order they were made. */
	private val indexWrites = background.limitedParallelism(1)

	/** The copy being written, or null when none is. */
	var writing: Job? by mutableStateOf(null)
		private set

	/**
	 * Writes what was just copied for the other editors, in the background.  A copy that is still being written is given up.
	 *
	 * @param ClipboardContent copied What was copied.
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
	 * Looks for a copy made in another editor since the last look.
	 *
	 * @return FoundCopy? The copy, or null when there is none, or one was made here meanwhile.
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
	 * Reads a copy found by [newerCopy].  One that is still being written is waited for, up to [DOCUMENT_WAIT].
	 *
	 * @param ClipboardContent.InFile held The copy.
	 * @return ClipboardContent? What was copied, or null when it cannot be read, which the log explains.
	 */
	suspend fun contentOf(held: ClipboardContent.InFile): ClipboardContent? =
		try {
			val (copied, elapsed) = measureTimedValue { withContext(background) { contentIn(held) { documentOnceWritten(held.index) } } }
			UmamoLog.info("clipboard: read ${describeCopy(copied)} another editor copied, in ${elapsed.inWholeMilliseconds} ms")

			copied
		} catch (failure: CancellationException) {
			throw failure
		} catch (failure: Throwable) {
			// Every failure, a full memory included: the paste is canceled and the editor goes on.
			UmamoLog.error("clipboard: what another editor copied could not be read", failure)

			null
		}

	/**
	 * Writes a copy.
	 *
	 * @param ClipboardIndex   index  What to say of it.
	 * @param ClipboardContent copied The copy.
	 * @param Job?             before The write this one takes over from, which may not have ended yet.
	 */
	private suspend fun write(index: ClipboardIndex, copied: ClipboardContent, before: Job?) {
		try {
			withContext(indexWrites) { files.writeIndex(index) }
			// Only after the index, so that no editor pastes the copy before this one while its last bytes are written.
			before?.join()

			val started = TimeSource.Monotonic.markNow()
			withContext(background) { files.deleteOtherDocuments(index.id) }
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
			// Every failure, a full memory included: the copy can still be pasted in this editor.
			UmamoLog.error("clipboard: what was copied can only be pasted in this window, as it could not be written for others", failure)
		}
	}

	/**
	 * The document of a copy, once the editor that made the copy has written it.
	 *
	 * @param ClipboardIndex index What the index says of the copy.
	 * @return ByteArray The document.
	 * @throws UnreadableCopyException When it does not come: something else was copied since, or the wait is over.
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
 * How much was copied, for the log.
 *
 * @param ClipboardContent copied What was copied.
 * @return String The number and what they are.
 */
private fun describeCopy(copied: ClipboardContent): String =
	when (copied) {
		is ClipboardContent.Objects -> "${copied.objects.targets.size} object(s)"
		is ClipboardContent.Keys -> "${copied.keys.count} key(s)"
		is ClipboardContent.Vertices -> "${copied.vertices.vertices.size} vertices"
		is ClipboardContent.InFile -> "a copy"
	}

/**
 * Keeps [clipboard] up to date with the other running editors: it looks for a newer copy when the editor starts, and each
 * time its window gets the focus.
 *
 * @param EditorClipboard clipboard The application's clipboard.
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
 * The paste command's way to a copy that has not been read yet: it reads what it is given and hands it on, or says that it
 * cannot be read.  A call while an earlier paste is still running is ignored, like any other paste then.
 *
 * @param EditorSession    session   The session of the document pasted into.
 * @param EditorClipboard  clipboard The clipboard that holds the copy.
 * @param PasteRunState    runState  The window's record of a paste in flight.
 * @param CoroutineScope   scope     Where the reading runs.
 * @param ProgressTracker? progress  Where it shows while it works, or null for nowhere.
 * @return Function The action, handed the copy and what to do with it once it is read.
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