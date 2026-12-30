package org.umamo.ui.document

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.png.PngCodec
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportReport
import org.umamo.interop.cmo3.export.Cmo3Conversion
import org.umamo.interop.cmo3.export.Cmo3Export
import org.umamo.interop.cmo3.export.Cmo3PageImage
import org.umamo.interop.cmo3.export.modelOrderPages
import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import org.umamo.render.deriveAtlasTextures
import org.umamo.render.encodeAtlasPng
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.model.thumbnails.DrawableThumbnailer

/*
 * Decides what a CMO3 export writes; the app layer picks the destination and writes the bytes.
 *
 * Pure counterpart to Moc3ExportPolicy so the origin branch (reconciling onto a retained graph vs.
 * synthesizing a fresh one) can be tested directly.
 */

/**
 * Lowers [edited] into a CMO3 for [document], reconciling onto a retained graph for CMO3-origin
 * documents or synthesizing a fresh graph for all other origins.
 *
 * The clock and container key are parameters so [Cmo3Conversion.freshCmo3] stays deterministic;
 * the caller reads the wall clock and mints the key.
 *
 * @param PuppetDocument document          The document being exported.
 * @param PuppetModel    edited            The model to write; see [exportedModelFor].
 * @param PuppetTextures effectiveTextures The session's page set; passing the document's own
 *                                         instance leaves the archive untouched.
 * @param String         modelName         The display name a synthesized skeleton records.
 * @param Long           nowMillis         The timestamp recorded by a synthesized image chain or a
 *                                         newly minted layer.
 * @param Int            obfuscateKey      The container XOR key; the editor mints one per save.
 * @param RasterImage?   modelThumbnail    The rest-pose thumbnail for the file's model icons, or
 *                                         null to leave them blank or unchanged.
 * @return PreparedCmo3Export The model to serialize plus its report.
 */
fun prepareCmo3Export(
	document: PuppetDocument,
	edited: PuppetModel,
	effectiveTextures: PuppetTextures,
	modelName: String,
	nowMillis: Long,
	obfuscateKey: Int,
	modelThumbnail: RasterImage? = null,
): PreparedCmo3Export =
	when (document) {
		// Reconcile onto a working copy read fresh from the untouched archive entry because
		// Cmo3Export.apply mutates in place with no rollback, leaving the open document intact.
		// Instance identity gates page patching: the session republishes document.textures at the
		// imported baseline and swaps in a new instance only when pages were recomposed.
		is Cmo3Document -> {
			val workingCopy = Cmo3.read(document.cmo3.archive)
			val recomposedPages =
				if (effectiveTextures !== document.textures) {
					effectiveTextures.atlases.map { page ->
						Cmo3PageImage(encodeAtlasPng(page), page.width, page.height)
					}
				} else {
					emptyList()
				}
			// Rasters are decoded uncached (safe off the UI thread) so reloaded tiles rewrite their
			// retained layers and added tiles mint new ones.
			val report =
				Cmo3Export.apply(
					edited,
					workingCopy,
					recomposedPages = recomposedPages,
					tileRasters = { tileId -> document.artRasters.decodeRaster(tileId)?.let { decoded -> RasterImage(decoded.width, decoded.height, decoded.rgba) } },
					nowMillis = nowMillis,
					modelThumbnail = modelThumbnail,
				)
			PreparedCmo3Export(workingCopy, report)
		}

		// Artwork and unsaved blank documents have no retained graph; synthesize a fresh one using
		// the document's own rasters so each tile writes its real layer.
		is ArtDocument, is BlankDocument -> {
			val result =
				Cmo3Conversion.freshCmo3(
					puppet = edited,
					pages = effectiveTextures.atlases.map { page -> Cmo3PageImage(encodeAtlasPng(page), page.width, page.height, decoded = page.asRasterImage()) },
					pageIndexByDrawableId = effectiveTextures.atlasIndexByDrawableId,
					modelName = modelName,
					nowMillis = nowMillis,
					obfuscateKey = obfuscateKey,
					tileRasters = { tileId -> document.artRasters.decodeRaster(tileId)?.let { decoded -> RasterImage(decoded.width, decoded.height, decoded.rgba) } },
					modelThumbnail = modelThumbnail,
				)
			PreparedCmo3Export(result.model, result.report)
		}

		// UMA files carry no CMO3 graph; synthesize a fresh one over conversionPagesFor using the
		// document's own rasters.
		is UmaDocument -> {
			val conversion = conversionPagesFor(document, edited, effectiveTextures)
			val result =
				Cmo3Conversion.freshCmo3(
					puppet = edited,
					pages = conversion.pages,
					pageIndexByDrawableId = conversion.pageIndexByDrawableId,
					modelName = modelName,
					nowMillis = nowMillis,
					obfuscateKey = obfuscateKey,
					tileRasters = { tileId -> document.artRasters.decodeRaster(tileId)?.let { decoded -> RasterImage(decoded.width, decoded.height, decoded.rgba) } },
					modelThumbnail = modelThumbnail,
				)
			PreparedCmo3Export(result.model, result.report)
		}

		// MOC3 documents have no retained graph; synthesize a fresh one from the retained atlas pages
		// and preserve baked skins via storedChains.
		is Moc3Document -> {
			val result =
				Cmo3Conversion.freshCmo3(
					puppet = edited,
					pages = conversionPagesFor(document),
					pageIndexByDrawableId = document.textures.atlasIndexByDrawableId,
					modelName = modelName,
					nowMillis = nowMillis,
					obfuscateKey = obfuscateKey,
					modelThumbnail = modelThumbnail,
					storedChains = document.storedChains,
				)
			PreparedCmo3Export(result.model, result.report)
		}
	}

