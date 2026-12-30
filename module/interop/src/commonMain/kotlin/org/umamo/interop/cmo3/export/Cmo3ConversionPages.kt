package org.umamo.interop.cmo3.export

import org.umamo.runtime.model.PuppetModel

/*
 * Maps between render page numbering (loader order, including unpacked raster drawables) and the
 * model's atlas page numbering (docs/format/UMA.md §5.5).  Fresh-graph synthesis writes one
 * CTextureAtlas per page and addresses placed tiles by model page index, so it requires pages in
 * model order.
 */

/**
 * Finds the render page index corresponding to each atlas page in [puppet].  A session duplicate
 * falls back to its source drawable's render page.
 *
 * @param PuppetModel puppet                 The model.
 * @param Map         renderPageByDrawableId Each drawable's render page, keyed by the ids the page set knows.
 * @return List<Int?> Per model page, the render page index, or null when no drawable over a placed tile resolves one.
 */
public fun modelPageRenderIndices(puppet: PuppetModel, renderPageByDrawableId: Map<String, Int>): List<Int?> {
	val renderIndices = MutableList<Int?>(puppet.atlas.pages.size) { null }

	for (drawable in puppet.drawables) {
		val tile = drawable.atlasTileId?.let(puppet.atlas.tileById::get) ?: continue
		val pageIndex = tile.placement?.pageIndex ?: continue

		if (pageIndex !in renderIndices.indices || renderIndices[pageIndex] != null) {
			continue
		}

		renderIndices[pageIndex] = renderPageByDrawableId[drawable.id.raw] ?: drawable.textureSourceId?.let { sourceId -> renderPageByDrawableId[sourceId.raw] } ?: continue
	}

	return renderIndices
}

/**
 * Maps each drawable id to its page in the model's numbering using [renderIndices].  Drawables
 * whose render page has no corresponding model page (unpacked rasters) are omitted.
 *
 * @param PuppetModel puppet                 The model.
 * @param List        renderIndices          Per model page, its render page ([modelPageRenderIndices]).
 * @param Map         renderPageByDrawableId Each drawable's render page, keyed by the ids the page set knows.
 * @return Map<String, Int> Each drawable id's model page.
 */
public fun modelPageIndexByDrawableId(puppet: PuppetModel, renderIndices: List<Int?>, renderPageByDrawableId: Map<String, Int>): Map<String, Int> {
	val modelPageByRenderPage = HashMap<Int, Int>()

	for ((modelPageIndex, renderIndex) in renderIndices.withIndex()) {
		if (renderIndex != null) {
			modelPageByRenderPage.getOrPut(renderIndex) { modelPageIndex }
		}
	}

	val modelPageByDrawableId = LinkedHashMap<String, Int>()

	for (drawable in puppet.drawables) {
		val renderIndex = renderPageByDrawableId[drawable.id.raw] ?: drawable.textureSourceId?.let { sourceId -> renderPageByDrawableId[sourceId.raw] } ?: continue
		modelPageByRenderPage[renderIndex]?.let { modelPageIndex -> modelPageByDrawableId[drawable.id.raw] = modelPageIndex }
	}

	return modelPageByDrawableId
}

/**
 * The pages a fresh-graph synthesis takes and each drawable's page among them, in the model's order.
 *
 * @property List pages                 The pages, in the model's page order.
 * @property Map  pageIndexByDrawableId Each drawable id's index into [pages].
 */
public class ModelOrderPages<TPage>(val pages: List<TPage>, val pageIndexByDrawableId: Map<String, Int>)

/**
 * Reorders [renderPages] into the model's atlas page order for synthesis and renumbers each
 * drawable's page index.  Unresolved model pages use [fallbackPage]; models without atlas pages
 * keep [renderPages] as-is.
 *
 * @param PuppetModel puppet                 The model being written.
 * @param List        renderPages            The render pages, in the order the page set numbers them.
 * @param Map         renderPageByDrawableId Each drawable's render page, keyed by the ids the page set knows.
 * @param Function    fallbackPage           The page to write for a model page no drawable resolves, by model page index.
 * @return ModelOrderPages The pages and the page map.
 */
public fun <TPage> modelOrderPages(
	puppet: PuppetModel,
	renderPages: List<TPage>,
	renderPageByDrawableId: Map<String, Int>,
	fallbackPage: (modelPageIndex: Int) -> TPage,
): ModelOrderPages<TPage> {
	if (puppet.atlas.pages.isEmpty()) {
		return ModelOrderPages(renderPages, renderPageByDrawableId)
	}

	val renderIndices = modelPageRenderIndices(puppet, renderPageByDrawableId)
	val pages = List(puppet.atlas.pages.size) { modelPageIndex -> renderIndices[modelPageIndex]?.let(renderPages::getOrNull) ?: fallbackPage(modelPageIndex) }

	return ModelOrderPages(pages, modelPageIndexByDrawableId(puppet, renderIndices, renderPageByDrawableId))
}