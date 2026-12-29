package org.umamo.storage

import okio.FileNotFoundException
import okio.FileSystem
import okio.IOException
import okio.Path

/**
 * The app's file foundation: where its config, data, and cache live (per-OS) and read/write over those locations.
 * The platform factories (`desktopAppStorage`, `androidAppStorage`) resolve the directories; everything
 * else is shared.  Backed by okio so one API covers desktop and Android - Kotlin's stdlib has no common
 * `File` type, and `java.io.File` is JVM-only.
 */
interface AppStorage {
	/** Per-user config directory (small JSON: settings, keymaps, layout).  Parents created on write. */
	val configDirectory: Path

	/** Per-user data directory (larger app data). */
	val dataDirectory: Path

	/**
	 * Per-user directory for files the app can do without.  The system may empty it at any time, and no backup has it.
	 * On Android everything else is backed up, and one large file would push the settings out of that backup.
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
	 * Replaces [path] with [bytes] as a whole, creating parent directories as needed: whoever reads it meanwhile, another
	 * running editor included, gets the old contents or the new ones, and never a part.
	 *
	 * @param Path      path  The destination file.
	 * @param ByteArray bytes The complete contents.
	 * @throws IOException When they cannot be written.  What was there is still there.
	 */
	fun writeBytes(path: Path, bytes: ByteArray)

	/**
	 * @param Path directory The directory to list.
	 * @return List<Path> What it holds, or empty if it does not exist.
	 */
	fun list(directory: Path): List<Path>

	/**
	 * Deletes a file.
	 *
	 * @param Path path The file.
	 * @return Boolean Whether it is gone, true too if it was never there.  Windows keeps a file that is open somewhere.
	 */
	fun delete(path: Path): Boolean

	/**
	 * @param Path path The path to test.
	 * @return Boolean Whether [path] exists.
	 */
	fun exists(path: Path): Boolean
}

/**
 * okio-backed [AppStorage]: directories come from the platform factory; IO goes through the supplied
 * [fileSystem] - the real one on a device, or okio's `FakeFileSystem` in tests (so settings logic is
 * testable with no real disk).
 *
 * @property FileSystem fileSystem      The filesystem to read/write through.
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

	override fun writeText(path: Path, text: String) {
		path.parent?.let { fileSystem.createDirectories(it) }
		fileSystem.write(path) { writeUtf8(text) }
	}

	override fun readBytes(path: Path): ByteArray? {
		if (!fileSystem.exists(path)) {
			return null
		}

		return try {
			fileSystem.read(path) { readByteArray() }
		} catch (failure: FileNotFoundException) {
			// Another editor may delete it in between.  A file that is still there could not be opened.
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