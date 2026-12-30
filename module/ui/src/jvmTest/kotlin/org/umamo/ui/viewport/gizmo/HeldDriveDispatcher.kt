package org.umamo.ui.viewport.gizmo

import kotlinx.coroutines.CoroutineDispatcher
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/**
 * Drive dispatcher provided by the gizmo fixtures via LocalModalDriveDispatcher.  When open, it runs
 * computes in place so results are visible after waitForIdle; when held, it queues computes until
 * [release] so tests can act while a drive is in flight.
 */
internal class HeldDriveDispatcher : CoroutineDispatcher() {
	@Volatile
	private var held = false
	private val queued = ConcurrentLinkedQueue<Runnable>()

	/** How many computes are waiting for [release]. */
	val queuedCount: Int
		get() = queued.size

	/**
	 * Whether a compute must leave the caller (true only while held).
	 *
	 * @param CoroutineContext context The compute's context.
	 * @return Boolean True while held.
	 */
	override fun isDispatchNeeded(context: CoroutineContext): Boolean = held

	/**
	 * Queues the block while held, and runs it in place otherwise.
	 *
	 * @param CoroutineContext context The block's context.
	 * @param Runnable         block   The block.
	 */
	override fun dispatch(context: CoroutineContext, block: Runnable) {
		if (held) {
			queued.add(block)
		} else {
			block.run()
		}
	}

	/** Holds every compute from now until [release]. */
	fun hold() {
		held = true
	}

	/** Opens the dispatcher again and runs every compute it held, in order, on the calling thread. */
	fun release() {
		held = false

		while (true) {
			val block = queued.poll() ?: break
			block.run()
		}
	}
}