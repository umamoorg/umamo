package org.umamo.reimport

import org.umamo.format.art.LayerRaster
import org.umamo.format.art.SourceArt
import org.umamo.format.art.SourceLayer
import org.umamo.format.art.SourceLayerKind
import org.umamo.format.art.alphaChannel
import org.umamo.format.art.analyzeAlpha
import org.umamo.format.art.hasPixelsOf
import org.umamo.format.art.isFullyTransparent
import org.umamo.interop.art.ArtSourceDescriptor
import org.umamo.interop.art.BirthResolution
import org.umamo.interop.art.PendingBirth
import org.umamo.interop.art.SourceArtAdditions
import org.umamo.interop.art.SourceArtImport
import org.umamo.interop.art.SourceArtImportNotice
import org.umamo.interop.art.SourceArtImportOptions
import org.umamo.interop.art.mesh.meshCoversOpaquePixels
import org.umamo.interop.art.standsForOtherPixels
import org.umamo.runtime.model.ArtFrame
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ArtSourceLayer
import org.umamo.runtime.model.ArtworkReload
import org.umamo.runtime.model.AtlasTile
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.ReplacedTile
import org.umamo.runtime.model.SourceLayerRef
import org.umamo.runtime.model.applyAffine
import org.umamo.runtime.model.artLayerOf
import org.umamo.runtime.model.artUvCarryAffine
import org.umamo.runtime.model.isUntouchedBirthQuad
import org.umamo.runtime.model.reloadTileId
import org.umamo.runtime.model.storedToArtAffineForTile

/*
 * Plans non-destructive artwork reloads by turning matched and added layers into an [ArtworkReload]
 * delta plus new tile rasters.  Pure over the model, incoming art, and an old-raster lookup callback.
 *
 * Rules:
 * - Lost layers without a confident match keep their tiles and are flagged for review.
 * - Existing drawable positions are preserved; only untouched birth quads with no parent deformer and
 *   no skin are re-born when they represent the entire tile (single user or identical twin quads).
 *   All other meshes (including split-layer pieces) keep their vertices with UVs shifted into the new
 *   art frame so each vertex samples the same canvas pixel (matching Cubism re-import behavior).
 * - A fresh, untouched drawable is retired only when its layer is claimed by a lost binding and the
 *   caller explicitly lists it for retirement.
 * - Visibility follows the source layer's eye toggle only while the drawable still matches the last
 *   recorded layer visibility; manual outliner toggles are preserved.
 */

/**
 * Planned reload result containing the model delta, new tile rasters, reconcile report, notices,
 * below-threshold match proposals, and pending Automatic birth meshes.
 *
 * @property ArtworkReload   reload        The model delta.
 * @property Map             rasterByTile  Each new tile's pixels, keyed by its new id.
 * @property ReconcileReport report        The reconcile classification, including review items.
 * @property List            notices       Import/reload notices in document order.
 * @property Map             leftovers     Lost bindings whose best candidate fell below the match threshold,
 *                                         keyed by lost layer key (scored before minting).
 * @property List            pendingBirths Added drawables awaiting Automatic birth meshing via [withBirths];
 *                                         empty in Quad mode.
 */
class ReloadPlan(
	val reload: ArtworkReload,
	val rasterByTile: Map<AtlasTileId, LayerRaster>,
	val report: ReconcileReport,
	val notices: List<SourceArtImportNotice>,
	val leftovers: Map<String, LayerMatch> = emptyMap(),
	val pendingBirths: List<PendingBirth> = emptyList(),
) {
	/**
	 * Applies [resolution] to [pendingBirths], returning a plan with resolved meshes or notices and no
	 * pending births.
	 *
	 * @param BirthResolution resolution The outcome of every pending birth.
	 * @return ReloadPlan The plan with no births pending.
	 */
	fun withBirths(resolution: BirthResolution): ReloadPlan {
		val additions = reload.additions

		if (pendingBirths.isEmpty() || additions == null) {
			return this
		}

		val born = SourceArtAdditions(additions, rasterByTile, emptyList(), pendingBirths).withBirths(resolution)

		return ReloadPlan(reload.copy(additions = born.additions), rasterByTile, report, notices + born.notices, leftovers)
	}
}

/** One tile's replacement and everything that came with it. */
private class TileReplacement(
	val replaced: ReplacedTile,
	val raster: LayerRaster,
	val meshes: Map<DrawableId, DrawableMesh>,
	val outgrown: List<DrawableId>,
)

