package org.umamo.edit.transform

/*
 * Maps UV editor coordinates to texel space with y up (displayX = u * pageWidth, displayY = (1 - v) * pageHeight).
 * Stored UVs put v = 0 at the top row of the atlas image, while ViewportCamera's world space grows y upward, so v
 * flips to align the wireframe with the drawn page.  Texel units make 1:1 zoom one texel per screen pixel and
 * preserve non-square page aspect ratios.  Because the mapping is affine and involutive per axis, shared transform
 * operators operate directly on display arrays and convert back on commit.
 */

/**
 * Maps a normalized atlas u to the display (texel) x.
 *
 * @param Float u         The normalized atlas u coordinate.
 * @param Int   pageWidth The atlas page width in texels.
 * @return Float The display-space x.
 */
fun uvToDisplayX(u: Float, pageWidth: Int): Float = u * pageWidth

/**
 * Maps a normalized atlas v to the display (texel) y, flipping into the camera's Y-up convention.
 *
 * @param Float v          The normalized atlas v coordinate (0 at the image's top row).
 * @param Int   pageHeight The atlas page height in texels.
 * @return Float The display-space y.
 */
fun uvToDisplayY(v: Float, pageHeight: Int): Float = (1f - v) * pageHeight

/**
 * Maps a display (texel) x back to the normalized atlas u - the exact inverse of [uvToDisplayX].
 *
 * @param Float displayX  The display-space x.
 * @param Int   pageWidth The atlas page width in texels.
 * @return Float The normalized atlas u coordinate.
 */
fun displayToUvU(displayX: Float, pageWidth: Int): Float = displayX / pageWidth

/**
 * Maps a display (texel) y back to the normalized atlas v - the exact inverse of [uvToDisplayY].
 *
 * @param Float displayY   The display-space y.
 * @param Int   pageHeight The atlas page height in texels.
 * @return Float The normalized atlas v coordinate.
 */
fun displayToUvV(displayY: Float, pageHeight: Int): Float = 1f - displayY / pageHeight

/**
 * Maps an interleaved (u, v) array into display space (see the file header for the convention).
 *
 * @param FloatArray uvs        The interleaved normalized atlas coordinates.
 * @param Int        pageWidth  The atlas page width in texels.
 * @param Int        pageHeight The atlas page height in texels.
 * @return FloatArray A new interleaved display-space array.
 */
fun uvToDisplay(uvs: FloatArray, pageWidth: Int, pageHeight: Int): FloatArray {
	val display = FloatArray(uvs.size)
	val vertexCount = uvs.size / 2

	for (vertexIndex in 0 until vertexCount) {
		display[vertexIndex * 2] = uvToDisplayX(uvs[vertexIndex * 2], pageWidth)
		display[vertexIndex * 2 + 1] = uvToDisplayY(uvs[vertexIndex * 2 + 1], pageHeight)
	}

	return display
}

/**
 * Maps an interleaved display-space array back to normalized (u, v) - the inverse of [uvToDisplay],
 * the commit-side conversion after a display-space transform.
 *
 * @param FloatArray display    The interleaved display-space coordinates.
 * @param Int        pageWidth  The atlas page width in texels.
 * @param Int        pageHeight The atlas page height in texels.
 * @return FloatArray A new interleaved normalized uv array.
 */
fun displayToUv(display: FloatArray, pageWidth: Int, pageHeight: Int): FloatArray {
	val uvs = FloatArray(display.size)
	val vertexCount = display.size / 2

	for (vertexIndex in 0 until vertexCount) {
		uvs[vertexIndex * 2] = displayToUvU(display[vertexIndex * 2], pageWidth)
		uvs[vertexIndex * 2 + 1] = displayToUvV(display[vertexIndex * 2 + 1], pageHeight)
	}

	return uvs
}