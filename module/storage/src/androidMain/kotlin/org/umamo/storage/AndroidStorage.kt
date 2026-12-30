package org.umamo.storage

import android.content.Context
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * Builds Android [AppStorage] under `filesDir/{config,data}` and `cacheDir` (excluded from backups).
 * [applicationName] is unused because Android sandboxes app directories; it matches `desktopAppStorage`'s signature.
 *
 * File picking uses the shared [FileKitFilePicker] over SAF; the Activity calls `FileKit.init(activity)` once.
 *
 * @param Context context         The application context.
 * @param String  applicationName Unused on Android; kept for API symmetry with desktop.
 * @return AppStorage The Android storage.
 */
@Suppress("UNUSED_PARAMETER")
fun androidAppStorage(context: Context, applicationName: String = "umamo"): AppStorage {
	val base = context.filesDir.absolutePath.toPath()

	return OkioAppStorage(FileSystem.SYSTEM, configDirectory = base / "config", dataDirectory = base / "data", cacheDirectory = context.cacheDir.absolutePath.toPath())
}