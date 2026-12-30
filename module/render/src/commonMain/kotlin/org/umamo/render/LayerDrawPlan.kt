package org.umamo.render

import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.atlasBindingFor
import org.umamo.runtime.model.layerUvAffineOf

/**
 * One drawable's source-artwork draw: which image it samples, and the affine carrying its stored
 * texture coordinates into that image's frame.
 *
 * @property String     layerKey The artwork this drawable samples, keyed into [LayerRasterBatch.rastersByLayerKey].
 * @property FloatArray uvAffine The 2x3 row-major stored-to-artwork affine (see `layerUvAffineOf`).
 */
class DrawableLayerDraw(val layerKey: String, val uvAffine: FloatArray)

/**
 * The pixel-free mapping half of source-artwork display: which artwork each drawable samples and each
 * image's decoded byte cost.
 *
 * Covers every drawable with recoverable artwork regardless of current GPU residency, so evicted
 * layers can be promoted later.  [layerByteCostByKey] derives from atlas tile dimensions before
 * decoding.  Drawables absent from [drawsByDrawableId] render from their atlas page.
 *
 * @property Map<String, DrawableLayerDraw> drawsByDrawableId       Each drawable's draw, by raw drawable id.
 * @property Map<String, Long>              layerByteCostByKey      Decoded image cost in bytes, keyed by layer so shared art is counted once.
 * @property Int                            unresolvedDrawableCount Meshed drawables with no recoverable artwork that fall back to the atlas.
 */
class LayerDrawPlan(
	val drawsByDrawableId: Map<String, DrawableLayerDraw>,
	val layerByteCostByKey: Map<String, Long>,
	val unresolvedDrawableCount: Int = 0,
) {
	/** True when there is nothing to display from, so the puppet stays on the atlas. */
	val isEmpty: Boolean get() = drawsByDrawableId.isEmpty()

	/**
	 * Which drawables draw over any of the given layers.
	 *
	 * @param Set<String> layerKeys The layers in question.
	 * @return Set<String> The raw ids of the drawables mapped onto them.
	 */
	fun drawableIdsUsing(layerKeys: Set<String>): Set<String> =
		drawsByDrawableId.filterValues { draw -> draw.layerKey in layerKeys }.keys

	companion object {
		/** An empty plan that displays from the atlas. */
		val EMPTY: LayerDrawPlan = LayerDrawPlan(emptyMap(), emptyMap())
	}
}

/**
 * A transient batch of decoded source-artwork images.
 *
 * Batches are additive and order-independent: the renderer uploads any entry still mapped by its
 * current plan and ignores the rest.
 *
 * @property Map<String, DecodedImage> rastersByLayerKey    The decoded images, by layer key.
 * @property Set<String>               undecodableLayerKeys Layers that failed to decode.
 */
class LayerRasterBatch(
	val rastersByLayerKey: Map<String, DecodedImage>,
	val undecodableLayerKeys: Set<String> = emptySet(),
)

/**
 * Builds the source-artwork draw plan and per-layer decoded byte costs without decoding pixels.
 *
 * @param PuppetModel model The puppet whose drawables need artwork.
 * @return LayerDrawPlan Each drawable's mapping plus the per-layer byte cost.
 */
fun buildLayerDrawPlan(model: PuppetModel): LayerDrawPlan {
	if (model.atlas.tiles.isEmpty()) {
		return LayerDrawPlan.EMPTY
	}

	val drawsByDrawableId = HashMap<String, DrawableLayerDraw>()
	val layerByteCostByKey = HashMap<String, Long>()
	var unresolved = 0

	for (drawable in model.drawables) {
		if (drawable.mesh == null) {
			continue
		}

		val binding = model.atlasBindingFor(drawable)
		val tile = drawable.atlasTileId?.let { tileId -> model.atlas.tileById[tileId] }
		val affine = if (binding != null && tile != null) layerUvAffineOf(binding, tile.width, tile.height) else null

		if (binding == null || tile == null || affine == null) {
			unresolved++

			continue
		}

		// Four bytes per pixel (RGBA), matching decoded and uploaded memory cost.
		layerByteCostByKey[binding.layerKey] = tile.width.toLong() * tile.height.toLong() * 4L
		drawsByDrawableId[drawable.id.raw] = DrawableLayerDraw(binding.layerKey, affine)
	}

	return LayerDrawPlan(drawsByDrawableId, layerByteCostByKey, unresolved)
}