/** Plans artwork reloads, automatic or accepted matches, and single-tile relinks. */
object ArtworkReloadPlanner {
	/**
	 * Plans reloading [sourceId] from [art] into [model]: replaces changed bound tiles, rebinds confident
	 * matches for lost layers, and mints unbound layers.  Returns null if [sourceId] is unknown or nothing
	 * changed.
	 *
	 * @param PuppetModel            model          The model the plan applies to.
	 * @param ArtSourceId            sourceId       The listed file being re-read.
	 * @param SourceArt              art            The file as just read.
	 * @param SourceArtImportOptions options        Import threshold and margin for re-born quads and added layers.
	 * @param Function               oldRasterOf    Lookup for a tile id's previous pixels, or null if unavailable.
	 * @param String?                contentHash    Whole-file content hash recorded on the refreshed source; null keeps the existing value.
	 * @param ArtSourceDescriptor?   replacement    New file descriptor for Replace Artwork; null reloads the existing file.
	 * @param List<ArtSourceLayer>   inventory      Precomputed inventory of [art]; computed if omitted.
	 * @param Long?                  lastModified   File modification time recorded on the refreshed source; null keeps the existing value.
	 * @param Float                  matchThreshold Confidence threshold (0..1 inclusive) for auto-rebinding lost layers.
	 * @param LayerMatcher           matcher        Matcher ranking candidates for lost bindings.
	 * @return ReloadPlan? The plan, or null when there is nothing to commit.
	 */
	fun plan(
		model: PuppetModel,
		sourceId: ArtSourceId,
		art: SourceArt,
		options: SourceArtImportOptions,
		oldRasterOf: (AtlasTileId) -> LayerRaster?,
		contentHash: String? = null,
		replacement: ArtSourceDescriptor? = null,
		inventory: List<ArtSourceLayer> = SourceArtImport.inventoryOf(art),
		lastModified: Long? = null,
		matchThreshold: Float = InventoryLayerMatcher.DEFAULT_THRESHOLD,
		matcher: LayerMatcher = InventoryLayerMatcher,
	): ReloadPlan? {
		val source = model.sources.firstOrNull { candidate -> candidate.id == sourceId } ?: return null
		val layersByKey = rasterLayersByKey(art)
		val boundTiles = model.atlas.tiles.filter { tile -> tile.source?.sourceId == sourceId }
		val keyReport = KeyReconciler.reconcile(boundTiles.mapNotNull { tile -> tile.source }, art)
		// Match lost/erased bindings before minting so re-created layers keep existing rig work.
		val suggestions = suggestionsAgainstRead(model, sourceId, inventory, oldRasterOf, { key -> layersByKey[key]?.raster }, matcher)
		val accepted = confidentMatches(suggestions, matchThreshold)
		// Ignored layers stay excluded across reloads.
		val ignoredKeys = source.layers.filter { row -> row.ignored }.mapTo(HashSet()) { row -> row.key }

		/**
		 * Returns the accepted [ReconcileResult.Rebound] for [binding], or null.
		 *
		 * @param SourceLayerRef binding The binding whose layer is gone.
		 * @return ReconcileResult.Rebound? The rebind, or null when no candidate was accepted.
		 */
		fun reboundFor(binding: SourceLayerRef): ReconcileResult.Rebound? {
			val candidateKey = accepted[binding.layerKey] ?: return null

			return ReconcileResult.Rebound(binding, candidateKey, suggestions.getValue(binding.layerKey).score)
		}
		val report =
			ReconcileReport(
				keyReport.results.mapNotNull { result ->
					when (result) {
						is ReconcileResult.Matched -> {
							reboundFor(result.binding) ?: result
						}

						is ReconcileResult.NeedsReview -> {
							reboundFor(result.binding) ?: if (replacement != null) result.copy(reason = ReviewReason.SourceReplaced) else result
						}

						is ReconcileResult.Added -> {
							result.takeIf { added -> added.layerKey !in accepted.values && added.layerKey !in ignoredKeys }
						}

						is ReconcileResult.Rebound -> {
							result
						}
					}
				},
			)
		val oldInventoryByKey = source.layers.associateBy { layer -> layer.key }
		val taken = model.atlas.tiles.mapTo(HashSet()) { tile -> tile.id }
		val replaced = ArrayList<ReplacedTile>()
		val meshes = LinkedHashMap<DrawableId, DrawableMesh>()
		val outgrown = ArrayList<DrawableId>()
		val rasters = LinkedHashMap<AtlasTileId, LayerRaster>()
		val notices = ArrayList<SourceArtImportNotice>()
		val emptied = ArrayList<ReconcileResult>()
		val visibility = LinkedHashMap<DrawableId, Boolean>()

		for (tile in boundTiles) {
			val ref = tile.source ?: continue
			val candidateKey = accepted[ref.layerKey]

			if (candidateKey != null) {
				// Rebind the lost (or erased) layer's tile to its matched replacement layer.
				val candidate = layersByKey[candidateKey] ?: continue
				followVisibility(model, tile, oldInventoryByKey[ref.layerKey], candidate, visibility)
				val candidateRef = SourceLayerRef(sourceId, candidateKey, stableKey = candidate.idIsStable)
				val rebinding =
					replaceTile(model, tile, candidate, candidateRef, oldInventoryByKey[ref.layerKey], options, oldRasterOf, taken, notices, force = true)
						?: continue
				replaced.add(rebinding.replaced)
				rasters[rebinding.replaced.tile.id] = rebinding.raster
				meshes.putAll(rebinding.meshes)
				outgrown.addAll(rebinding.outgrown)

				continue
			}

			val layer = layersByKey[ref.layerKey] ?: continue
			followVisibility(model, tile, oldInventoryByKey[ref.layerKey], layer, visibility)

			if (layer.raster.isFullyTransparent()) {
				// Empty layer: keep existing art and flag for review because erasure may be intentional.
				notices.add(SourceArtImportNotice.EmptyLayer(layer.name))
				emptied.add(ReconcileResult.NeedsReview(ref, ReviewReason.LayerEmptied))

				continue
			}

			val tileReplacement =
				replaceTile(model, tile, layer, ref, oldInventoryByKey[ref.layerKey], options, oldRasterOf, taken, notices, force = false)
					?: continue
			replaced.add(tileReplacement.replaced)
			rasters[tileReplacement.replaced.tile.id] = tileReplacement.raster
			meshes.putAll(tileReplacement.meshes)
			outgrown.addAll(tileReplacement.outgrown)
		}

		val addedKeys = report.results.filterIsInstance<ReconcileResult.Added>().mapTo(HashSet()) { result -> result.layerKey }
		// During replacement, unbound layers remain available as review match candidates instead of being minted.
		val added =
			if (addedKeys.isEmpty() || replacement != null) {
				null
			} else {
				// Pass the full file with addedKeys so new drawables insert at their layer stack position.
				SourceArtImport.additionsFor(art, ArtSourceDescriptor(source.name, source.path, source.format), options, model, oldRasterOf, underSource = sourceId, layerKeys = addedKeys, inventory = inventory)
			}

		if (added != null) {
			rasters.putAll(added.rasterByTile)
			notices.addAll(added.notices)
		}

		// Bound layer keys after applying accepted rebinds.
		val boundKeys = boundTiles.mapNotNullTo(HashSet()) { tile -> tile.source?.let { ref -> accepted[ref.layerKey] ?: ref.layerKey } }
		val layers = inventoryWithMissing(source.layers, inventory, boundKeys, lostByReplacement = replacement != null)
		val refreshed =
			if (replacement == null) {
				source.copy(layers = layers, contentHash = contentHash ?: source.contentHash, lastModified = lastModified ?: source.lastModified)
			} else {
				source.copy(
					name = replacement.name,
					path = replacement.path,
					format = replacement.format,
					layers = layers,
					contentHash = contentHash,
					lastModified = replacement.lastModified,
				)
			}

		// Ignore hash and timestamp when checking for changes so no-op saves produce no undo step.
		if (replacement == null && replaced.isEmpty() && added == null && refreshed.copy(contentHash = source.contentHash, lastModified = source.lastModified) == source) {
			return null
		}

		val leftovers = suggestions.filterKeys { lostKey -> lostKey !in accepted }

		return ReloadPlan(
			ArtworkReload(refreshed, replaced, meshes, added?.additions, outgrown, drawableVisibility = visibility),
			rasters,
			ReconcileReport(report.results + emptied),
			notices,
			leftovers,
			added?.pendingBirths.orEmpty(),
		)
	}

