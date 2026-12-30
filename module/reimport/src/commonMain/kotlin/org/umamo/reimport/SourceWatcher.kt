package org.umamo.reimport

/**
 * Watches a source-art file for on-disk changes.
 *
 * Uses a `fun interface` listener and [AutoCloseable] subscription to avoid coroutine or Flow
 * dependencies at this layer.  [PollingSourceWatcher] is the okio-backed implementation.  Debouncing,
 * content hashing, and idle gating live in [SourceWatchCoordinator].
 */
interface SourceWatcher {
	/** Receives change notifications for a watched path. */
	fun interface ChangeListener {
		/**
		 * Called when the watched file changes.
		 *
		 * @param String path The path that changed.
		 */
		fun onChanged(path: String)
	}

	/**
	 * Represents one watch of one file; close it to stop notifications, and wait on [awaitArmed] before
	 * reading the file for a baseline of your own.
	 */
	interface Subscription : AutoCloseable {
		/**
		 * Suspends until the watcher records the file's initial baseline, after which every change is
		 * reported.  Call this before reading a baseline so a concurrent edit cannot be folded into the
		 * watcher's initial state unreported.  Returns immediately for a closed subscription.
		 */
		suspend fun awaitArmed()
	}

	/**
	 * Begins watching [path]; close the returned subscription to stop.
	 *
	 * @param String         path     The file to watch.
	 * @param ChangeListener listener Told whenever the file is written, replaced, created, or deleted.
	 * @return Subscription The subscription; closing it stops the notifications.
	 */
	fun watch(path: String, listener: ChangeListener): Subscription
}