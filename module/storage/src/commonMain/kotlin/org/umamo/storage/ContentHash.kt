package org.umamo.storage

import okio.FileSystem
import okio.HashingSource
import okio.Path
import okio.blackholeSink
import okio.buffer

/**
 * Streams the SHA-256 content hash of the file at [path] as lowercase hex, matching `:format`'s
 * `contentHashOf`.
 *
 * @param FileSystem fileSystem The file system to read through.
 * @param Path       path       The file to hash.
 * @return String? The lowercase hex digest, or null if the file cannot be read.
 */
fun contentHashOfFile(fileSystem: FileSystem, path: Path): String? =
	runCatching {
		HashingSource.sha256(fileSystem.source(path)).use { hashing ->
			hashing.buffer().use { source -> source.readAll(blackholeSink()) }
			hashing.hash.hex()
		}
	}.getOrNull()