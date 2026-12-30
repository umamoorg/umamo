package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.Cmo3
import org.umamo.format.cmo3.Cmo3Model
import org.umamo.format.cmo3.model.custom.CImageResource
import org.umamo.format.cmo3.model.custom.CModelImage
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CModelImageGroup
import org.umamo.format.cmo3.model.gen.CTextureAtlas
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.format.raster.RasterImage
import org.umamo.interop.ExportEntityCategory
import org.umamo.interop.ExportNotice
import org.umamo.interop.ExportNoticeReason
import org.umamo.interop.ExportReport
import org.umamo.interop.cmo3.elementsOf
import org.umamo.interop.cmo3TargetVersionNo
import org.umamo.interop.skinning.StoredChains
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.materializedParameterTree
import kotlin.math.roundToInt

/**
 * Converts a puppet with no retained CMO3 graph (MOC3-origin or artwork-origin) into a fresh
 * Cmo3Model by synthesizing a blank skeleton and image chain, round-tripping through [Cmo3.read],
 * and reconciling the puppet onto the empty baseline.  Stateless; the caller writes the result
 * with [Cmo3.write].
 *
 * Artwork-origin documents write their source art layers via [Cmo3SourceLayerWeb], matching the
 * official Cubism Editor's PSD import shape.  MOC3-origin documents have only packed pages, so
 * [Cmo3PageCropWeb] slices drawables back out of the atlas and the report leads with
 * `MissingSourceArt`.
 *
 * Known issue at scale: modelF (~850 MB, several hundred layers) OOMs the official editor when
 * switching back to texture-atlas mode.  Peak memory tracks total emitted crop area rather than
 * page size.
 */
public object Cmo3Conversion {
	/**
	 * The conversion outcome containing the fresh model, the reconcile report, and the encoded puppet (after
	 * twin co-location and parameter-tree materialization).  Compare re-imports against [puppet].
	 */
	public class Result(
		public val model: Cmo3Model,
		public val report: ExportReport,
		public val puppet: PuppetModel,
	)

