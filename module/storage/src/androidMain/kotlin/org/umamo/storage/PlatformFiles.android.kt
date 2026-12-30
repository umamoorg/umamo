package org.umamo.storage

import android.net.Uri
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.write
import java.io.File

/**
 * Reconstructs a [PlatformFile] from a SAF `content://` URI string or a plain file path.
 * Reopening a content URI across restarts may fail if persistable permissions were not granted;
 * callers treat that as a soft miss.
 *
 * @param String path The stored path or URI string.
 * @return PlatformFile The reconstructed file handle.
 */
actual fun platformFileFromSavedPath(path: String): PlatformFile =
	if (path.startsWith("content://")) {
		PlatformFile(Uri.parse(path))
	} else {
		PlatformFile(File(path))
	}

/**
 * Writes [bytes] in place.  SAF URIs have no parent directory for temp-file staging or atomic rename.
 *
 * @param ByteArray bytes The complete contents.
 */
actual suspend fun PlatformFile.writeReplacing(bytes: ByteArray) {
	write(bytes)
}