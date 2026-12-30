package org.umamo.ui.app

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Queue of file-open requests from the operating system: desktop command-line arguments, macOS open-file events,
 * and Android VIEW intents.  The shell collects them and opens each path through the standard unsaved-changes check.
 *
 * Uses an unbounded channel so cold-launch requests arriving before the first composition are buffered instead
 * of dropped.  Each entry is a file-system path on desktop or a `content://` URI string on Android.
 */
class HostOpenRequests {
	private val pending = Channel<String>(Channel.UNLIMITED)

	/** Each requested path, in the order the host asked, held until a collector takes it. */
	val requests: Flow<String> = pending.receiveAsFlow()

	/**
	 * Enqueues [path] for the shell to open.  Safe from any thread and before the shell is composed.
	 *
	 * @param String path The stored path or URI string of the file to open.
	 */
	fun request(path: String) {
		pending.trySend(path)
	}
}