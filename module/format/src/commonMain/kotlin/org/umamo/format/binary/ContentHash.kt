package org.umamo.format.binary

import okio.ByteString.Companion.toByteString

/*
 * Shared content digest used by the native format (docs/format/UMA.md §6.4) and re-import checks:
 * SHA-256 as lowercase hex.  `:storage`'s contentHashOfFile is the streaming equivalent.
 */

/**
 * The content hash of [bytes].
 *
 * @param ByteArray bytes The bytes.
 * @return String The digest as lowercase hex.
 */
fun contentHashOf(bytes: ByteArray): String = bytes.toByteString().sha256().hex()