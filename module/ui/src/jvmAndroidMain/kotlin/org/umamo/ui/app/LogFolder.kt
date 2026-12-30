package org.umamo.ui.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.alert_log_folder_failed
import org.umamo.ui.workspace.AlertRequest

/**
 * Opens the session-log folder in the host file manager on the IO dispatcher, or raises an alert with the folder
 * path if the host cannot open it.
 *
 * @param EditorAppServices services           The app's shared collaborators.
 * @param Function          hostOpensLogFolder The host opener; returns null on success, or the folder path on failure.
 */
internal fun openLogFolderOrAlert(services: EditorAppServices, hostOpensLogFolder: () -> String?) {
	services.scope.launch {
		val unopenedFolder = withContext(Dispatchers.IO) { hostOpensLogFolder() }

		if (unopenedFolder != null) {
			services.commandRegistry.invoke("document.alert", AlertRequest(Res.string.alert_log_folder_failed, listOf(unopenedFolder)))
		}
	}
}