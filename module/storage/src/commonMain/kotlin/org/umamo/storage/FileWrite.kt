package org.umamo.storage

import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.random.Random

/**
 * Atomically replaces [target] with [bytes] by writing to a sibling temporary file and moving it into
 * place.  Sweeps leftover temporaries matching this function's prefix from prior interrupted writes.
 *
 * @param FileSystem fileSystem The file system holding [target].
 * @param Path       target     The file to replace or create.
 * @param ByteArray  bytes      The complete contents to write.
 * @throws IOException When writing the temporary or moving it fails.
 */
internal fun writeReplacing(fileSystem: FileSystem, target: Path, bytes: ByteArray) {
	val directory = target.parent ?: throw IOException("$target has no directory to write a temporary in")
	val temporaryPrefix = ".${target.name}.tmp-"

	for (sibling in fileSystem.listOrNull(directory).orEmpty()) {
		if (sibling.name.startsWith(temporaryPrefix)) {
			try {
				fileSystem.delete(sibling, mustExist = false)
			} catch (_: IOException) {
				// A leftover that will not delete is not a reason to fail the save that found it.
			}
		}
	}

	val temporary = directory / "$temporaryPrefix${Random.nextLong().toULong().toString(16)}"

	try {
		fileSystem.write(temporary) { write(bytes) }
		fileSystem.atomicMove(temporary, target)
	} catch (failure: IOException) {
		fileSystem.delete(temporary, mustExist = false)

		throw failure
	}
}