	/**
	 * Plans rebinding each `(tileId, layerKey)` pair in [accepted] to the corresponding layer in [art].
	 * Tiles in [retire] that belong to a claimed key and carry no rig work ([retirableTiles]) are removed.
	 * Returns null if [sourceId] is unknown or no pair applied.
	 *
	 * @param PuppetModel            model        The model the plan applies to.
	 * @param ArtSourceId            sourceId     The file whose layers the tiles move to.
	 * @param SourceArt              art          The file as just read.
	 * @param List                   accepted     Each tile and the layer key it takes.
	 * @param SourceArtImportOptions options      Import threshold and margin for re-born quads.
	 * @param Function               oldRasterOf  Lookup for a tile id's previous pixels, as in [plan].
	 * @param String?                contentHash  Whole-file hash recorded on the refreshed source; null keeps the existing value.
	 * @param List<ArtSourceLayer>   inventory    Precomputed inventory of [art]; computed if omitted.
	 * @param Long?                  lastModified File modification time recorded on the refreshed source; null keeps the existing value.
	 * @param Set<AtlasTileId>       retire       Candidate tiles to retire when superseded by a rebind.
	 * @return ReloadPlan? The plan, or null when nothing could be rebound.
	 */
	fun planMatches(
		model: PuppetModel,
		sourceId: ArtSourceId,
		art: SourceArt,
		accepted: List<Pair<AtlasTileId, String>>,
		options: SourceArtImportOptions,
		oldRasterOf: (AtlasTileId) -> LayerRaster?,
		contentHash: String? = null,
		inventory: List<ArtSourceLayer> = SourceArtImport.inventoryOf(art),
		lastModified: Long? = null,
		retire: Set<AtlasTileId> = emptySet(),
	): ReloadPlan? {
		val source = model.sources.firstOrNull { candidate -> candidate.id == sourceId } ?: return null
		val layersByKey = rasterLayersByKey(art)
		val taken = model.atlas.tiles.mapTo(HashSet()) { tile -> tile.id }
		val replaced = ArrayList<ReplacedTile>()
		val meshes = LinkedHashMap<DrawableId, DrawableMesh>()
		val outgrown = ArrayList<DrawableId>()
		val rasters = LinkedHashMap<AtlasTileId, LayerRaster>()
		val notices = ArrayList<SourceArtImportNotice>()
		val results = ArrayList<ReconcileResult>()
		val rebound = HashMap<AtlasTileId, String>()
		val claiming = accepted.mapTo(HashSet()) { (tileId, _) -> tileId }
		val retired = LinkedHashSet<AtlasTileId>()

		for ((tileId, key) in accepted) {
			val tile = model.atlas.tileById[tileId] ?: continue
			val layer = layersByKey[key] ?: continue
			val ref = SourceLayerRef(sourceId, key, stableKey = layer.idIsStable)
			val oldRef = tile.source
			val oldInventory = oldRef?.let(model::artLayerOf)
			val replacement =
				replaceTile(model, tile, layer, ref, oldInventory, options, oldRasterOf, taken, notices, force = oldRef != ref) ?: continue
			replaced.add(replacement.replaced)
			rasters[replacement.replaced.tile.id] = replacement.raster
			meshes.putAll(replacement.meshes)
			outgrown.addAll(replacement.outgrown)
			results.add(ReconcileResult.Matched(ref, key))
			rebound[tileId] = key

			if (retire.isNotEmpty()) {
				retired.addAll(retirableTiles(model, sourceId, key, except = claiming).filter { candidate -> candidate in retire })
			}
		}

		if (replaced.isEmpty()) {
			return null
		}

		// Bound layer keys after applying rebinds and retirements.
		val boundKeys =
			model.atlas.tiles.filter { tile -> tile.id !in retired }.mapNotNullTo(HashSet()) { tile ->
				rebound[tile.id] ?: tile.source?.takeIf { previous -> previous.sourceId == sourceId }?.layerKey
			}
		val layers = inventoryWithMissing(source.layers, inventory, boundKeys, untouchedKeys = boundKeys - rebound.values.toSet())
		val refreshed = source.copy(layers = layers, contentHash = contentHash ?: source.contentHash, lastModified = lastModified ?: source.lastModified)

		return ReloadPlan(ArtworkReload(refreshed, replaced, meshes, additions = null, outgrown = outgrown, retiredTiles = retired.toList()), rasters, ReconcileReport(results), notices)
	}

