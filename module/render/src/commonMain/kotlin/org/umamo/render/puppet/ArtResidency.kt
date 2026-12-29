package org.umamo.render.puppet

import org.umamo.render.DecodedImage
import org.umamo.render.LayerDrawPlan
import org.umamo.render.LayerRasterBatch
import org.umamo.render.PuppetTextures
import org.umamo.render.device.GpuTexture
import org.umamo.render.device.RenderDevice
import org.umamo.render.device.TextureWrap
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.PuppetModel

/**
 * GPU-resident art textures (atlas pages and source-artwork layers) and drawable-to-texture binding.
 *
 * Freeing a texture and re-pointing the drawables that sampled it are always performed together here so
 * no resident is left referencing a freed handle.  Render thread only; every upload or free requires a
 * current context.
 *
 * @property RenderDevice      device    Backend owning the textures.
 * @property DrawableResidency residency Resident drawables updated on texture changes.
 * @property PuppetTextures    textures  Active atlas page set.
 */
internal class ArtResidency(
	private val device: RenderDevice,
	private val residency: DrawableResidency,
	textures: PuppetTextures,
) {
	/** Active atlas page set; updated by [setAtlasPages]. */
	var textures: PuppetTextures = textures
		private set

	// Uploaded atlas pages, index-parallel to PuppetTextures.atlases.
	private var atlasHandles: List<GpuTexture> = emptyList()

	// Complete drawable-to-layer mapping (no pixels).  Retained to re-stamp rebuilt residents.
	private var layerPlan: LayerDrawPlan = LayerDrawPlan.EMPTY

	// Uploaded source-artwork textures keyed by layer key.
	private val layerTextures = HashMap<String, GpuTexture>()

	// Layers that failed to decode, so source-layer display can proceed without waiting on them.
	private val undecodableLayerKeys = HashSet<String>()

	// False until every mapped (decodable) layer is uploaded, avoiding mixed atlas/layer display.
	private var sourceLayerDisplayReady = false

	/** Uploads the atlas pages.  Requires a current context. */
	fun uploadAtlasPages() {
		atlasHandles = textures.atlases.map(::atlasPageTexture)
	}

	/**
	 * Returns the atlas page texture sampled by [drawable], or null if unmapped.
	 *
	 * @param Drawable drawable Drawable to look up.
	 * @return GpuTexture? Page texture handle, or null.
	 */
	fun atlasTextureOf(drawable: Drawable): GpuTexture? = textures.atlasIndexOf(drawable)?.let(atlasHandles::getOrNull)

	/**
	 * Returns the CPU pixel buffer for [pageIndex], or null if out of range.
	 *
	 * @param Int pageIndex Index in the current page set.
	 * @return DecodedImage? Page image, or null.
	 */
	fun pageImage(pageIndex: Int): DecodedImage? = textures.atlases.getOrNull(pageIndex)

	/**
	 * Returns the GPU texture for [pageIndex], or null if out of range.
	 *
	 * @param Int pageIndex Index in the current page set.
	 * @return GpuTexture? Page texture handle, or null.
	 */
	fun pageTexture(pageIndex: Int): GpuTexture? = atlasHandles.getOrNull(pageIndex)

	/**
	 * Sets the source-artwork mapping.  Pass [LayerDrawPlan.EMPTY] to revert to atlas pages.
	 * The puppet stays on its atlas until all decodable layers in [plan] arrive via [deliverSourceLayerRasters].
	 * Render thread only.
	 *
	 * @param LayerDrawPlan plan Target layer mapping, or [LayerDrawPlan.EMPTY].
	 */
	fun setSourceLayerPlan(plan: LayerDrawPlan) {
		if (plan === layerPlan) {
			return
		}

		layerPlan = plan
		// Retry layers that failed under a previous plan.
		undecodableLayerKeys.clear()
		applySourceLayerDisplay()
	}

	/**
	 * Uploads decoded source-artwork rasters for the current plan.  Images are not retained after upload.
	 * Render thread only; requires a current context.
	 *
	 * @param LayerRasterBatch batch Decoded artwork batch.
	 */
	fun deliverSourceLayerRasters(batch: LayerRasterBatch) {
		undecodableLayerKeys.addAll(batch.undecodableLayerKeys)

		for ((layerKey, image) in batch.rastersByLayerKey) {
			if (layerKey in layerTextures || layerKey !in layerPlan.layerByteCostByKey) {
				continue
			}

			layerTextures[layerKey] =
				device.createArtTexture(
					image.width,
					image.height,
					image.rgba,
					// Mesh UVs can overhang the layer image by hundreds of pixels; clamp to transparent border.
					TextureWrap.ClampToTransparentBorder,
				)
		}

		applySourceLayerDisplay()
	}

	/**
	 * Frees layer textures no longer referenced by the plan and re-stamps every resident.
	 * Source-layer display engages only once every wanted (decodable) layer is uploaded; undecodable layers
	 * fall back to their atlas pages.
	 */
	fun applySourceLayerDisplay() {
		val wanted = layerPlan.layerByteCostByKey.keys - undecodableLayerKeys
		val obsolete = layerTextures.keys.filter { layerKey -> layerKey !in wanted }

		for (layerKey in obsolete) {
			layerTextures.remove(layerKey)?.let { texture -> device.destroyTexture(texture) }
		}

		sourceLayerDisplayReady = wanted.isNotEmpty() && layerTextures.keys.containsAll(wanted)

		for ((drawableId, gpuDrawable) in residency.residents) {
			stampSourceLayer(gpuDrawable, drawableId)
		}
	}

	/**
	 * Returns the resident layer texture for [layerKey], or null if not uploaded.
	 *
	 * @param String layerKey Tile layer key (atlas tile id).
	 * @return GpuTexture? Texture handle, or null.
	 */
	fun layerTexture(layerKey: String): GpuTexture? = layerTextures[layerKey]

	/**
	 * Returns source-layer display status for tests and diagnostics.
	 *
	 * @return Triple Ready flag, resident layer count, and planned layer count.
	 */
	fun sourceLayerDisplayState(): Triple<Boolean, Int, Int> =
		Triple(sourceLayerDisplayReady, layerTextures.size, layerPlan.layerByteCostByKey.size)

	/**
	 * Replaces the atlas page set, freeing old handles, uploading [next], and re-stamping every resident.
	 * Requires a current context.
	 *
	 * @param PuppetTextures next  Replacement page set.
	 * @param PuppetModel    model Model matching current residents.
	 */
	fun setAtlasPages(next: PuppetTextures, model: PuppetModel) {
		if (next === textures) {
			return
		}

		for (handle in atlasHandles) {
			device.destroyTexture(handle)
		}

		textures = next
		atlasHandles = next.atlases.map(::atlasPageTexture)
		applyAtlasBinding(model)
	}

	/** Frees all uploaded source-artwork and atlas page textures.  Requires a current context. */
	fun dispose() {
		for (texture in layerTextures.values) {
			device.destroyTexture(texture)
		}

		layerTextures.clear()

		for (texture in atlasHandles) {
			device.destroyTexture(texture)
		}

		atlasHandles = emptyList()
	}

	/**
	 * Points [gpuDrawable] at its source layer texture if ready, otherwise back to its atlas page.
	 * Applied to all residents (including mask sources) so mask and clipped art stay synchronized.
	 *
	 * @param GpuDrawable gpuDrawable Resident to update.
	 * @param DrawableId  drawableId  Drawable id into the current plan.
	 */
	private fun stampSourceLayer(gpuDrawable: GpuDrawable, drawableId: DrawableId) {
		val draw = if (sourceLayerDisplayReady) layerPlan.drawsByDrawableId[drawableId.raw] else null
		val texture = draw?.let { layerTextures[it.layerKey] }
		gpuDrawable.layerTexture = texture
		gpuDrawable.layerUvAffine = if (texture != null) draw.uvAffine else null
	}

	/**
	 * Uploads one atlas page using transparent border clamping to avoid edge streaks when a mesh overhangs
	 * an unpacked CMO3 model image.
	 *
	 * @param DecodedImage page Page pixels.
	 * @return GpuTexture Texture handle.
	 */
	private fun atlasPageTexture(page: DecodedImage): GpuTexture =
		device.createArtTexture(page.width, page.height, page.rgba, TextureWrap.ClampToTransparentBorder)

	/**
	 * Re-stamps every resident's atlas page texture from the current [textures].
	 *
	 * @param PuppetModel model Model matching current residents.
	 */
	private fun applyAtlasBinding(model: PuppetModel) {
		val drawableById = model.drawables.associateBy { drawable -> drawable.id }

		for ((drawableId, gpuDrawable) in residency.residents) {
			gpuDrawable.atlasTexture = drawableById[drawableId]?.let(::atlasTextureOf)
		}
	}
}