	/**
	 * Builds a fresh CMO3 for [puppet].
	 *
	 * @param PuppetModel  puppet                The model to convert (the session's current state).
	 * @param List         pages                 The atlas pages, in model3 texture order - which for a model with placed
	 *                                           tiles must be the model's own page order, since a placed tile's entry
	 *                                           lands on the page its placement counts (see Cmo3ConversionPages.kt).
	 * @param Map          pageIndexByDrawableId Each drawable id's atlas page index; a drawable
	 *                                           missing here cannot bind a texture and surfaces as a notice.
	 * @param String       modelName             The document display name the skeleton records.
	 * @param Long         nowMillis             The wall-clock import timestamp the image chain records.
	 * @param Int          obfuscateKey          The container XOR key; the editor mints one per save.
	 * @param Function     tileRasters           The document's own pixels for a tile, or null when it holds
	 *                                           none; a tile with a raster and an inventory row writes its real
	 *                                           layer, every other drawable takes the crop stand-in.  A
	 *                                           MOC3-origin document has no tiles and passes nothing.
	 * @param RasterImage  modelThumbnail        The model's rest-pose thumbnail the three model icons fit,
	 *                                           or null for the blank icons the editor writes for a model it
	 *                                           never rendered.
	 * @param StoredChains storedChains          The file [puppet]'s skins were merged from, a MOC3's, so each
	 *                                           is written back as the segments, glue, and part that file holds;
	 *                                           null writes each skin as the Skinning command would.
	 * @return Result The fresh model plus the reconcile report.
	 */
	public fun freshCmo3(
		puppet: PuppetModel,
		pages: List<Cmo3PageImage>,
		pageIndexByDrawableId: Map<String, Int>,
		modelName: String,
		nowMillis: Long,
		obfuscateKey: Int,
		tileRasters: (AtlasTileId) -> RasterImage? = { null },
		modelThumbnail: RasterImage? = null,
		storedChains: StoredChains? = null,
	): Result {
		// Drawables whose tile has a raster and inventory row write real layers and skip the crop and
		// twin co-location paths.
		val sourceImages = Cmo3SourceLayerWeb.inputsOf(puppet, tileRasters)
		val realDrawableIds = sourceImages.flatMapTo(HashSet()) { image -> image.layers.flatMap { layer -> layer.drawableIds } }
		val cropPageIndexByDrawableId = pageIndexOfEachDrawable(puppet, pageIndexByDrawableId).filterKeys { drawableId -> drawableId !in realDrawableIds }
		// Baked twins (one atlas slot, several canvas placements) are unrepresentable in the
		// model-image web; assign each extra placement the representative's canvas mesh.
		val colocatedPuppet = Cmo3TwinColocation.colocate(puppet, pages, cropPageIndexByDrawableId).puppet
		// A group-less model's flat parameter list must be materialized as root children so CMO3
		// lowering writes them into the root parameter group.
		val effectivePuppet = colocatedPuppet.copy(parameterTree = colocatedPuppet.materializedParameterTree())
		val skeleton =
			Cmo3SkeletonBuilder.buildBlank(
				modelName = modelName,
				canvasWidth = effectivePuppet.canvasWidth.roundToInt(),
				canvasHeight = effectivePuppet.canvasHeight.roundToInt(),
				targetVersionNo = effectivePuppet.runtimeTarget.cmo3TargetVersionNo(),
				modelThumbnail = modelThumbnail,
			)
		// mesh.positions must be canvas-frame here; callers converting a raw Moc3Import puppet must
		// run :render's restMeshesToCanvasSpace first.
		val regionsByPage = List(pages.size) { ArrayList<Cmo3ImageChainBuilder.DrawableRegion>() }

		for (drawable in effectivePuppet.drawables) {
			val pageIndex = cropPageIndexByDrawableId[drawable.id.raw] ?: continue
			val mesh = drawable.mesh ?: continue
			regionsByPage.getOrNull(pageIndex)?.add(
				Cmo3ImageChainBuilder.DrawableRegion(drawable.id.raw, mesh.uvs, mesh.positions, mesh.indices),
			)
		}

		val chain =
			Cmo3ImageChainBuilder.populate(
				skeleton.root,
				pages,
				regionsByPage,
				nowMillis,
				fromSourceLayers = effectivePuppet.rendersFromSourceLayers,
				sourceImages = sourceImages,
			)
		val model =
			Cmo3.read(
				Cmo3FreshFile.assemble(
					skeleton.root,
					skeleton.iconEntries + chain.pngEntries,
					obfuscateKey,
				),
			)
		rebindImageResources(chain, model)
		val bindings = HashMap<String, Cmo3DrawableTextureBinding>()

		for (drawable in effectivePuppet.drawables) {
			// A real-layer drawable has its own binding; a crop-path drawable its own or its page's.
			val binding =
				chain.bindingByDrawableId[drawable.id.raw]
					?: cropPageIndexByDrawableId[drawable.id.raw]?.let { pageIndex -> chain.pageFallbackBindings.getOrNull(pageIndex) }
			binding?.let { resolved -> bindings[drawable.id.raw] = resolved }
		}

		// A skinned drawable goes in whole: one region and one binding, which the reconcile hands to each mesh it
		// cuts the drawable into.
		val report = Cmo3Export.apply(effectivePuppet, model, bindings, storedChains = storedChains)
		// Lead with MissingSourceArt when any drawable did not come from a real layer.
		val everyDrawableIsReal = sourceImages.isNotEmpty() && effectivePuppet.drawables.all { drawable -> drawable.id.raw in realDrawableIds }
		val leading = ArrayList<ExportNotice>()

		if (!everyDrawableIsReal) {
			leading.add(ExportNotice.MissingSourceArt(pages.size))
		}

		// Report tiles whose source binding could not be honored and crossed as standalone images.
		val sourceNameById = puppet.sources.associate { source -> source.id to source.name }
		val unresolvedBindings =
			sourceImages.mapNotNull { image ->
				val ref = image.unresolvedBinding ?: return@mapNotNull null
				ExportNotice.UnsupportedChange(
					ExportEntityCategory.Document,
					image.name,
					ExportNoticeReason.SourceLayerBindingNotInExport(sourceNameById[ref.sourceId] ?: ref.sourceId.raw, ref.layerKey),
				)
			}

		return Result(model, report.copy(notices = leading + unresolvedBindings + report.notices), effectivePuppet)
	}

