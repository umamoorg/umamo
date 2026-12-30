package org.umamo.format.clip

import org.umamo.format.clip.db.ClipDatabase

/**
 * Opens a platform SQLite driver over the extracted `.clip` [databaseBytes], runs [block] against
 * [ClipDatabase], and closes the driver afterward.  The database already has its tables, so actuals
 * must not run Schema.create.
 *
 * @param ByteArray databaseBytes The raw "SQLite format 3" bytes (the CHNKSQLi payload).
 * @param Function1 block         Runs against the open database and returns the parsed result.
 * @return T The block's result.
 */
internal expect fun <T> useClipDatabase(databaseBytes: ByteArray, block: (ClipDatabase) -> T): T