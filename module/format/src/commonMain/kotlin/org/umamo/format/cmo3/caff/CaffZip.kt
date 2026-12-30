package org.umamo.format.cmo3.caff

import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import okio.Buffer
import org.umamo.format.binary.ByteReader
import org.umamo.format.binary.Crc32
import org.umamo.format.binary.ZipRecords
import org.umamo.format.binary.deflateRawDeflate
import org.umamo.format.binary.inflateRawDeflate
import kotlin.time.Clock

/**
 * Single-entry partial ZIP framing used by CAFF FAST/SMALL blobs.
 *
 * Each blob holds one entry named `"contents"`: local file header, raw DEFLATE payload, and data
 * descriptor, with no central directory or EOCD (CMO3.md §1).  `ZipOutputStream` always emits both
 * trailing records on close, so framing is handled directly.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §1 Compression</a>
 */
internal object CaffZip {
	// CMO3: the compressed blob is a single-entry zip stream; the entry is always named "contents".
	private val ENTRY_NAME = "contents".encodeToByteArray()

	// ZIP: general-purpose flags.  Bit 3 (0x08) defers CRC/sizes to the data descriptor (zeroed in the
	// local header); bit 11 (0x0800) marks the entry name UTF-8.  The editor sets both (0x0808).
	private const val FLAGS = ZipRecords.FLAG_DATA_DESCRIPTOR or ZipRecords.FLAG_UTF8_NAME

	/**
	 * Inflates a single-entry CAFF zip stream back to the raw payload.
	 *
	 * Uses only the local header's name/extra lengths to locate the payload and ignores its zeroed
	 * size fields (flag bit 3); the trailing data descriptor provides the inflation cap.
	 *
	 * @param ByteArray zipStream The full zip stream bytes (already de-obfuscated).
	 * @return ByteArray The decompressed "contents" payload.
	 */
	fun unzipSingle(zipStream: ByteArray): ByteArray {
		require(zipStream.size >= ZipRecords.LOCAL_HEADER_SIZE) { "Empty CAFF zip stream" }
		val reader = ByteReader(zipStream, littleEndian = true)
		require(reader.u32(0) == ZipRecords.LOCAL_HEADER_SIGNATURE.toLong()) { "CAFF blob is not a zip local file header" }
		// ZIP: local header @ +0x1A name length, @ +0x1C extra length; the payload follows both.
		val nameLength = reader.u16(26)
		val extraLength = reader.u16(28)
		val payloadStart = ZipRecords.LOCAL_HEADER_SIZE + nameLength + extraLength
		require(payloadStart <= zipStream.size) { "Truncated CAFF zip local header" }

		return inflateRawDeflate(zipStream, payloadStart, zipStream.size - payloadStart, declaredSize(reader))
	}

	/**
	 * Returns the uncompressed size from the trailing data descriptor as an inflation cap, or
	 * [Int.MAX_VALUE] when no usable descriptor is present.
	 *
	 * @param ByteReader reader The full blob, little-endian.
	 * @return Int The declared uncompressed size, or Int.MAX_VALUE when no usable descriptor is found.
	 */
	private fun declaredSize(reader: ByteReader): Int {
		val blobSize = reader.bytes.size

		if (blobSize < ZipRecords.LOCAL_HEADER_SIZE + ZipRecords.DATA_DESCRIPTOR_SIZE) {
			return Int.MAX_VALUE
		}

		val descriptorStart = blobSize - ZipRecords.DATA_DESCRIPTOR_SIZE

		if (reader.u32(descriptorStart) != ZipRecords.DATA_DESCRIPTOR_SIGNATURE.toLong()) {
			return Int.MAX_VALUE
		}

		// ZIP: data descriptor @ +0x0C uncompressed size; treat 0 or >Int.MAX_VALUE as unusable.
		val declared = reader.u32(descriptorStart + 12)

		return if (declared in 1..Int.MAX_VALUE.toLong()) declared.toInt() else Int.MAX_VALUE
	}

	/**
	 * Wraps [contents] in a single-entry ("contents") zip stream at the given level.
	 *
	 * @param ByteArray contents    The raw payload to compress.
	 * @param Int       level       DEFLATE level (CompressOption.zipLevel).
	 * @param Int       dosDateTime The MS-DOS modification stamp: date in the high 16 bits, time in the
	 *                              low 16.  Defaults to the local wall clock, which is what the editor
	 *                              writes; injectable so tests can assert on the emitted bytes.
	 * @return ByteArray The zip stream bytes (before any obfuscation).
	 */
	fun zipSingle(contents: ByteArray, level: Int, dosDateTime: Int = currentDosDateTime()): ByteArray {
		val deflated = deflateRawDeflate(contents, level)
		val checksum = Crc32().also { it.update(contents) }.value.toInt()
		val out = Buffer()

		// ZIP: local file header (APPNOTE.TXT 4.3.7).
		// https://pkware.cachefly.net/webdocs/casestudies/APPNOTE.TXT
		out.writeIntLe(ZipRecords.LOCAL_HEADER_SIGNATURE)
		// ZIP: version 2.0 — the minimum that understands DEFLATE, and what Java writes.
		out.writeShortLe(ZipRecords.VERSION_DEFLATED)
		out.writeShortLe(FLAGS)
		out.writeShortLe(ZipRecords.METHOD_DEFLATED)
		// ZIP: local header @ +0x0A time, @ +0x0C date.  Both little-endian 16-bit, in LOCAL time.
		out.writeShortLe(dosDateTime and 0xFFFF)
		out.writeShortLe((dosDateTime ushr 16) and 0xFFFF)
		// Zeroed here and carried in the data descriptor instead — that is what flag bit 3 means.
		out.writeIntLe(0)
		out.writeIntLe(0)
		out.writeIntLe(0)
		out.writeShortLe(ENTRY_NAME.size)
		out.writeShortLe(0)
		out.write(ENTRY_NAME)

		out.write(deflated)

		// ZIP: data descriptor (APPNOTE.TXT 4.3.9) — the real CRC and sizes.
		out.writeIntLe(ZipRecords.DATA_DESCRIPTOR_SIGNATURE)
		out.writeIntLe(checksum)
		out.writeIntLe(deflated.size)
		out.writeIntLe(contents.size)

		// CAFF blobs omit the central directory and EOCD records (CMO3.md §1).
		return out.readByteArray()
	}

	/**
	 * Current local wall-clock time as an MS-DOS date/time pair (matching the editor).
	 *
	 * @return Int The stamp: date in the high 16 bits, time in the low 16.
	 */
	private fun currentDosDateTime(): Int {
		val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

		return ZipRecords.dosDateTimeOf(now.year, now.month.number, now.day, now.hour, now.minute, now.second)
	}
}