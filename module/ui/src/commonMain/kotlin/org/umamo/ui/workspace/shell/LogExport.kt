package org.umamo.ui.workspace.shell

import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.umamo.storage.FilePicker
import org.umamo.storage.UmamoLog

/**
 * Prompts for a destination and writes the current UmamoLog buffer as plain text, one entry per line.
 *
 * @param FilePicker     filePicker The native save dialog.
 * @param CoroutineScope scope      The scope the dialog and write run in.
 */
internal fun exportLogToFile(filePicker: FilePicker, scope: CoroutineScope) {
	scope.launch {
		filePicker.saveFile("umamo-log", "txt")?.let { destination ->
			destination.writeString(UmamoLog.entries.value.joinToString("\n") { entry -> entry.message })
			UmamoLog.info("exported log to ${destination.absolutePath()}")
		}
	}
}