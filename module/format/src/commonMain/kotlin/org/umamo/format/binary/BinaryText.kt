package org.umamo.format.binary

/*
 * US-ASCII and UTF-16BE helpers for commonMain, where kotlin.text.Charsets is unavailable and
 * decodeToString() is UTF-8 only.
 */

/** Byte values above this are not representable in ASCII. */
private const val ASCII_MAX = 0x7F

/** What a malformed byte decodes to, matching the JVM's US_ASCII decoder. */
private const val REPLACEMENT_CHARACTER = '�'

/**
 * Decodes [length] bytes of [bytes] at [offset] as US-ASCII, mapping bytes above 0x7F to U+FFFD.
 *
 * @param ByteArray bytes  The buffer to read from.
 * @param Int       offset Offset of the first byte.
 * @param Int       length Number of bytes to decode.
 * @return String The decoded text.
 */
internal fun decodeAscii(bytes: ByteArray, offset: Int, length: Int): String {
	val characters = CharArray(length)

	for (characterIndex in 0 until length) {
		val byteValue = bytes[offset + characterIndex].toInt() and 0xFF
		characters[characterIndex] = if (byteValue <= ASCII_MAX) byteValue.toChar() else REPLACEMENT_CHARACTER
	}

	return characters.concatToString()
}

/**
 * Encodes [text] as UTF-16 big-endian with no byte-order mark.
 *
 * @param String text The text to encode.
 * @return ByteArray The UTF-16BE bytes, two per code unit.
 */
internal fun encodeUtf16Be(text: String): ByteArray {
	val encoded = ByteArray(text.length * 2)

	for (characterIndex in text.indices) {
		val codeUnit = text[characterIndex].code
		encoded[characterIndex * 2] = ((codeUnit ushr 8) and 0xFF).toByte()
		encoded[characterIndex * 2 + 1] = (codeUnit and 0xFF).toByte()
	}

	return encoded
}