package org.umamo.interop.uma

import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.export.ModelOrderPages
import org.umamo.interop.cmo3.export.modelOrderPages
import org.umamo.runtime.model.PuppetModel

/**
 * Resolves model-order synthesis pages and each drawable's page index for a UMA document on stored render pages.
 * Unused model pages are emitted transparent.
 *
 * @param PuppetModel puppet                 The reopened model.
 * @param List        pageBytes              The stored render pages.
 * @param Map         renderPageByDrawableId Each drawable's render page.
 * @return ModelOrderPages The pages and the page map.
 */
internal fun conversionPagesOf(puppet: PuppetModel, pageBytes: List<ByteArray>, renderPageByDrawableId: Map<String, Int>): ModelOrderPages<Cmo3PageImage> {
	val resolved =
		modelOrderPages(puppet, pageBytes, renderPageByDrawableId) { modelPageIndex ->
			val modelPage = puppet.atlas.pages[modelPageIndex]
			PngCodec.write(RasterImage(modelPage.width, modelPage.height, ByteArray(modelPage.width * modelPage.height * 4)))
		}
	// A model page's size is recorded; a render page kept as it is (a MOC3's texture order) is decoded for its.
	val pages =
		resolved.pages.mapIndexed { pageIndex, bytes ->
			val modelPage = puppet.atlas.pages.getOrNull(pageIndex)

			if (modelPage != null) {
				Cmo3PageImage(bytes, modelPage.width, modelPage.height)
			} else {
				val decoded = PngCodec.read(bytes)
				Cmo3PageImage(bytes, decoded.width, decoded.height, decoded)
			}
		}

	return ModelOrderPages(pages, resolved.pageIndexByDrawableId)
}