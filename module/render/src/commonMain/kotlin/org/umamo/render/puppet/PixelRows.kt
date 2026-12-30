package org.umamo.render.puppet

/**
 * Reverses an RGBA8888 image's row order into a fresh buffer, converting bottom-up framebuffer
 * readbacks (OpenGL `glReadPixels`) to top-first row order.
 *
 * @param ByteArray rgba   The source pixels, RGBA8888, tightly packed, `width * height * 4` bytes.
 * @param Int       width  The image width in pixels.
 * @param Int       height The image height in pixels.
 * @return ByteArray A new buffer with the row order reversed.
 */
internal fun flipRowsVertically(rgba: ByteArray, width: Int, height: Int): ByteArray {
	val rowBytes = width * 4
	val flipped = ByteArray(rgba.size)

	for (rowIndex in 0 until height) {
		val sourceStart = rowIndex * rowBytes
		val destinationStart = (height - 1 - rowIndex) * rowBytes
		rgba.copyInto(flipped, destinationStart, sourceStart, sourceStart + rowBytes)
	}

	return flipped
}