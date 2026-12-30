package org.umamo.storage

import io.github.vinceglb.filekit.PlatformFile

/**
 * Rebuilds a [PlatformFile] from a stored path string (e.g. from the recent-files list).
 * Expect/actual because FileKit's path constructors are platform-specific and Android must route
 * SAF `content://` URIs through `Uri.parse`.
 *
 * @param String path The stored path or URI string.
 * @return PlatformFile The reconstructed file handle.
 */
expect fun platformFileFromSavedPath(path: String): PlatformFile

/**
 * Writes [bytes] as this file's complete contents.  Uses a temporary sibling and atomic rename on
 * real filesystem paths; writes in place on Android `content://` URIs.
 *
 * @param ByteArray bytes The complete contents.
 * @throws IOException When the write fails.
 */
expect suspend fun PlatformFile.writeReplacing(bytes: ByteArray)