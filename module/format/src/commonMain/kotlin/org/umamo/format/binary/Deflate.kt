package org.umamo.format.binary

import okio.Buffer
import okio.BufferedSource
import okio.Deflater
import okio.DeflaterSink
import okio.IOException
import okio.Inflater
import okio.InflaterSource
import okio.Source
import okio.buffer

/*
 * DEFLATE helpers in two framings: zlib (RFC 1950) for PNG, TIFF, PSD, and CLIP streams; raw
 * deflate (windowBits = -15) for ZIP entry payloads in CAFF archives.
 */

/** Asks zlib for its default (level 6), matching java.util.zip's DEFAULT_COMPRESSION. */
private const val DEFAULT_COMPRESSION_LEVEL = -1

/**
 * Inflates a zlib stream starting at [sourceOffset].
 *
 * Best-effort: a truncated or corrupt stream returns the bytes recovered so far instead of throwing.
 *
 * @param ByteArray source       The buffer holding the zlib stream.
 * @param Int       sourceOffset Offset of the stream's first byte.
 * @param Int       sourceLength Compressed byte count.
 * @param Int       maximumSize  Upper bound on output bytes (typically the container's declared size).
 * @return ByteArray The inflated bytes.
 */
internal fun inflateZlib(source: ByteArray, sourceOffset: Int, sourceLength: Int, maximumSize: Int): ByteArray =
	inflate(source, sourceOffset, sourceLength, maximumSize, rawDeflate = false)

/**
 * Inflates a raw (unwrapped) deflate stream — the payload of a ZIP entry.
 *
 * @param ByteArray source       The buffer holding the deflate stream.
 * @param Int       sourceOffset Offset of the stream's first byte.
 * @param Int       sourceLength Compressed byte count.
 * @param Int       maximumSize  An upper bound on the output.
 * @return ByteArray The inflated bytes.
 */
internal fun inflateRawDeflate(source: ByteArray, sourceOffset: Int, sourceLength: Int, maximumSize: Int): ByteArray =
	inflate(source, sourceOffset, sourceLength, maximumSize, rawDeflate = true)

/**
 * Compresses [source] to a zlib stream at the default compression level.
 *
 * @param ByteArray source The raw bytes to compress.
 * @return ByteArray The zlib-wrapped deflate stream.
 */
internal fun deflateZlib(source: ByteArray): ByteArray = deflate(source, DEFAULT_COMPRESSION_LEVEL, rawDeflate = false)

/**
 * Compresses [source] to a raw (unwrapped) deflate stream, for embedding as a ZIP entry's payload.
 *
 * @param ByteArray source The raw bytes to compress.
 * @param Int       level  The DEFLATE level (0..9).
 * @return ByteArray The raw deflate stream.
 */
internal fun deflateRawDeflate(source: ByteArray, level: Int): ByteArray = deflate(source, level, rawDeflate = true)

/**
 * The shared inflate path.
 *
 * @param ByteArray source       The buffer holding the stream.
 * @param Int       sourceOffset Offset of the stream's first byte.
 * @param Int       sourceLength Compressed byte count.
 * @param Int       maximumSize  Upper bound on the output.
 * @param Boolean   rawDeflate   True for an unwrapped stream (windowBits -15), false for zlib framing.
 * @return ByteArray The inflated bytes, up to [maximumSize].
 */
private fun inflate(source: ByteArray, sourceOffset: Int, sourceLength: Int, maximumSize: Int, rawDeflate: Boolean): ByteArray {
	if (sourceLength <= 0 || sourceOffset >= source.size || maximumSize <= 0) {
		return ByteArray(0)
	}

	val available = minOf(sourceLength, source.size - sourceOffset)
	val compressed = Buffer().write(source, sourceOffset, available)

	// Raw streams lack a trailer; one trailing byte satisfies zlib's lookahead past the final block.
	if (rawDeflate) {
		compressed.writeByte(0)
	}

	val inflated = Buffer()
	val inflaterSource = InflaterSource(compressed, Inflater(rawDeflate))

	try {
		while (inflated.size < maximumSize) {
			if (inflaterSource.read(inflated, maximumSize - inflated.size) == -1L) {
				break
			}
		}
	} catch (_: IOException) {
		// Best-effort: return what inflated so far rather than failing the whole decode.
	} finally {
		// Truncated streams can throw on close(); ignore so recovered bytes are returned.
		try {
			inflaterSource.close()
		} catch (_: IOException) {
			// Already best-effort.
		}
	}

	return inflated.readByteArray()
}

/**
 * Incremental zlib inflater for streaming callers (such as PNG scanlines).
 *
 * Best-effort like [inflateZlib]: a truncated or corrupt stream ends early instead of throwing.
 *
 * @param Source compressed The zlib stream.
 */
internal class ZlibStreamReader(compressed: Source) {
	private val inflated: BufferedSource = InflaterSource(compressed, Inflater(false)).buffer()

	// Set once the stream has ended or broken; no read is attempted after that.
	private var ended = false

	/**
	 * Fills [destination] from [offset] with the next [count] inflated bytes, or with as many as the
	 * stream still holds.
	 *
	 * @param ByteArray destination The buffer to fill.
	 * @param Int       offset      Offset of the first byte to write.
	 * @param Int       count       Number of bytes wanted.
	 * @return Int The number of bytes written: [count] unless the stream ended or broke first.
	 */
	fun readFully(destination: ByteArray, offset: Int, count: Int): Int {
		var filled = 0

		while (filled < count && !ended) {
			val read =
				try {
					inflated.read(destination, offset + filled, count - filled)
				} catch (_: IOException) {
					-1
				}

			if (read == -1) {
				ended = true
			} else {
				filled += read
			}
		}

		return filled
	}

	/**
	 * Releases the inflater.  On a truncated stream close() can itself raise, which must not mask the
	 * bytes already delivered.
	 */
	fun close() {
		try {
			inflated.close()
		} catch (_: IOException) {
			// Already best-effort.
		}
	}
}

/**
 * The shared deflate path.
 *
 * @param ByteArray source     The raw bytes to compress.
 * @param Int       level      The DEFLATE level.
 * @param Boolean   rawDeflate True to omit the zlib wrapper.
 * @return ByteArray The compressed stream.
 */
private fun deflate(source: ByteArray, level: Int, rawDeflate: Boolean): ByteArray {
	val deflated = Buffer()
	val sink = DeflaterSink(deflated, Deflater(level, rawDeflate)).buffer()
	sink.write(source)
	// Finishes the stream and releases the deflater.
	sink.close()

	return deflated.readByteArray()
}