	/**
	 * Resolves each drawable's atlas page, falling back to [Drawable.textureSourceId] when the
	 * drawable is absent from [pageIndexByDrawableId] (e.g., a merged chain keyed by its first
	 * segment, MOC3 §5.6).
	 *
	 * @param PuppetModel puppet                The model to convert.
	 * @param Map         pageIndexByDrawableId Each drawable ID's atlas page index, as the page set knows them.
	 * @return Map<String, Int> The page of each of the puppet's drawables that has one, by its own ID.
	 */
	private fun pageIndexOfEachDrawable(puppet: PuppetModel, pageIndexByDrawableId: Map<String, Int>): Map<String, Int> {
		val heldIds = puppet.drawables.mapTo(HashSet()) { drawable -> drawable.id }
		val keyedThroughTheFile = puppet.drawables.filter { drawable -> drawable.id.raw !in pageIndexByDrawableId && drawable.textureSourceId?.let { sourceId -> sourceId !in heldIds } == true }

		if (keyedThroughTheFile.isEmpty()) {
			return pageIndexByDrawableId
		}

		val resolved = HashMap(pageIndexByDrawableId)

		for (drawable in keyedThroughTheFile) {
			pageIndexByDrawableId[checkNotNull(drawable.textureSourceId).raw]?.let { pageIndex -> resolved[drawable.id.raw] = pageIndex }
		}

		return resolved
	}

	/**
	 * Re-points textures built over the pre-serialization skeleton at the re-read graph's own
	 * [CImageResource] instances.
	 *
	 * Identity matters because CImageResource has no value equality: page-frame and model-image
	 * classification check reference identity against the atlas's `cachedAtlasImage` and the model
	 * image's `_filteredImage` (docs/format/CMO3.md §6).
	 *
	 * @param Cmo3ImageChainBuilder.BuiltImageChain chain The image chain built over the skeleton.
	 * @param Cmo3Model                             model The model read back out of the assembled bytes.
	 */
	internal fun rebindImageResources(chain: Cmo3ImageChainBuilder.BuiltImageChain, model: Cmo3Model) {
		// CMO3: CModelSource field textureManager -> CTextureManager field _textureAtlases ->
		// CTextureAtlas field cachedAtlasImage - the page's own pixels.
		val textureManager = (model.root as? CModelSource)?.textureManager as? CTextureManager ?: return
		val pageResourceByPath = HashMap<String, CImageResource>()

		for (atlas in elementsOf(textureManager._textureAtlases).filterIsInstance<CTextureAtlas>()) {
			val pageResource = atlas.cachedAtlasImage as? CImageResource ?: continue
			pageResource.imageFileBuf?.archivePath?.let { path -> pageResourceByPath[path] = pageResource }
		}

		// One texture per page, shared by every binding on it, so the page fallbacks reach them all.
		for (binding in chain.pageFallbackBindings) {
			val path = (binding.texture.srcImageResource as? CImageResource)?.imageFileBuf?.archivePath ?: continue
			pageResourceByPath[path]?.let { pageResource -> binding.texture.srcImageResource = pageResource }
		}

		if (chain.rasterTextures.isEmpty()) {
			return
		}

		// CMO3: CTextureManager field _modelImageGroups -> CModelImageGroup field _modelImages -> CModelImage
		// field _filteredImage - the raster an unpacked drawable samples.
		val rasterByPath = HashMap<String, CImageResource>()

		for (group in elementsOf(textureManager._modelImageGroups).filterIsInstance<CModelImageGroup>()) {
			for (modelImage in elementsOf(group._modelImages).filterIsInstance<CModelImage>()) {
				val raster = modelImage._filteredImage as? CImageResource ?: continue
				raster.imageFileBuf?.archivePath?.let { path -> rasterByPath[path] = raster }
			}
		}

		for (texture in chain.rasterTextures) {
			val path = (texture.srcImageResource as? CImageResource)?.imageFileBuf?.archivePath ?: continue
			rasterByPath[path]?.let { raster -> texture.srcImageResource = raster }
		}
	}
}