package org.umamo.storage

import okio.FileNotFoundException
import okio.FileSystem
import okio.IOException
import okio.Path

/**
 * Platform-agnostic config, data, and cache file access backed by okio.
 * Platform factories (`desktopAppStorage`, `androidAppStorage`) resolve the directories.
 */
interface AppStorage {
	/** Per-user config directory (small JSON: settings, keymaps, layout).  Parents created on write. */
	val configDirectory: Path

	/** Per-user data directory (larger app data). */
	val dataDirectory: Path

	/**
	 * Directory for disposable files excluded from backups and eligible for system eviction.
	 * Keeping large cache files here avoids crowding settings out of Android backups.
	 */
	val cacheDirectory: Path

	/**
	 * Reads [path] as UTF-8 text.
	 *
	 * @param Path path The file to read.
	 * @return String? The contents, or null if the file does not exist.
	 */
	fun readText(path: Path): String?

	/**
	 * Writes [text] to [path] as UTF-8, creating parent directories as needed.
	 *
	 * @param Path   path The destination file.
	 * @param String text The contents to write.
	 * @throws IOException If writing fails; any existing file is left intact.
	 */
	fun writeText(path: Path, text: String)

	/**
	 * Reads all of [path].
	 *
	 * @param Path path The file to read.
	 * @return ByteArray? The contents, or null if there is no such file.
	 * @throws IOException When the file is there and cannot be read.
	 */
	fun readBytes(path: Path): ByteArray?

	/**
	 * Atomically replaces [path] with [bytes], creating parent directories as needed.
	 * Concurrent readers see either the old or the new contents.
	 *
	 * @param Path      path  The destination file.
	 * @param ByteArray bytes The complete contents.
	 * @throws IOException If writing fails; any existing file is left intact.
	 */
	fun writeBytes(path: Path, bytes: ByteArray)

	/**
	 * @param Path directory The directory to list.
	 * @return List<Path> What it holds, or empty if it does not exist.
	 */
	fun list(directory: Path): List<Path>

	/**
	 * Deletes [path].
	 *
	 * @param Path path The file to delete.
	 * @return Boolean True if the file is gone (including when it did not exist); false on IO error such as an open handle on Windows.
	 */
	fun delete(path: Path): Boolean

	/**
	 * @param Path path The path to test.
	 * @return Boolean Whether [path] exists.
	 */
	fun exists(path: Path): Boolean
}

/**
 * okio-backed [AppStorage] over [fileSystem] (real filesystem in production, `FakeFileSystem` in tests).
 *
 * @property FileSystem fileSystem      The filesystem to read and write through.
 * @property Path       configDirectory Resolved config directory.
 * @property Path       dataDirectory   Resolved data directory.
 * @property Path       cacheDirectory  Resolved cache directory.
 */
class OkioAppStorage(
	private val fileSystem: FileSystem,
	override val configDirectory: Path,
	override val dataDirectory: Path,
	override val cacheDirectory: Path,
) : AppStorage {
	override fun readText(path: Path): String? =
		if (fileSystem.exists(path)) {
			fileSystem.read(path) { readUtf8() }
		} else {
			null
		}

	override fun writeText(path: Path, text: String) = writeBytes(path, text.encodeToByteArray())

	override fun readBytes(path: Path): ByteArray? {
		if (!fileSystem.exists(path)) {
			return null
		}

		return try {
			fileSystem.read(path) { readByteArray() }
		} catch (failure: FileNotFoundException) {
			// Concurrent deletion between exists() and read() surfaces as FileNotFoundException.
			if (fileSystem.exists(path)) {
				throw failure
			}

			null
		}
	}

	override fun writeBytes(path: Path, bytes: ByteArray) {
		path.parent?.let { fileSystem.createDirectories(it) }
		writeReplacing(fileSystem, path, bytes)
	}

	override fun list(directory: Path): List<Path> = fileSystem.listOrNull(directory).orEmpty()

	override fun delete(path: Path): Boolean =
		try {
			fileSystem.delete(path, mustExist = false)

			true
		} catch (_: IOException) {
			false
		}

	override fun exists(path: Path): Boolean = fileSystem.exists(path)
}