	/**
	 * Single-pair convenience wrapper around [planMatches] for rebinding [tileId] to [ref].  Returns null
	 * if nothing changed.
	 *
	 * @param PuppetModel            model       The model the plan applies to.
	 * @param AtlasTileId            tileId      The tile being rebound.
	 * @param SourceLayerRef         ref         The new binding.
	 * @param SourceArt              art         The file [ref] names, as just read.
	 * @param SourceArtImportOptions options     Import threshold and margin for re-born quads.
	 * @param Function               oldRasterOf Lookup for a tile id's previous pixels, as in [plan].
	 * @param List<ArtSourceLayer>   inventory   Precomputed inventory of [art]; computed if omitted.
	 * @return ReloadPlan? The plan, or null when nothing changed.
	 */
	fun planRelink(
		model: PuppetModel,
		tileId: AtlasTileId,
		ref: SourceLayerRef,
		art: SourceArt,
		options: SourceArtImportOptions,
		oldRasterOf: (AtlasTileId) -> LayerRaster?,
		inventory: List<ArtSourceLayer> = SourceArtImport.inventoryOf(art),
	): ReloadPlan? = planMatches(model, ref.sourceId, art, listOf(tileId to ref.layerKey), options, oldRasterOf, inventory = inventory)

	/**
	 * Indexes raster layers of [art] by layer key.
	 *
	 * @param SourceArt art The file as read.
	 * @return Map Raster layers keyed by [SourceLayer.id]'s raw value.
	 */
	private fun rasterLayersByKey(art: SourceArt): Map<String, SourceLayer> =
		art.layers.filter { layer -> layer.kind == SourceLayerKind.Raster }.associateBy { layer -> layer.id.raw }

