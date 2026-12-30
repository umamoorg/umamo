package org.umamo.interop.cmo3.export

import org.umamo.format.cmo3.model.custom.CImageResource
import org.umamo.format.cmo3.model.custom.CModelImage
import org.umamo.format.cmo3.model.custom.CModelSource
import org.umamo.format.cmo3.model.gen.CArtMeshSource
import org.umamo.format.cmo3.model.gen.CDrawableSourceSet
import org.umamo.format.cmo3.model.gen.CTextureAtlas
import org.umamo.format.cmo3.model.gen.CTextureInputExtension
import org.umamo.format.cmo3.model.gen.CTextureInput_ModelImage
import org.umamo.format.cmo3.model.gen.CTextureInput_TextureAtlasRegion
import org.umamo.format.cmo3.model.gen.CTextureManager
import org.umamo.format.cmo3.model.gen.GTexture2D
import org.umamo.format.cmo3.model.gen.ModelImageEntry
import org.umamo.format.cmo3.model.identity.Guid
import org.umamo.format.cmo3.model.type.CAffine
import org.umamo.interop.cmo3.Cmo3TextureFrames
import org.umamo.interop.cmo3.elementsOf
import org.umamo.interop.cmo3.idStrOf
import org.umamo.interop.cmo3.mutableGraphListOf
import org.umamo.interop.cmo3.uuidOf
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.composeAffine
import org.umamo.runtime.model.inversePlacementAffine
import org.umamo.runtime.model.lineageRoot
import org.umamo.runtime.model.placementAffine
import java.util.IdentityHashMap

/**
 * Reconciles the CMO3 atlas web (pages, entry membership, drawable texture references, and page
 * images) to match the edited model's packing in one all-or-nothing pass.
 *
 * Retained atlases are reused positionally in model page order (`_textureAtlases[i]`), with page
 * resources mutated in place to preserve resource identity for `storedUvsAddressPages` recovery.
 * Extra pages are minted; surplus pages are deleted after entries move out.  The layer web
 * ([Cmo3RetainedLayerWeb]) mints or rewrites tile art before pack-ins and moves run.  Validation
 * runs up front so any gap declines the entire reconcile without partial writes.
 */
internal class Cmo3AtlasWebLowering(private val context: Cmo3ExportContext) {
	private val target = context.target
	private val modelSource = context.modelSource
	private val baseline = context.baseline
	private val edited = context.edited
	private val tileRasters = context.tileRasters

	/**
	 * What the reconcile did.
	 *
	 * @property Boolean pagesRecomposed   True when the full web reconcile ran; the stale-page notices
	 *                                     key on it.
	 * @property Boolean pruneNeeded       True when graph structure was dropped, so the export must run
	 *                                     the shared-pool prune.
	 * @property Map     mintedBindings    A texture binding for every created drawable over a tile the
	 *                                     web now holds, by drawable id; the structural pass binds
	 *                                     such a drawable through it.
	 * @property Set     reconciledTileIds The lineage roots whose layer web was minted or rewritten,
	 *                                     so the tile lowering owes no metadata notice for them.
	 */
	class Result(
		val pagesRecomposed: Boolean,
		val pruneNeeded: Boolean,
		val mintedBindings: Map<String, Cmo3DrawableTextureBinding> = emptyMap(),
		val reconciledTileIds: Set<String> = emptySet(),
	) {
		companion object {
			/** The no-op outcome, with nothing touched and notices kept. */
			val Declined: Result = Result(pagesRecomposed = false, pruneNeeded = false)
		}
	}

	/** One drawable source whose region input must be rewritten for its tile's new placement. */
	private class RetargetCandidate(
		val source: CArtMeshSource,
		val region: CTextureInput_TextureAtlasRegion,
		val input: CAffine,
		val tileId: String,
	)

	/** One drawable source over a packed-IN tile, which gains a fresh region input. */
	private class PackInCandidate(
		val source: CArtMeshSource,
		val extension: CTextureInputExtension,
		val tileId: String,
	)

