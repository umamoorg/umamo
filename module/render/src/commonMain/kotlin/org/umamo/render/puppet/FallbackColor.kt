package org.umamo.render.puppet

/**
 * Returns a stable flat color derived from a drawable's id hash for untextured meshes.
 *
 * Hashing keeps the color stable across reorders and reloads.  The 0.35 floor and 0.6 span keep
 * channels mid-bright so the mesh reads against both light and dark grids.
 *
 * @param String id The drawable's raw id.
 * @return FloatArray RGBA, each 0..1, at a fixed 0.85 alpha.
 */
internal fun fallbackColorFor(id: String): FloatArray {
	val hash = id.hashCode()
	val red = 0.35f + ((hash shr 16) and 0xFF) / 255f * 0.6f
	val green = 0.35f + ((hash shr 8) and 0xFF) / 255f * 0.6f
	val blue = 0.35f + (hash and 0xFF) / 255f * 0.6f

	return floatArrayOf(red, green, blue, 0.85f)
}