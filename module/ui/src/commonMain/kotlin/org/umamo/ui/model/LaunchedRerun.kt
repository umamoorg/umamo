package org.umamo.ui.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.umamo.edit.AdjustableOperation

/**
 * The rerun of an operation whose adjustment works off the UI thread: each call launches [adjust] and cancels the
 * run before it, so a run for settings the strip no longer shows neither lands nor reports anything.
 *
 * @param CoroutineScope scope  Where the adjustments run.
 * @param Function       adjust Recomputes the operation for the record it is given, and lands the result.
 * @return Function The rerun to register the operation with.
 */
internal fun launchedRerun(scope: CoroutineScope, adjust: suspend (AdjustableOperation) -> Unit): (AdjustableOperation) -> Unit {
	var running: Job? = null

	return { record ->
		running?.cancel()
		running = scope.launch { adjust(record) }
	}
}