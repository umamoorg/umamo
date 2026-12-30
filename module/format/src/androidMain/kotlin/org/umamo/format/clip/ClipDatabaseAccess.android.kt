package org.umamo.format.clip

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import org.umamo.format.clip.db.ClipDatabase
import java.io.File

/**
 * Android hook supplying the `Context` the CLIP SQLite driver needs.  Assign [applicationContext]
 * once at startup (preferring the application context to avoid leaking an Activity).
 */
object ClipAndroid {
	// TODO(android-clip): not yet assigned on Android; assign `applicationContext` in MainActivity.onCreate
	// once the Android file-open path can open .clip files, or useClipDatabase will throw.
	@Volatile
	var applicationContext: Context? = null
}

/**
 * Writes the embedded CLIP database bytes to a temporary file and opens it with [AndroidSqliteDriver].
 *
 * @param ByteArray databaseBytes The raw "SQLite format 3" bytes.
 * @param Function1 block         Runs against the open database.
 * @return T The block's result.
 */
internal actual fun <T> useClipDatabase(databaseBytes: ByteArray, block: (ClipDatabase) -> T): T {
	val context =
		ClipAndroid.applicationContext
			?: error("ClipReader on Android requires ClipAndroid.applicationContext to be set at startup")

	// A short-lived DB under the app's databases dir; AndroidSqliteDriver(name) opens the same path.
	val name = "umamo-clip-${System.nanoTime()}.sqlite3"
	val databaseFile = context.getDatabasePath(name)
	databaseFile.parentFile?.mkdirs()
	databaseFile.writeBytes(databaseBytes)

	try {
		// Skip Schema.create/migrate: the file already is a complete CLIP database.
		val callback =
			object : AndroidSqliteDriver.Callback(ClipDatabase.Schema) {
				override fun onCreate(db: SupportSQLiteDatabase) = Unit

				override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
			}
		val driver = AndroidSqliteDriver(schema = ClipDatabase.Schema, context = context, name = name, callback = callback)

		try {
			return block(ClipDatabase(driver))
		} finally {
			driver.close()
		}
	} finally {
		databaseFile.delete()
		// SQLite may create sidecar journal/WAL files next to the database; remove them too.
		File("${databaseFile.path}-wal").delete()
		File("${databaseFile.path}-shm").delete()
		File("${databaseFile.path}-journal").delete()
	}
}