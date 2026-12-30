package org.umamo.format.kra

/*
 * Krita tile decompression primitives: LZF decoding and planar-to-interleaved channel reordering.
 * Ported verbatim from Krita's GPL source.
 */

// KRA: kis_tile_compressor_2.cpp - first payload byte selects raw vs LZF-compressed tile data.
internal const val KRA_RAW_DATA_FLAG: Int = 0
internal const val KRA_COMPRESSED_DATA_FLAG: Int = 1

/**
 * Decompresses one LZF stream into output (port of Krita's lzff_decompress).
 *
 * @param ByteArray input       Buffer holding the compressed stream.
 * @param Int       inputOffset Index in input where the stream starts (skip the flag byte).
 * @param Int       inputLength Number of compressed bytes to read from inputOffset.
 * @param ByteArray output      Destination for the decoded bytes (sized to the exact tile size).
 * @return Int the number of bytes written to output; 0 on a malformed or overrunning stream.
 */
internal fun lzfDecompress(
	input: ByteArray,
	inputOffset: Int,
	inputLength: Int,
	output: ByteArray,
): Int {
	var inputPos = inputOffset
	// KRA: kis_lzf_compression.cpp:176 - ip_limit = ip + length - 1 (last byte is never a header).
	val inputLimit = inputOffset + inputLength - 1
	var outputPos = 0
	val outputLimit = output.size

	while (inputPos < inputLimit) {
		// KRA: kis_lzf_compression.cpp:182-184 - control byte; all three values read the same byte.
		val control = input[inputPos].toInt() and 0xFF
		inputPos++
		val literalRunLength = control + 1 // The "ctrl" value: byte count when this is a literal run.
		var backReferenceLength = control ushr 5

		if (literalRunLength < 33) {
			// Literal copy of literalRunLength raw bytes.  KRA: kis_lzf_compression.cpp:186-208.
			if (outputPos + literalRunLength > outputLimit) {
				return 0
			}

			var remaining = literalRunLength

			while (remaining > 0) {
				output[outputPos] = input[inputPos]
				outputPos++
				inputPos++
				remaining--
			}
		} else {
			// Back reference.  KRA: kis_lzf_compression.cpp:209-232.
			backReferenceLength -= 1
			// ref = op - ofs; ref-- where ofs = (control & 31) << 8.
			var referencePos = outputPos - ((control and 31) shl 8) - 1

			if (backReferenceLength == 6) {
				backReferenceLength += input[inputPos].toInt() and 0xFF
				inputPos++
			}

			referencePos -= input[inputPos].toInt() and 0xFF
			inputPos++

			if (outputPos + backReferenceLength + 3 > outputLimit) {
				return 0
			}

			if (referencePos < 0) {
				return 0
			}

			// 3 bytes always, then backReferenceLength more (the length is biased by 3).
			output[outputPos] = output[referencePos]
			outputPos++
			referencePos++
			output[outputPos] = output[referencePos]
			outputPos++
			referencePos++
			output[outputPos] = output[referencePos]
			outputPos++
			referencePos++

			while (backReferenceLength > 0) {
				output[outputPos] = output[referencePos]
				outputPos++
				referencePos++
				backReferenceLength--
			}
		}
	}

	return outputPos
}

/**
 * Reorders planar tile bytes back into interleaved pixel order (mirror of
 * KisAbstractCompression::delinearizeColors).  Only compressed tiles are planar.
 *
 * @param ByteArray planarInput  The de-compressed, planar tile bytes.
 * @param ByteArray packedOutput Destination for interleaved pixels (same length as planarInput).
 * @param Int       dataSize     Total byte count (pixelSize * tileWidth * tileHeight).
 * @param Int       pixelSize    Bytes per pixel (channel count times bytes per channel).
 */
internal fun delinearizeColors(
	planarInput: ByteArray,
	packedOutput: ByteArray,
	dataSize: Int,
	pixelSize: Int,
) {
	// KRA: kis_abstract_compression.cpp:38-66 - stride is the per-channel run length (pixel count).
	val strideSize = dataSize / pixelSize
	var outputPos = 0
	var pixelStartByte = 0

	while (outputPos < dataSize) {
		var inputPos = pixelStartByte

		for (channelIndex in 0 until pixelSize) {
			packedOutput[outputPos] = planarInput[inputPos]
			outputPos++
			inputPos += strideSize
		}

		pixelStartByte++
	}
}