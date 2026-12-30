package org.umamo.ui.kit

import androidx.compose.ui.draganddrop.DragAndDropEvent

/*
 * Android file drop is not yet supported because DragAndDropPermissions grants must outlive the
 * asynchronous document load.
 */

/**
 * Whether the drag carries files; always false, so the drop target stays out of every session on Android.
 *
 * @return Boolean False.
 */
actual fun DragAndDropEvent.carriesFiles(): Boolean = false

/**
 * The dropped files' paths; always empty, since no drop is ever claimed here.
 *
 * @return List An empty list.
 */
actual fun DragAndDropEvent.droppedFilePaths(): List<String> = emptyList()