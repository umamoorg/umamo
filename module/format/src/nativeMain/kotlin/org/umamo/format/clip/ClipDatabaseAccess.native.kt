package org.umamo.format.clip

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.DatabaseConfiguration
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import org.umamo.format.clip.db.ClipDatabase
import kotlin.random.Random

/**
 * Kotlin/Native implementation that writes database bytes to a temp file and opens SQLDelight's
 * [NativeSqliteDriver] (SQLiter) over it.
 *
 * Uses the `DatabaseConfiguration` overload because the convenience constructor runs
 * `Schema.create` when `user_version` is 0, and an embedded `.clip` database carries
 * `user_version` 0 while already containing every table.
 *
 * @param ByteArray databaseBytes The raw "SQLite format 3" bytes.
 * @param Function1 block         Runs against the open database.
 * @return T The block's result.
 */
internal actual fun <T> useClipDatabase(databaseBytes: ByteArray, block: (ClipDatabase) -> T): T {
	val fileSystem = FileSystem.SYSTEM
	val directory = FileSystem.SYSTEM_TEMPORARY_DIRECTORY
	fileSystem.createDirectories(directory)
	val databasePath = createTemporaryDatabase(fileSystem, directory, databaseBytes)

	try {
		val configuration =
			DatabaseConfiguration(
				// SQLiter addresses the file as (basePath, name), so the two are split rather than joined.
				name = databasePath.name,
				version = ClipDatabase.Schema.version.toInt(),
				// Both no-ops: the file is already a complete CLIP database with existing tables.
				create = {},
				upgrade = { _, _, _ -> },
				extendedConfig = DatabaseConfiguration.Extended(basePath = directory.toString()),
			)
		val driver = NativeSqliteDriver(configuration)

		try {
			return block(ClipDatabase(driver))
		} finally {
			driver.close()
		}
	} finally {
		fileSystem.delete(databasePath, mustExist = false)

		// SQLite may leave journal/WAL sidecars beside the database; take them with it.
		for (suffix in listOf("-wal", "-shm", "-journal")) {
			fileSystem.delete("$databasePath$suffix".toPath(), mustExist = false)
		}
	}
}

/**
 * Writes [databaseBytes] to a randomly named temporary file in [directory] using `mustCreate`
 * (O_EXCL) so concurrent reads of the same `.clip` cannot share or clobber a path.
 *
 * @param FileSystem fileSystem    The filesystem to create on.
 * @param Path       directory     The directory to create in.
 * @param ByteArray  databaseBytes The bytes to write.
 * @return Path The created file.
 */
private fun createTemporaryDatabase(fileSystem: FileSystem, directory: Path, databaseBytes: ByteArray): Path {
	while (true) {
		val candidate = directory / "umamo-clip-${Random.nextLong().toULong().toString(16)}.sqlite3"
		// Only retry claiming the name; write failures propagate.
		val handle =
			try {
				fileSystem.openReadWrite(candidate, mustCreate = true)
			} catch (_: IOException) {
				// The name is taken — vanishingly unlikely across 64 random bits, but draw again
				// rather than clobber a file another reader is holding open.
				continue
			}

		try {
			handle.write(0L, databaseBytes, 0, databaseBytes.size)
		} finally {
			handle.close()
		}

		return candidate
	}
}