	/**
	 * Records [layer]'s visibility for drawables on [tile] that still match [oldInventory]'s visibility.
	 *
	 * @param PuppetModel     model        The model the tile lives in.
	 * @param AtlasTile       tile         The tile whose drawables are checked.
	 * @param ArtSourceLayer? oldInventory The previous inventory row, or null.
	 * @param SourceLayer     layer        The incoming layer.
	 * @param MutableMap      visibility   Destination map of drawable visibility updates.
	 */
	private fun followVisibility(
		model: PuppetModel,
		tile: AtlasTile,
		oldInventory: ArtSourceLayer?,
		layer: SourceLayer,
		visibility: MutableMap<DrawableId, Boolean>,
	) {
		val oldVisible = oldInventory?.visible ?: return

		if (oldVisible == layer.visible) {
			return
		}

		for (drawable in model.drawables) {
			if (drawable.atlasTileId == tile.id && drawable.isVisible == oldVisible) {
				visibility[drawable.id] = layer.visible
			}
		}
	}

	/**
	 * Replaces [tile] with [layer]'s art when changed (or when [force] is true) and computes updated meshes.
	 *
	 * @param PuppetModel            model        The model the tile lives in.
	 * @param AtlasTile              tile         The tile being replaced.
	 * @param SourceLayer            layer        The incoming layer.
	 * @param SourceLayerRef         ref          The binding carried by the replacement tile.
	 * @param ArtSourceLayer?        oldInventory Previous inventory row for the old art frame origin, or null.
	 * @param SourceArtImportOptions options      Import threshold and margin for re-born quads.
	 * @param Function               oldRasterOf  Lookup for a tile id's previous pixels, as in [plan].
	 * @param MutableSet             taken        In-use tile ids; the allocated id is added here.
	 * @param MutableList            notices      Destination list for replacement notices.
	 * @param Boolean                force        Replace even when bounds and pixels match.
	 * @return TileReplacement? The replacement, or null when nothing changed.
	 */
	private fun replaceTile(
		model: PuppetModel,
		tile: AtlasTile,
		layer: SourceLayer,
		ref: SourceLayerRef,
		oldInventory: ArtSourceLayer?,
		options: SourceArtImportOptions,
		oldRasterOf: (AtlasTileId) -> LayerRaster?,
		taken: MutableSet<AtlasTileId>,
		notices: MutableList<SourceArtImportNotice>,
		force: Boolean,
	): TileReplacement? {
		val raster = layer.raster
		val old = oldRasterOf(tile.id)
		val boundsUnchanged =
			oldInventory != null &&
				oldInventory.left == layer.bounds.left &&
				oldInventory.top == layer.bounds.top &&
				oldInventory.width == layer.bounds.width &&
				oldInventory.height == layer.bounds.height
		val pixelsUnchanged = old != null && old.hasPixelsOf(raster)

		if (!force && boundsUnchanged && pixelsUnchanged) {
			return null
		}

		// Empty layer has no raster to replace with; keep the existing tile and emit a notice.
		val analysis = layer.analyzeAlpha(alphaThreshold = options.alphaThreshold)

		if (analysis == null) {
			notices.add(SourceArtImportNotice.EmptyLayer(layer.name))

			return null
		}

		val newId = reloadTileId(tile.id) { candidate -> candidate in taken || standsForOtherPixels(candidate, raster, oldRasterOf) }
		taken.add(newId)
		val newTile =
			AtlasTile(
				id = newId,
				name = layer.name,
				width = raster.width,
				height = raster.height,
				placement = null,
				source = ref,
				pinned = tile.pinned,
				replaces = tile.id,
			)
		// Old art origin: fall back to the new layer's bounds when no inventory row was recorded.
		val oldFrame = ArtFrame(oldInventory?.left ?: layer.bounds.left, oldInventory?.top ?: layer.bounds.top, tile.width, tile.height)
		val artChange = artUvCarryAffine(oldFrame, ArtFrame(layer.bounds.left, layer.bounds.top, raster.width, raster.height))
		val newAlpha = raster.alphaChannel()
		val alreadyCutOff = alreadyArtOf(old, layer.bounds.left - oldFrame.left, layer.bounds.top - oldFrame.top, options.alphaThreshold)
		val storedToArt = model.atlas.storedToArtAffineForTile(tile.id)
		val meshes = LinkedHashMap<DrawableId, DrawableMesh>()
		val outgrown = ArrayList<DrawableId>()
		val tileMeshes = model.drawables.mapNotNull { drawable -> drawable.mesh.takeIf { drawable.atlasTileId == tile.id } }
		val quadsCoverTheTile = tileMeshes.all { mesh -> sameMesh(mesh, tileMeshes.first()) }

		for (drawable in model.drawables) {
			if (drawable.atlasTileId != tile.id) {
				continue
			}

			val mesh = drawable.mesh ?: continue

			if (storedToArt == null) {
				// Leave the mesh untouched if the tile's atlas mapping is invalid.
				continue
			}

			val artUvs = applyAffine(mesh.uvs, storedToArt)

			// Re-born quads are in canvas space, which only matches unparented, unskinned drawables.
			if (quadsCoverTheTile && drawable.parentDeformerId == null && drawable.skin == null && mesh.isUntouchedBirthQuad(artUvs, tile.width, tile.height, oldFrame.left.toFloat(), oldFrame.top.toFloat())) {
				val reborn = SourceArtImport.birthMeshFor(layer, options.alphaThreshold, options.birthMeshMargin) ?: continue
				meshes[drawable.id] = reborn

				continue
			}

			// Carry UVs across the art frame delta so vertices stay attached to the same canvas pixels.
			val carried = applyAffine(artUvs, artChange)
			meshes[drawable.id] = mesh.withUvs(carried)
			val artPoints = FloatArray(carried.size) { component -> carried[component] * if (component % 2 == 0) raster.width else raster.height }

			if (!meshCoversOpaquePixels(newAlpha, options.alphaThreshold, artPoints, mesh.indices, alreadyCutOff)) {
				outgrown.add(drawable.id)
			}
		}

		return TileReplacement(ReplacedTile(tile.id, newTile), raster, meshes, outgrown)
	}

