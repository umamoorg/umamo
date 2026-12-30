package org.umamo.render

import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.PuppetModel

/**
 * Decoded atlas pages backing a puppet preview and their drawable/tile index lookups.
 *
 * For imported documents, [atlases] follows the renderer's page walk and does not share numbering with
 * `PuppetAtlas.pages`.  Generated sets (from [generatedPuppetTextures]) are index-parallel to
 * `PuppetAtlas.pages`.
 *
 * [premultipliedAlpha] is the OR-fold of CMO3 `GTexture2D.isPremultiplied` and is deliberately unused:
 * ingested pages are straight-alpha and premultiplied in the fragment shader, so unpremultiplying based
 * on this flag would over-darken the corpus.  Legacy vs 5.3+ compositing is tracked separately by
 * `BlendMode.isLegacy` (see `docs/format/CMO3.md`, "Premultiplied vs straight alpha").
 *
 * @property List<DecodedImage>    atlases                Distinct decoded atlas pages.
 * @property Map<String,Int>       atlasIndexByDrawableId Drawable raw id (`ArtMesh…`) to index in [atlases].
 * @property Boolean               premultipliedAlpha     Aggregated `GTexture2D.isPremultiplied` (unused).
 * @property Map<AtlasTileId, Int> atlasIndexByTileId     Tile id to index in [atlases]; empty when unavailable (e.g., MOC3).
 */
class PuppetTextures(
	val atlases: List<DecodedImage>,
	val atlasIndexByDrawableId: Map<String, Int>,
	val premultipliedAlpha: Boolean,
	val atlasIndexByTileId: Map<AtlasTileId, Int> = emptyMap(),
) {
	/**
	 * Returns the atlas page index sampled by [drawable], checking its tile first and falling back to
	 * `textureSourceId` or the drawable's own id.
	 *
	 * @param Drawable drawable Drawable to resolve.
	 * @return Int? Page index in [atlases], or null if unmapped.
	 */
	fun atlasIndexOf(drawable: Drawable): Int? =
		drawable.atlasTileId?.let(atlasIndexByTileId::get) ?: atlasIndexByDrawableId[(drawable.textureSourceId ?: drawable.id).raw]
}

/**
 * Policy for handling undecodable atlas page bytes in [buildPuppetTextures].
 */
enum class UndecodablePagePolicy {
	/** Drop the page and unmap drawables referencing it (used for CMO3, where pages are embedded). */
	Skip,

	/** Fail the build (used for MOC3, where pages are sibling files named by `model3.json`). */
	Fail,
}

/**
 * Decodes atlas page PNG bytes and validates per-drawable page indices.
 *
 * @param List<ByteArray>       pageBytes              PNG bytes per atlas page in index order.
 * @param Map<String, Int>      atlasIndexByDrawableId Drawable raw id (`ArtMesh…`) to index in [pageBytes].
 * @param Boolean               premultipliedAlpha     Passed through to [PuppetTextures.premultipliedAlpha].
 * @param UndecodablePagePolicy undecodablePage        Handling policy for undecodable pages.
 * @return PuppetTextures? Decoded pages and indices, or null on failure under [UndecodablePagePolicy.Fail].
 */
fun buildPuppetTextures(
	pageBytes: List<ByteArray>,
	atlasIndexByDrawableId: Map<String, Int>,
	premultipliedAlpha: Boolean = false,
	undecodablePage: UndecodablePagePolicy = UndecodablePagePolicy.Fail,
): PuppetTextures? {
	val failOnBadPage = undecodablePage == UndecodablePagePolicy.Fail

	// Reject out-of-range page indices here so PuppetRenderer does not crash indexing into atlases.
	if (failOnBadPage && atlasIndexByDrawableId.values.any { pageIndex -> pageIndex !in pageBytes.indices }) {
		return null
	}

	// Track surviving indices so Skip can remap drawable lookups after dropping undecodable pages.
	val atlases = ArrayList<DecodedImage>(pageBytes.size)
	val keptIndexBySourceIndex = HashMap<Int, Int>(pageBytes.size)

	for ((sourceIndex, bytes) in pageBytes.withIndex()) {
		val image =
			try {
				PngCodec.read(bytes)
			} catch (_: Exception) {
				if (failOnBadPage) {
					return null
				}

				continue
			}
		keptIndexBySourceIndex[sourceIndex] = atlases.size
		atlases.add(DecodedImage(image.rgba, image.width, image.height))
	}

	val keptIndexByDrawableId = LinkedHashMap<String, Int>(atlasIndexByDrawableId.size)

	for ((drawableId, sourceIndex) in atlasIndexByDrawableId) {
		keptIndexBySourceIndex[sourceIndex]?.let { keptIndex -> keptIndexByDrawableId[drawableId] = keptIndex }
	}

	return PuppetTextures(atlases, keptIndexByDrawableId, premultipliedAlpha)
}

/**
 * Encodes a decoded atlas page as PNG when no retained source bytes exist, keeping page indices stable.
 *
 * @param DecodedImage atlas Decoded atlas page.
 * @return ByteArray PNG bytes.
 */
fun encodeAtlasPng(atlas: DecodedImage): ByteArray =
	PngCodec.write(RasterImage(width = atlas.width, height = atlas.height, rgba = atlas.rgba))

/**
 * Updates each drawable's `texturePage` from [textures] so exports (such as MOC3) have concrete page
 * indices for CMO3-origin documents that lack them.  Returns [puppet] itself when no page changes.
 *
 * @param PuppetModel    puppet   Rig being exported.
 * @param PuppetTextures textures Document's decoded atlas set.
 * @return PuppetModel Updated rig, or [puppet] if unchanged.
 */
fun withTexturePagesFrom(puppet: PuppetModel, textures: PuppetTextures): PuppetModel {
	var moved = false
	val drawables =
		puppet.drawables.map { drawable ->
			val page = drawable.atlasTileId?.let(textures.atlasIndexByTileId::get) ?: textures.atlasIndexByDrawableId[drawable.id.raw] ?: textures.atlasIndexOf(drawable) ?: return@map drawable

			if (page == drawable.texturePage) {
				drawable
			} else {
				moved = true
				drawable.copy(texturePage = page)
			}
		}

	return if (moved) puppet.copy(drawables = drawables) else puppet
}