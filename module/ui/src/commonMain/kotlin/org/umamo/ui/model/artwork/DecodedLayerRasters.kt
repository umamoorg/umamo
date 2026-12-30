package org.umamo.ui.model.artwork

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import org.umamo.format.art.LayerRaster
import org.umamo.render.DecodedImage

/**
 * Lazily caches one [DecodedImage] wrapper per [LayerRaster] instance, keyed by identity.
 *
 * Re-runs of an operation hand the raster store the same wrapper instances so the renderer's texture
 * cache and viewport freshness checks stay valid.  Synchronized for overlapping off-thread strip
 * adjustments.
 */
internal class DecodedLayerRasters {
	private val lock = SynchronizedObject()
	private val decodedByRaster = HashMap<LayerRaster, DecodedImage>()

	/**
	 * The decoded wrapper of a layer's raster.
	 *
	 * @param LayerRaster raster The layer's pixels.
	 * @return DecodedImage The wrapper, the same instance on every call for one raster.
	 */
	fun decodedFor(raster: LayerRaster): DecodedImage =
		synchronized(lock) {
			decodedByRaster.getOrPut(raster) { DecodedImage(raster.rgba, raster.width, raster.height) }
		}
}