	/**
	 * Reconciles the atlas web onto [recomposedPages], or declines whole.
	 *
	 * @param List recomposedPages The pages composed for the edited model's packing, in its page order.
	 * @return Result Whether the reconcile ran, and whether it dropped structure.
	 */
	fun reconcile(recomposedPages: List<Cmo3PageImage>): Result {
		val plan = classify(recomposedPages) ?: return Result.Declined

		return plan.apply()
	}

	/**
	 * Validates the reconcile and gathers what its mutation steps need.  Any gap declines the whole
	 * reconcile, before anything is written.
	 *
	 * @param List recomposedPages The pages composed for the edited model's packing, in its page order.
	 * @return Plan? What the mutation steps need, or null to decline.
	 */
	private fun classify(recomposedPages: List<Cmo3PageImage>): Plan? {
		if (recomposedPages.isEmpty()) {
			return null
		}

		// CMO3: CModelSource field textureManager -> CTextureManager field _textureAtlases.
		val textureManager = modelSource.textureManager as? CTextureManager ?: return null
		val atlasList = mutableGraphListOf(textureManager._textureAtlases) ?: return null

		if (atlasList.any { member -> member !is CTextureAtlas }) {
			return null
		}

		val newPageCount = edited.atlas.pages.size

		// Pages match the edited model's inventory positionally.
		if (recomposedPages.size != newPageCount) {
			return null
		}

		// Every retained page the reuse step overwrites must hold an image to write into.
		for (pageIndex in 0 until minOf(atlasList.size, newPageCount)) {
			// CMO3: CTextureAtlas field cachedAtlasImage - the page's CImageResource, whose imageFileBuf
			// names its archive entry.
			val resource = (atlasList[pageIndex] as CTextureAtlas).cachedAtlasImage as? CImageResource ?: return null

			if (resource.imageFileBuf == null) {
				return null
			}
		}

		// Local copies extended by minted/moved tiles in the layer web below.
		val web = indexAtlasWeb(textureManager)
		val siteByTileId = web.siteByTileId
		val strayEntryAtlasIndices = web.strayEntryAtlasIndices
		val canvasAffineByTileId = HashMap(web.canvasAffineByTileId)
		val modelImageByTileId = HashMap<String, CModelImage>(web.modelImageByTileId)
		val retainedWeb = Cmo3RetainedLayerWeb(context, textureManager)

		// Classify every edited tile by its lineage root; any gap declines the whole reconcile.
		val baselinePlacementByTileId = baseline.atlas.tiles.associateBy({ tile -> tile.id.lineageRoot.raw }, { tile -> tile.placement })
		val editedTileIds = HashSet<String>()
		val changedPlacementByTileId = HashMap<String, Pair<AtlasPlacement?, AtlasPlacement>>()
		val boundTileIds = edited.drawables.mapNotNullTo(HashSet()) { drawable -> drawable.atlasTileId?.lineageRoot?.raw }
		val moves = ArrayList<Pair<AtlasEntrySite, AtlasPlacement>>()
		val packOuts = ArrayList<AtlasEntrySite>()
		val packInPlacementByTileId = LinkedHashMap<String, AtlasPlacement>()
		val rewriteJobs = ArrayList<Cmo3RetainedLayerWeb.RewriteJob>()
		val mintJobs = ArrayList<Cmo3RetainedLayerWeb.MintJob>()

		for (tile in edited.atlas.tiles) {
			val tileId = tile.id.lineageRoot.raw
			editedTileIds.add(tileId)
			val newPlacement = tile.placement
			val site = siteByTileId[tileId]
			val modelImage = modelImageByTileId[tileId]

			if (modelImage == null) {
				// No model image: the tile's art is minted when the document holds it.  An unplaced
				// tile with nothing to mint has nothing to reconcile either; a placed one must mint,
				// or its pack-in has no image to hang the entry on.
				val job = retainedWeb.mintJobFor(tile)

				if (job != null) {
					mintJobs.add(job)
					canvasAffineByTileId[tileId] = job.canvasAffine
				} else if (newPlacement != null) {
					return null
				}
			} else if (tile.replaces != null) {
				// For a reloaded tile, the root's layer takes the new art, and the canvas placement every
				// composition below reads is the refreshed row's origin.
				val job = retainedWeb.rewriteJobFor(tile, modelImage) ?: return null
				rewriteJobs.add(job)
				canvasAffineByTileId[tileId] = job.canvasAffine
			}

			if (newPlacement == null) {
				if (site != null) {
					// Decline a bound pack-out so no drawable is stranded without a page entry.
					if (tileId in boundTileIds) {
						return null
					}

					packOuts.add(site)
				}

				continue
			}

			if (site == null) {
				// Pack-in: a never-packed tile gaining a placement mints its entry and its bound
				// drawables' region inputs below - possible only when the tile's canvas placement
				// resolves (a minted tile's is the job's).
				if (canvasAffineByTileId[tileId] == null) {
					return null
				}

				if (newPlacement.pageIndex !in 0 until newPageCount || inversePlacementAffine(newPlacement) == null) {
					return null
				}

				packInPlacementByTileId[tileId] = newPlacement

				continue
			}

			if (newPlacement.pageIndex !in 0 until newPageCount) {
				return null
			}

			if (canvasAffineByTileId[tileId] == null || inversePlacementAffine(newPlacement) == null) {
				return null
			}

			val oldPlacement = baselinePlacementByTileId[tileId]

			if (oldPlacement != newPlacement) {
				changedPlacementByTileId[tileId] = oldPlacement to newPlacement
			}

			if (newPlacement.pageIndex != site.atlasIndex) {
				moves.add(site to newPlacement)
			}
		}

		// Entries the edited model does not track (stray, or a tile outside the edited set) stay
		// where they sit - which must survive the page-set reconcile.
		for (atlasIndex in strayEntryAtlasIndices) {
			if (atlasIndex >= newPageCount) {
				return null
			}
		}

		for ((tileId, site) in siteByTileId) {
			if (tileId !in editedTileIds && site.atlasIndex >= newPageCount) {
				return null
			}
		}

		// --- Gather the drawables to retarget: every source over a placement-changed tile. ---
		// CMO3: CDrawableSourceSet field _sources -> CArtMeshSource field _extensions ->
		// CTextureInputExtension field _textureInputs.
		val artMeshes =
			elementsOf((modelSource.drawableSourceSet as? CDrawableSourceSet)?._sources)
				.filterIsInstance<CArtMeshSource>()
		val editedDrawableIds = edited.drawables.mapTo(HashSet()) { drawable -> drawable.id.raw }
		val fileDrawableIds = HashSet<String>()
		val meshByDrawableId = HashMap<String, CArtMeshSource>()
		val candidates = ArrayList<RetargetCandidate>()
		val packInCandidates = ArrayList<PackInCandidate>()
		val existingTextureByAtlasIndex = HashMap<Int, GTexture2D>()

		for (mesh in artMeshes) {
			val drawableId = idStrOf(mesh.id) ?: continue
			fileDrawableIds.add(drawableId)
			val texture = mesh.texture as? GTexture2D

			if (texture != null) {
				// The page's shared texture, matched by resource identity.
				val sampled = texture.srcImageResource

				for ((atlasIndex, member) in atlasList.withIndex()) {
					if ((member as CTextureAtlas).cachedAtlasImage === sampled) {
						existingTextureByAtlasIndex.putIfAbsent(atlasIndex, texture)
					}
				}
			}

			if (drawableId !in editedDrawableIds) {
				// Pending deletion: the structural pass removes the source; nothing to retarget.
				continue
			}

			meshByDrawableId[drawableId] = mesh
			val extension =
				elementsOf(mesh._extensions).filterIsInstance<CTextureInputExtension>().firstOrNull() ?: continue
			val tileId =
				uuidOf(
					elementsOf(extension._textureInputs)
						.filterIsInstance<CTextureInput_ModelImage>()
						.firstOrNull()
						?._modelImageGuid,
				) ?: continue
			val region =
				elementsOf(extension._textureInputs)
					.filterIsInstance<CTextureInput_TextureAtlasRegion>()
					.firstOrNull()

			if (tileId in packInPlacementByTileId) {
				if (region != null) {
					// A region input over a tile with no entry is an inconsistent web; decline whole
					// rather than guess which half to trust.
					return null
				}

				packInCandidates.add(PackInCandidate(mesh, extension, tileId))

				continue
			}

			if (tileId !in changedPlacementByTileId) {
				continue
			}

			if (region == null) {
				// A bound drawable sampling its art directly while its tile's packing moved: the
				// re-derived page-frame coordinates have no region input to ride, so decline whole.
				return null
			}

			val input = region.inputImageLocalToCanvasTransform as? CAffine ?: return null
			candidates.add(RetargetCandidate(mesh, region, input, tileId))
		}

		// Every edited drawable already in the file over a packed-in tile must be matched here.
		for (tileId in packInPlacementByTileId.keys) {
			val editedBound = edited.drawables.count { drawable -> drawable.atlasTileId?.lineageRoot?.raw == tileId && drawable.id.raw in fileDrawableIds }
			val found = packInCandidates.count { candidate -> candidate.tileId == tileId }

			if (editedBound != found) {
				return null
			}
		}

		val reconciledTileIds = HashSet<String>()
		rewriteJobs.mapTo(reconciledTileIds) { job -> job.tileId }
		mintJobs.mapTo(reconciledTileIds) { job -> job.tileId }

		return Plan(
			recomposedPages = recomposedPages,
			atlasList = atlasList,
			newPageCount = newPageCount,
			siteByTileId = siteByTileId,
			canvasAffineByTileId = canvasAffineByTileId,
			modelImageByTileId = modelImageByTileId,
			retainedWeb = retainedWeb,
			changedPlacementByTileId = changedPlacementByTileId,
			moves = moves,
			packOuts = packOuts,
			packInPlacementByTileId = packInPlacementByTileId,
			rewriteJobs = rewriteJobs,
			mintJobs = mintJobs,
			meshByDrawableId = meshByDrawableId,
			candidates = candidates,
			packInCandidates = packInCandidates,
			existingTextureByAtlasIndex = existingTextureByAtlasIndex,
			fileDrawableIds = fileDrawableIds,
			reconciledTileIds = reconciledTileIds,
		)
	}

