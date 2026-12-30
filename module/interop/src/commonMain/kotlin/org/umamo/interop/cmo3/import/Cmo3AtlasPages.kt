package org.umamo.interop.cmo3.import

import org.umamo.format.cmo3.model.custom.CImageResource
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.gen.CTextureAtlas
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.format.cmo3.model.gen.GTexture2D
import org.umamo.interop.AtlasPageSet
import org.umamo.interop.cmo3.Cmo3TextureFrames
import org.umamo.interop.cmo3.elementsOf
import org.umamo.interop.cmo3.idStrOf

/**
 * Collects the encoded image pages referenced by a CMO3 model's art meshes, keyed by drawable id.
 * Drawables over placed tiles sample that tile's atlas page (`CTextureAtlas.cachedAtlasImage`);
 * others sample their texture's image (via [Cmo3TextureFrames.renderedImageOf]).  The PNG lookup
 * is injected so this stays in commonMain.  Resources with no bytes are skipped.
 *
 * @param CModelSource modelSource The CMO3's root model source.
 * @param Function     readPng     Yields an image resource's embedded PNG bytes, or null when it has none.
 * @return AtlasPageSet The encoded pages + per-drawable index.
 */
public fun cmo3AtlasPages(modelSource: CModelSource, readPng: (CImageResource) -> ByteArray?): AtlasPageSet =
	cmo3AtlasPages(modelSource, cmo3AtlasIngest(modelSource), readPng)

/**
 * [cmo3AtlasPages] over an atlas ingest the caller already holds, so the document loader walks the web once.
 *
 * @param CModelSource    modelSource The CMO3's root model source.
 * @param Cmo3AtlasIngest atlasIngest The model's atlas ingest, for each drawable's tile and placement.
 * @param Function        readPng     Yields an image resource's embedded PNG bytes, or null when it has none.
 * @return AtlasPageSet The encoded pages + per-drawable index.
 */
public fun cmo3AtlasPages(
	modelSource: CModelSource,
	atlasIngest: Cmo3AtlasIngest,
	readPng: (CImageResource) -> ByteArray?,
): AtlasPageSet {
	val sources = (modelSource.drawableSourceSet as? CDrawableSourceSet)?._sources
	val artMeshes = elementsOf(sources).filterIsInstance<CArtMeshSource>()
	val textureFrames = Cmo3TextureFrames(modelSource)
	// CMO3: CModelSource field textureManager -> CTextureManager field _textureAtlases -> CTextureAtlas field
	// cachedAtlasImage, in the order a placement's pageIndex counts.
	val pageImages =
		elementsOf((modelSource.textureManager as? CTextureManager)?._textureAtlases)
			.filterIsInstance<CTextureAtlas>()
			.map { atlas -> atlas.cachedAtlasImage as? CImageResource }

	// Resolve once per distinct resource so shared atlas pages are fetched only once.  Null values
	// cache missing bytes, so use containsKey instead of getOrPut.
	val resolvedPageIndexByResource = HashMap<CImageResource, Int?>()
	val pageBytes = ArrayList<ByteArray>()
	val atlasIndexByDrawableId = HashMap<String, Int>()
	var premultiplied = false

	for (mesh in artMeshes) {
		val drawableId = idStrOf(mesh.id) ?: continue
		val texture = mesh.texture as? GTexture2D ?: continue
		// CMO3: GTexture2D.isPremultiplied is an editor upload flag (almost always true), not whether the
		// embedded PNG is premultiplied.  PngCodec decodes straight alpha and BlendMode.isLegacy controls
		// compositing; see PuppetTextures.premultipliedAlpha and docs/format/CMO3.md.
		premultiplied = premultiplied || texture.isPremultiplied
		val placement = atlasIngest.tileIdByDrawableId[drawableId]?.let { tileId -> atlasIngest.atlas.tileById[tileId]?.placement }
		val resource =
			if (placement != null) {
				// Its coordinates are on the page; without the page's image it has nothing to show from.
				pageImages.getOrNull(placement.pageIndex) ?: continue
			} else {
				textureFrames.renderedImageOf(mesh) ?: continue
			}
		val pageIndex =
			if (resolvedPageIndexByResource.containsKey(resource)) {
				resolvedPageIndexByResource[resource]
			} else {
				val resolved =
					readPng(resource)?.let { png ->
						pageBytes.add(png)
						pageBytes.size - 1
					}
				resolvedPageIndexByResource[resource] = resolved
				resolved
			}

		if (pageIndex != null) {
			atlasIndexByDrawableId[drawableId] = pageIndex
		}
	}

	return AtlasPageSet(pageBytes, atlasIndexByDrawableId, premultiplied)
}