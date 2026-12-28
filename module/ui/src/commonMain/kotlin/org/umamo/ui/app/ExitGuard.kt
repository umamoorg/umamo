package org.umamo.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Connects host exit paths (window close, OS quit, Android back) to the shell's unsaved-changes and
 * running-work guard.  Before a guard is installed and after it is uninstalled, exits run immediately.
 */
class ExitGuard {
	private var installedGuard: ((() -> Unit) -> Unit)? = null

	/** The installed guard's probe for running work, as snapshot state so [workRunning] recomposes with it. */
	private var installedWorkRunning: (() -> Boolean)? by mutableStateOf(null)

	/** Whether the installed guard reports work an exit must wait for (e.g., an active model export). */
	val workRunning: Boolean
		get() = installedWorkRunning?.invoke() == true

	/**
	 * Asks to exit: the installed guard receives the exit and runs it when the rigger agrees, or the exit
	 * runs at once when no guard is installed.
	 *
	 * @param Function exit Closes the application.
	 */
	fun request(exit: () -> Unit) {
		val guard = installedGuard

		if (guard == null) {
			exit()
		} else {
			guard(exit)
		}
	}

	/**
	 * Installs [guard] for subsequent exit requests.  The returned cleanup removes it only if it is
	 * still the active guard, so a newer replacement is left intact.
	 *
	 * @param Function workRunning Whether work is running that an exit must wait for; read through [workRunning].
	 * @param Function guard       Receives each requested exit and decides whether and when it runs.
	 * @return Function The cleanup that uninstalls this guard.
	 */
	fun install(workRunning: () -> Boolean = { false }, guard: (() -> Unit) -> Unit): () -> Unit {
		installedGuard = guard
		installedWorkRunning = workRunning

		return {
			if (installedGuard === guard) {
				installedGuard = null
				installedWorkRunning = null
			}
		}
	}
}

/**
 * Remembers one [ExitGuard] for the host's composition, shared by the host's exits and the shell it mounts.
 *
 * @return ExitGuard The guard.
 */
@Composable
fun rememberExitGuard(): ExitGuard = remember { ExitGuard() }