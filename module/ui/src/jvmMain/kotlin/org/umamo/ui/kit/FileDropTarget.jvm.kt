package org.umamo.ui.kit

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.awtTransferable
import org.umamo.storage.UmamoLog
import java.awt.datatransfer.DataFlavor
import java.io.File

/**
 * Returns whether the AWT drag offers a file list flavor.  Queries flavor support instead of transfer data so
 * in-flight drags do not fail before contents are materialized.
 *
 * @return Boolean True when the drag offers a file list.
 */
@OptIn(ExperimentalComposeUiApi::class)
actual fun DragAndDropEvent.carriesFiles(): Boolean =
	runCatching { awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) }.getOrDefault(false)

/**
 * Returns absolute paths for the regular files in an AWT drop.  Reads [DataFlavor.javaFileListFlavor] directly
 * to avoid percent-encoding issues with non-ASCII names in `file:` URIs, and filters out directories.
 *
 * @return List The dropped files' absolute paths, in the order AWT reported them.
 */
@OptIn(ExperimentalComposeUiApi::class)
actual fun DragAndDropEvent.droppedFilePaths(): List<String> =
	runCatching {
		val transferred = awtTransferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>
		transferred.filterIsInstance<File>().filter { dropped -> dropped.isFile }.map { dropped -> dropped.absolutePath }
	}.getOrElse { failure ->
		UmamoLog.warn("drag and drop: the dropped file list could not be read (${failure.message})")
		emptyList()
	}