	/**
	 * What classification gathered for the mutation steps.  Only a reconcile that classification
	 * accepted has a plan, so only such a reconcile can run them.
	 *
	 * @property List                 recomposedPages             The pages composed for the edited model's packing, in its page order.
	 * @property MutableList          atlasList                   The texture manager's atlas list; model page i is atlas i.
	 * @property Int                  newPageCount                The edited model's page count.
	 * @property Map                  siteByTileId                Each tracked entry by its tile's lineage root, as the web stood before the reconcile.
	 * @property Map                  canvasAffineByTileId        Each tile's canvas placement, a minted tile's included.
	 * @property MutableMap           modelImageByTileId          Each tile's model image; the layer-web step adds the minted ones.
	 * @property Cmo3RetainedLayerWeb retainedWeb                 The layer writer the jobs run on.
	 * @property Map                  changedPlacementByTileId    The old and new placement of every tile whose placement changed.
	 * @property List                 moves                       Every entry whose tile moved to another page, with its new placement.
	 * @property List                 packOuts                    Every entry whose tile lost its placement.
	 * @property Map                  packInPlacementByTileId     The placement of every tile that gains its first entry.
	 * @property List                 rewriteJobs                 The layer rewrites for reloaded tiles.
	 * @property List                 mintJobs                    The layer mints for tiles with no model image.
	 * @property Map                  meshByDrawableId            Every edited drawable's source in the file, by id.
	 * @property List                 candidates                  Every drawable source whose region input follows its tile's new placement.
	 * @property List                 packInCandidates            Every drawable source over a packed-in tile.
	 * @property MutableMap           existingTextureByAtlasIndex Each page's shared texture, as the file's drawables sample it.
	 * @property Set                  fileDrawableIds             The id of every drawable the file holds.
	 * @property Set                  reconciledTileIds           The lineage roots whose layer web is minted or rewritten.
	 */
	private inner class Plan(
		val recomposedPages: List<Cmo3PageImage>,
		val atlasList: MutableList<Any?>,
		val newPageCount: Int,
		val siteByTileId: Map<String, AtlasEntrySite>,
		val canvasAffineByTileId: Map<String, FloatArray>,
		val modelImageByTileId: MutableMap<String, CModelImage>,
		val retainedWeb: Cmo3RetainedLayerWeb,
		val changedPlacementByTileId: Map<String, Pair<AtlasPlacement?, AtlasPlacement>>,
		val moves: List<Pair<AtlasEntrySite, AtlasPlacement>>,
		val packOuts: List<AtlasEntrySite>,
		val packInPlacementByTileId: Map<String, AtlasPlacement>,
		val rewriteJobs: List<Cmo3RetainedLayerWeb.RewriteJob>,
		val mintJobs: List<Cmo3RetainedLayerWeb.MintJob>,
		val meshByDrawableId: Map<String, CArtMeshSource>,
		val candidates: List<RetargetCandidate>,
		val packInCandidates: List<PackInCandidate>,
		val existingTextureByAtlasIndex: MutableMap<Int, GTexture2D>,
		val fileDrawableIds: Set<String>,
		val reconciledTileIds: Set<String>,
	) {
		/** Each placement-changed tile's entry transform as it stood before any step wrote. */
		private val oldEntryHalfByTileId = HashMap<String, FloatArray>()

		/** Each retarget candidate's region input as it stood before any step wrote. */
		private val oldInputByRegion = IdentityHashMap<CTextureInput_TextureAtlasRegion, FloatArray>()

		/** The shared texture of every page the mint step creates, by page index. */
		private val mintedTextureByAtlasIndex = HashMap<Int, GTexture2D>()

		/**
		 * Runs the mutation steps in order.  Classification validated everything they read, so none of
		 * them declines: anything impossible past this point is a caller bug.
		 *
		 * @return Result What the reconcile did.
		 */
		fun apply(): Result {
			val applied = writeLayerWeb()
			snapshotPreMutationValues()
			reuseRetainedPages()
			mintPages()
			rehomeEntries()
			removePackOuts()
			mintPackInEntries()
			val deletedAny = deleteSurplusAtlases()
			retargetRegionInputs()
			addPackInRegions()
			val mintedBindings = createdDrawableBindings()

			return Result(pagesRecomposed = true, pruneNeeded = deletedAny || packOuts.isNotEmpty() || applied.releasedCopy, mintedBindings = mintedBindings, reconciledTileIds = reconciledTileIds)
		}

		/**
		 * Rewrites and mints the layer web so every model image the later steps hang an entry on
		 * or compose against exists and holds the edited art.  A file-side drawable over reconciled
		 * art has its icons re-rendered, since they show the pixels that just changed.
		 *
		 * @return Cmo3RetainedLayerWeb.Applied What the layer web added, for the reconcile's maps.
		 */
		private fun writeLayerWeb(): Cmo3RetainedLayerWeb.Applied {
			val applied = retainedWeb.apply(rewriteJobs, mintJobs)
			modelImageByTileId.putAll(applied.modelImageByTileId)

			for (drawable in edited.drawables) {
				val mesh = meshByDrawableId[drawable.id.raw] ?: continue
				val editedTileId = drawable.atlasTileId ?: continue

				if (editedTileId.lineageRoot.raw !in reconciledTileIds) {
					continue
				}

				val raster = tileRasters(editedTileId) ?: continue
				retainedWeb.icons.replaceDrawableIcons(mesh, raster, Cmo3Icons.artUvsOf(edited, drawable))
			}

			return applied
		}

		/**
		 * Snapshots, so every rewrite reads pre-mutation values regardless of sharing.
		 */
		private fun snapshotPreMutationValues() {
			for (tileId in changedPlacementByTileId.keys) {
				val entryHalf = siteByTileId.getValue(tileId).entry.atlasLocalToCanvasTransform as? CAffine ?: continue
				oldEntryHalfByTileId[tileId] = entryHalf.toAffineArray()
			}

			for (candidate in candidates) {
				oldInputByRegion.getOrPut(candidate.region) { candidate.input.toAffineArray() }
			}
		}

		/**
		 * Reuses retained pages in model order, mutating resources in place to preserve identity
		 * for `storedUvsAddressPages` recovery.
		 */
		private fun reuseRetainedPages() {
			val retainedCount = minOf(atlasList.size, newPageCount)

			for (pageIndex in 0 until retainedCount) {
				val atlas = atlasList[pageIndex] as CTextureAtlas
				val page = recomposedPages[pageIndex]
				// CMO3: CTextureAtlas field cachedAtlasImage - the page's CImageResource, which classification
				// checked holds an archive entry.
				val resource = atlas.cachedAtlasImage as CImageResource
				target.replaceLayerPng(resource, page.pngBytes)

				if (resource.width != page.width || resource.height != page.height) {
					// CMO3: CImageResource fields width / height - corpus-verified to equal the decoded PNG's.
					resource.width = page.width
					resource.height = page.height
					// CMO3: CTextureAtlas fields width / height - the page extent the reader trusts.
					atlas.width = page.width
					atlas.height = page.height
					// CMO3: CTextureAtlas field cachedImageManager - rebuilt for the updated dimensions.
					atlas.cachedImageManager = Cmo3PageWeb.paddedCacheManager(resource, page.width, page.height)
				}
			}
		}

		/**
		 * Mint pages past the retained count, with the fresh conversion's own builders.
		 */
		private fun mintPages() {
			for (pageIndex in atlasList.size until newPageCount) {
				val page = recomposedPages[pageIndex]
				val path = target.nextImageFileBufPath()
				val resource = Cmo3PageWeb.pageImageResource(path, page.width, page.height, page.pngBytes.size)
				target.addLayerPng(resource, page.pngBytes)
				val atlas = Cmo3PageWeb.pageAtlas(pageIndex, page.width, page.height, resource)
				atlasList.add(atlas)
				mintedTextureByAtlasIndex[pageIndex] = Cmo3PageWeb.pageTexture(atlas.name, resource)
			}
		}

		/**
		 * Re-home every cross-page entry: list membership plus the owning-page back-reference.
		 */
		private fun rehomeEntries() {
			for ((site, newPlacement) in moves) {
				val destination = atlasList[newPlacement.pageIndex] as CTextureAtlas
				mutableGraphListOf(site.atlas.modelImages)?.remove(site.entry)
				mutableGraphListOf(destination.modelImages)?.add(site.entry)
				// CMO3: ModelImageEntry field atlas - the owning-page back-reference.
				site.entry.atlas = destination
			}
		}

		/**
		 * Removes packed-out entries from their pages (import reads placement=null from entry absence);
		 * the tile's CModelImage web stays - the art inventory is untouched.
		 */
		private fun removePackOuts() {
			for (site in packOuts) {
				mutableGraphListOf(site.atlas.modelImages)?.remove(site.entry)
			}
		}

		/**
		 * The page's shared texture, for every drawable that samples the page from here on.
		 *
		 * @param Int pageIndex The atlas page's index.
		 * @return GTexture2D The texture, built on first use for a page nothing has sampled.
		 */
		fun pageTextureFor(pageIndex: Int): GTexture2D {
			mintedTextureByAtlasIndex[pageIndex]?.let { minted -> return minted }

			return existingTextureByAtlasIndex.getOrPut(pageIndex) {
				// No drawable ever sampled this retained page; give it the shared texture the fresh
				// path would have built.
				val atlas = atlasList[pageIndex] as CTextureAtlas
				Cmo3PageWeb.pageTexture(atlas.name, atlas.cachedAtlasImage as CImageResource)
			}
		}

		/**
		 * Mints entries for pack-in tiles using the same transform math as atlas-tile lowering.
		 */
		private fun mintPackInEntries() {
			for ((tileId, newPlacement) in packInPlacementByTileId) {
				val destination = atlasList[newPlacement.pageIndex] as CTextureAtlas
				val modelImage = modelImageByTileId.getValue(tileId)
				val canvasAffine = canvasAffineByTileId.getValue(tileId)
				val entryHalf =
					checkNotNull(atlasLocalToCanvasFor(canvasAffine, newPlacement)) {
						"pack-in tile '$tileId' lost its composition after validation"
					}
				val entry =
					Cmo3PageWeb.packedEntry(
						atlas = destination,
						modelImageGuid = modelImage.guid,
						atlasLocalToCanvas = entryHalf,
						placement = newPlacement,
					)
				mutableGraphListOf(destination.modelImages)?.add(entry)
			}
		}

		/**
		 * Delete retained atlases past the edited count, highest first.  Validation moved or
		 * removed every tracked entry; a leftover here is a validation bug, not document state.
		 *
		 * @return Boolean True when an atlas was deleted.
		 */
		private fun deleteSurplusAtlases(): Boolean {
			var deletedAny = false

			for (pageIndex in atlasList.size - 1 downTo newPageCount) {
				val atlas = atlasList[pageIndex] as CTextureAtlas
				check(elementsOf(atlas.modelImages).filterIsInstance<ModelImageEntry>().isEmpty()) {
					"atlas $pageIndex still holds entries after the membership reconcile"
				}
				(atlas.cachedAtlasImage as? CImageResource)?.let { resource -> target.removeLayerPng(resource) }
				atlasList.removeAt(pageIndex)
				deletedAny = true
			}

			return deletedAny
		}

		/**
		 * Retarget every candidate from the snapshots.
		 */
		private fun retargetRegionInputs() {
			for (candidate in candidates) {
				val (oldPlacement, newPlacement) = changedPlacementByTileId.getValue(candidate.tileId)
				val site = siteByTileId.getValue(candidate.tileId)

				if (newPlacement.pageIndex != site.atlasIndex) {
					val destination = atlasList[newPlacement.pageIndex] as CTextureAtlas
					// CMO3: CArtMeshSource field texture - the page's shared GTexture2D.
					candidate.source.texture = pageTextureFor(newPlacement.pageIndex)
					// CMO3: CTextureInput_TextureAtlasRegion field textureAtlasGuid - repointed at the
					// destination atlas's own guid object (the official files' shared-ref shape).
					candidate.region.textureAtlasGuid = destination.guid
				}

				val canvasAffine = canvasAffineByTileId.getValue(candidate.tileId)
				val snapshotInput = oldInputByRegion.getValue(candidate.region)
				val entryOldHalf = oldEntryHalfByTileId[candidate.tileId]
				// CMO3: CTextureInput_TextureAtlasRegion field inputImageLocalToCanvasTransform - the
				// PAGE-pixels-to-canvas placement the editor inverts for its mesh-over-patch views.  The
				// corpus keeps it equal to the entry's atlasLocalToCanvasTransform, so when the old input
				// matched the entry's old half it is written through the same shared math the entry pair
				// takes (bit-identical); a drawable carrying its own placement (a shared tile sampled
				// from two spots) keeps its own via the exact re-fit oldInput
				// composed-with P_old composed-with P_new-inverse.
				val newInput =
					if (entryOldHalf != null && snapshotInput.contentEquals(entryOldHalf)) {
						atlasLocalToCanvasFor(canvasAffine, newPlacement)
					} else if (oldPlacement != null) {
						inversePlacementAffine(newPlacement)?.let { inverseNew ->
							composeAffine(composeAffine(snapshotInput, placementAffine(oldPlacement)), inverseNew)
						}
					} else {
						atlasLocalToCanvasFor(canvasAffine, newPlacement)
					}
				checkNotNull(newInput) { "tile '${candidate.tileId}' lost its input re-fit after validation" }
				candidate.input.setFromAffineArray(newInput)
			}
		}

		/**
		 * Adds a fresh region input to the existing extension for each pack-in drawable and sets
		 * the page's shared texture.  Runs before drawable lowering so [Cmo3TextureFrames.storedUvsOf]
		 * writes page-frame coordinates.
		 */
		private fun addPackInRegions() {
			for (candidate in packInCandidates) {
				val newPlacement = packInPlacementByTileId.getValue(candidate.tileId)
				val destination = atlasList[newPlacement.pageIndex] as CTextureAtlas
				val inputAffine =
					checkNotNull(atlasLocalToCanvasFor(canvasAffineByTileId.getValue(candidate.tileId), newPlacement)) {
						"pack-in tile '${candidate.tileId}' lost its input re-fit after validation"
					}
				// CMO3: CArtMeshSource field texture - the page's shared GTexture2D.
				candidate.source.texture = pageTextureFor(newPlacement.pageIndex)
				val region = atlasRegionInput(candidate.extension, destination.guid, affineOf(inputAffine))
				mutableGraphListOf(candidate.extension._textureInputs)?.add(region)

				if (!edited.rendersFromSourceLayers) {
					// CMO3: CTextureInputExtension field currentTextureInputData - which input the
					// document's display mode samples.
					candidate.extension.currentTextureInputData = region
				}
			}
		}

		/**
		 * Builds bindings for every drawable the file does not hold yet whose tile
		 * has a model image and a placement gets the page's shared texture, the page's atlas, the
		 * model image, the entry's transform as its region input, and its own icons over its patch -
		 * the official relation, and the shape the fresh web hands the structural pass for the same
		 * drawable.
		 *
		 * @return Map Each created drawable's binding, by drawable id.
		 */
		private fun createdDrawableBindings(): Map<String, Cmo3DrawableTextureBinding> {
			val editedPlacementByTileId = edited.atlas.tiles.associateBy({ tile -> tile.id.lineageRoot.raw }, { tile -> tile.placement })
			val mintedBindings = HashMap<String, Cmo3DrawableTextureBinding>()

			for (drawable in edited.drawables) {
				if (drawable.id.raw in fileDrawableIds) {
					continue
				}

				val editedTileId = drawable.atlasTileId ?: continue
				val tileId = editedTileId.lineageRoot.raw
				val placement = editedPlacementByTileId[tileId] ?: continue
				val modelImage = modelImageByTileId[tileId] ?: continue
				val canvasAffine = canvasAffineByTileId[tileId] ?: continue
				val entryHalf = atlasLocalToCanvasFor(canvasAffine, placement) ?: continue
				val destination = atlasList.getOrNull(placement.pageIndex) as? CTextureAtlas ?: continue
				val icons = tileRasters(editedTileId)?.let { raster -> retainedWeb.icons.drawableIcons(raster, Cmo3Icons.artUvsOf(edited, drawable)) }
				mintedBindings[drawable.id.raw] =
					Cmo3DrawableTextureBinding(
						pageTextureFor(placement.pageIndex),
						destination.guid as Guid,
						modelImage.guid as Guid,
						affineOf(entryHalf),
						icon32 = icons?.first,
						icon16 = icons?.second,
					)
			}

			return mintedBindings
		}
	}
}