	/**
	 * Returns true if [first] and [second] have identical positions, UVs, and triangle indices.
	 *
	 * @param DrawableMesh first  First mesh.
	 * @param DrawableMesh second Second mesh.
	 * @return Boolean True when the meshes match.
	 */
	private fun sameMesh(first: DrawableMesh, second: DrawableMesh): Boolean =
		first === second || (first.positions.contentEquals(second.positions) && first.uvs.contentEquals(second.uvs) && first.indices.contentEquals(second.indices))

	/**
	 * Returns a predicate testing whether a pixel in the new art was already opaque in [old] at the same
	 * canvas position.
	 *
	 * @param LayerRaster? old            Previous raster, or null if unavailable.
	 * @param Int          shiftX         Horizontal offset of the new art frame from the old one in pixels.
	 * @param Int          shiftY         Vertical offset of the new art frame from the old one in pixels.
	 * @param Int          alphaThreshold Minimum alpha byte counted as opaque.
	 * @return Function Predicate returning true when `(column, row)` was already opaque in [old].
	 */
	private fun alreadyArtOf(old: LayerRaster?, shiftX: Int, shiftY: Int, alphaThreshold: Int): (Int, Int) -> Boolean {
		val oldAlpha = old?.alphaChannel() ?: return { _, _ -> false }

		return { column, row ->
			val oldColumn = column + shiftX
			val oldRow = row + shiftY

			oldColumn in 0 until oldAlpha.width && oldRow in 0 until oldAlpha.height && oldAlpha.alphaAt(oldColumn, oldRow) >= alphaThreshold
		}
	}
}