package org.umamo.ui.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * App-lifetime gate allowing only one model export (CMO3 or MOC3) at a time.  Exports hold a large
 * share of the heap on background threads, so overlapping runs risk OOM and document replacement or
 * quit must wait for an active export to finish.  Call from the UI thread only.  [isBusy] is backed
 * by snapshot state so Android's back handler observes it.
 */
internal class ModelExportGate {
	/** The running export's job, cleared the moment it completes. */
	private var running: Job? by mutableStateOf(null)

	/** Whether a model export is running now. */
	val isBusy: Boolean
		get() = running != null

	/**
	 * Starts [work] in [scope] as the running export, unless one already runs.
	 *
	 * @param CoroutineScope scope The scope the export runs in.
	 * @param Function       work  The export, from its file dialog to its report.
	 * @return Boolean True when [work] started; false when another export is running and it did not.
	 */
	fun tryStart(scope: CoroutineScope, work: suspend () -> Unit): Boolean {
		if (isBusy) {
			return false
		}

		// Started lazily so the gate holds the job before any of it can run, and so before it can complete.
		val export = scope.launch(start = CoroutineStart.LAZY) { work() }
		running = export
		export.invokeOnCompletion {
			if (running === export) {
				running = null
			}
		}
		export.start()

		return true
	}

	/**
	 * Runs [action] once no model export is running (immediately if idle, otherwise after any running or
	 * queued export completes, whether it succeeded or failed).
	 *
	 * @param CoroutineScope scope     The scope the wait runs in.
	 * @param Function       onWaiting Called when there is an export to wait for, before the wait.
	 * @param Function       action    What to do once no export is running.
	 */
	fun afterPendingExport(scope: CoroutineScope, onWaiting: () -> Unit = {}, action: () -> Unit) {
		val pending = running

		if (pending == null || pending.isCompleted) {
			action()

			return
		}

		onWaiting()
		scope.launch {
			var waitingOn: Job? = pending

			while (waitingOn != null) {
				waitingOn.join()
				waitingOn = running?.takeUnless { job -> job.isCompleted }
			}

			action()
		}
	}
}