/**
 * The encoded CMO3 an export writes, with the report of anything it could not represent.
 *
 * @property ByteArray    bytes  The whole `.cmo3` file.
 * @property ExportReport report The lowering's report.
 */
class RenderedCmo3Export(val bytes: ByteArray, val report: ExportReport)

/**
 * Renders [edited] into CMO3 bytes and the lowering report ([prepareCmo3Export]).
 *
 * Dropping the lowered model graph here lets PNG entries be collected before the caller writes
 * bytes.  Reads only immutable state and decodes rasters uncached, so it is safe off the UI thread.
 *
 * @param PuppetDocument document          The document being exported.
 * @param PuppetModel    edited            The model to write; see [exportedModelFor].
 * @param PuppetTextures effectiveTextures The session's page set, which the thumbnail and the pages come from.
 * @param String         modelName         The display name a synthesized skeleton records.
 * @param Long           nowMillis         The timestamp a synthesized image chain records.
 * @param Int            obfuscateKey      The container XOR key.
 * @return RenderedCmo3Export The file's bytes and the report.
 */
fun renderCmo3Export(
	document: PuppetDocument,
	edited: PuppetModel,
	effectiveTextures: PuppetTextures,
	modelName: String,
	nowMillis: Long,
	obfuscateKey: Int,
): RenderedCmo3Export {
	// Rest-pose composite over the exported pages; pure CPU, so Android writes model icons too.
	val modelThumbnail = DrawableThumbnailer(edited, effectiveTextures).modelRasterFor()
	val prepared = prepareCmo3Export(document, edited, effectiveTextures, modelName, nowMillis, obfuscateKey, modelThumbnail)

	return RenderedCmo3Export(Cmo3.write(prepared.model), prepared.report)
}

/**
 * Builds fresh-graph image-chain pages from [document]'s retained PNGs ([Moc3Document.pagePngs])
 * and decoded pixels.
 *
 * Uses the document's own atlas set rather than the session's so repacking added artwork cannot
 * desync pixels from the retained PNGs.
 *
 * @param Moc3Document document The MOC3-origin document being converted.
 * @return List The pages, in decoded page order.
 */
internal fun conversionPagesFor(document: Moc3Document): List<Cmo3PageImage> =
	document.pagePngs().mapIndexed { pageIndex, pngBytes ->
		val decoded = document.textures.atlases[pageIndex]
		Cmo3PageImage(pngBytes = pngBytes, width = decoded.width, height = decoded.height, decoded = decoded.asRasterImage())
	}

/**
 * The pages a fresh-graph synthesis builds its image chain from, and each drawable's page among them.
 *
 * @property List pages                 The pages, in the model's page order.
 * @property Map  pageIndexByDrawableId Each drawable id's page index into [pages].
 */
internal class ConversionPages(
	val pages: List<Cmo3PageImage>,
	val pageIndexByDrawableId: Map<String, Int>,
)

/**
 * Builds fresh-graph image-chain pages for a UMA document.
 *
 * Stored render pages are reused while the atlas remains at baseline, but CMO3 imports order
 * render images by loader encounter including unpacked drawables (docs/format/UMA.md §5.5).
 * [modelOrderPages] remaps them to model page order; derived page sets already use model order.
 *
 * @param UmaDocument    document          The document being exported.
 * @param PuppetModel    edited            The model being written.
 * @param PuppetTextures effectiveTextures The session's page set.
 * @return ConversionPages The pages and drawable-to-page map.
 */
internal fun conversionPagesFor(document: UmaDocument, edited: PuppetModel, effectiveTextures: PuppetTextures): ConversionPages {
	val stored = document.storedPages?.takeIf { pageSet -> effectiveTextures === document.textures && pageSet.pageBytes.size == effectiveTextures.atlases.size }
	val renderPages =
		effectiveTextures.atlases.mapIndexed { pageIndex, page ->
			Cmo3PageImage(stored?.pageBytes?.get(pageIndex) ?: encodeAtlasPng(page), page.width, page.height, decoded = page.asRasterImage())
		}

	if (stored == null) {
		return ConversionPages(renderPages, effectiveTextures.atlasIndexByDrawableId)
	}

	val derived by lazy { deriveAtlasTextures(edited, document.artRasters, effectiveTextures.premultipliedAlpha) }
	val resolved =
		modelOrderPages(edited, renderPages, effectiveTextures.atlasIndexByDrawableId) { modelPageIndex ->
			derived?.atlases?.getOrNull(modelPageIndex)?.let { page -> Cmo3PageImage(encodeAtlasPng(page), page.width, page.height, decoded = page.asRasterImage()) }
				?: run {
					UmamoLog.warn("CMO3 export: no image shows atlas page ${modelPageIndex + 1}, so it is written transparent")
					val modelPage = edited.atlas.pages[modelPageIndex]
					val blank = RasterImage(modelPage.width, modelPage.height, ByteArray(modelPage.width * modelPage.height * 4))
					Cmo3PageImage(PngCodec.write(blank), blank.width, blank.height, decoded = blank)
				}
		}

	return ConversionPages(resolved.pages, resolved.pageIndexByDrawableId)
}

/**
 * Wraps this decoded page's pixel buffer as a [RasterImage] without copying.
 *
 * @return RasterImage The page's pixels.
 */
private fun DecodedImage.asRasterImage(): RasterImage = RasterImage(width, height, rgba)