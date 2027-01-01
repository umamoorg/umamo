package org.umamo.ui.model.repack

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.umamo.edit.AdjustableOperation
import org.umamo.edit.AdjustableOperationKind
import org.umamo.edit.EditorSession
import org.umamo.edit.NoticePlacement
import org.umamo.edit.atlas.commitAtlasRepack
import org.umamo.edit.atlas.withAtlasRepack
import org.umamo.format.atlas.AtlasPackFixed
import org.umamo.format.atlas.AtlasPackItem
import org.umamo.format.atlas.AtlasPackOptions
import org.umamo.format.atlas.AtlasPackReserve
import org.umamo.format.atlas.AtlasPackResult
import org.umamo.format.atlas.AtlasPackSkip
import org.umamo.format.atlas.AtlasPackSkipReason
import org.umamo.format.atlas.packAtlas
import org.umamo.render.DecodedImage
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.render.atlasCompositionOf
import org.umamo.render.atlasPlacementFromPack
import org.umamo.render.generatedPuppetTextures
import org.umamo.render.meshReserveByTile
import org.umamo.runtime.model.AtlasPage
import org.umamo.runtime.model.AtlasPlacement
import org.umamo.runtime.model.AtlasTileId
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.runtime.model.invertAffine
import org.umamo.runtime.model.placementAffine
import org.umamo.runtime.model.storedToArtAffineForTile
import org.umamo.storage.UmamoLog
import org.umamo.ui.model.SessionAtlasPages
import org.umamo.ui.model.launchedRerun
import org.umamo.ui.progress.ProgressLabels
import org.umamo.ui.progress.ProgressTracker
import org.umamo.ui.progress.track

/*
 * The repack command and the pack steps every artwork operation shares - the pack input, the refusal
 * rules, the lowering onto the model, and the log (this file) - along with the rows the repack shows
 * on the operation strip (AtlasRepackOptions.kt).  org.umamo.ui.model.artwork imports this package;
 * nothing here imports it back.
 */

/** The maximum page size a repack packs against when the document has no pages to take one from. */
const val DEFAULT_REPACK_PAGE_SIZE: Int = 4096

/**
 * The page size an artwork import retries at when a layer's trimmed art does not fit the default page
 * - the largest page the official editor's own atlas settings offer.  Art that does not fit even this
 * stays unpacked and is named in the import notes.
 */
const val MAX_IMPORT_PAGE_SIZE: Int = 8192

/** Why one tile kept the whole repack from running. */
enum class AtlasRepackRefusalReason {
	/** The tile's trimmed art plus its gutter does not fit a page even alone. */
	LargerThanPage,

	/** Nothing in the tile's art meets the alpha threshold, so the pack has nothing to place. */
	NoOpaquePixels,

	/** The tile's art has opaque pixels but fewer than the pack's configured minimum. */
	BelowMinimumCoverage,

	/** The tile's art would not decode, or decodes to a size that disagrees with the tile. */
	Undecodable,

	/** The tile's current placement has no invertible mapping, so its coordinates cannot follow. */
	DegeneratePlacement,

	/** The tile is pinned at a spot that does not fit inside the maximum page size, so it cannot be kept. */
	PinnedOffPage,
}

/**
 * One tile the repack refused over.
 *
 * @property String                   tileName The tile's display name - document data, shown verbatim.
 * @property AtlasRepackRefusalReason reason   Why it could not come along.
 */
class AtlasRepackRefusal(
	val tileName: String,
	val reason: AtlasRepackRefusalReason,
)

/**
 * Every BOUND tile the pack could not carry.  A repack is all or nothing -
 * a tile with drawables that came out of the pack unplaced would leave those drawables without a
 * page, so one refusal aborts the whole operation and this names each one.
 *
 * @property List refusals The refused tiles, in document tile order.
 */
class AtlasRepackReport(
	val refusals: List<AtlasRepackRefusal>,
)

/**
 * Decoded repack input shared across strip re-packs without re-decoding.  Items are stored free,
 * with fixed placements held separately for pinned-only or all-placed packing modes.
 *
 * @property List items              The tiles' pixels plus their mesh reserves, all free.
 * @property Map  fixedByKey         The pinned placed tiles' placements as the packer's fixed form, by key.
 * @property Map  placedByKey        Every placed tile's placement as the packer's fixed form, by key.
 * @property Set  undecodableTileIds Tiles whose art would not decode or disagrees with its tile.
 * @property Map  reserveByTile      The mesh reserves the items were built with, kept so the commit
 *                                   can tell whether a mesh edit during the pack staled them.
 */
internal class RepackPackInput(
	val items: List<AtlasPackItem>,
	val fixedByKey: Map<String, AtlasPackFixed>,
	val placedByKey: Map<String, AtlasPackFixed>,
	val undecodableTileIds: Set<AtlasTileId>,
	val reserveByTile: Map<AtlasTileId, AtlasPackReserve>,
) {
	/**
	 * Returns the items to pack, with every placed tile fixed where it is when [fixPlaced], else the
	 * pinned tiles fixed when [keepPinned], else every tile free - except the tiles in [freeKeys], which
	 * are always free (tiles that must find a new spot while the rest hold still).  Items hold their
	 * pixels by reference, so the fixed copies cost nothing.
	 *
	 * @param Boolean     keepPinned Whether the pinned tiles stay put.
	 * @param Boolean     fixPlaced  Whether every placed tile stays put, pinned or not.
	 * @param Set<String> freeKeys   Tiles packed free whatever the other two say.
	 * @return List The pack items.
	 */
	fun itemsFor(keepPinned: Boolean, fixPlaced: Boolean = false, freeKeys: Set<String> = emptySet()): List<AtlasPackItem> {
		val fixedForms =
			when {
				fixPlaced -> placedByKey
				keepPinned -> fixedByKey
				else -> emptyMap()
			}

		if (fixedForms.isEmpty()) {
			return items
		}

		return items.map { item ->
			if (item.key in freeKeys) {
				return@map item
			}

			val fixed = fixedForms[item.key] ?: return@map item
			AtlasPackItem(item.key, item.width, item.height, item.rgba, item.reserve, fixed)
		}
	}
}

/**
 * Builds the pack input for [model]: every tile that is bound or already placed, with its pixels and
 * mesh reserve.  Shared by the live repack and the corpus gate.
 *
 * Thread-safe given a thread-safe [decodeRaster].
 *
 * @param PuppetModel model        The model to pack.
 * @param Function    decodeRaster Yields a tile's decoded pixels, or null.
 * @return RepackPackInput The pack items and the tiles that would not decode.
 */
internal fun buildRepackPackInput(
	model: PuppetModel,
	decodeRaster: (AtlasTileId) -> DecodedImage?,
): RepackPackInput {
	val boundTileIds = model.drawables.mapNotNullTo(HashSet()) { drawable -> drawable.atlasTileId }
	val reserveByTile = meshReserveByTile(model)
	val items = ArrayList<AtlasPackItem>()
	val fixedByKey = HashMap<String, AtlasPackFixed>()
	val placedByKey = HashMap<String, AtlasPackFixed>()
	val undecodable = HashSet<AtlasTileId>()

	for ((id, _, width, height, placement, _, pinned) in model.atlas.tiles) {
		if (id !in boundTileIds && placement == null) {
			continue
		}

		val raster = decodeRaster(id)

		if (raster == null || raster.width != width || raster.height != height) {
			undecodable.add(id)
		} else {
			items.add(AtlasPackItem(id.raw, raster.width, raster.height, raster.rgba, reserveByTile[id]))

			if (placement != null) {
				val fixed = AtlasPackFixed(placement.pageIndex, placementAffine(placement))
				placedByKey[id.raw] = fixed

				if (pinned) {
					fixedByKey[id.raw] = fixed
				}
			}
		}
	}

	return RepackPackInput(items, fixedByKey, placedByKey, undecodable, reserveByTile)
}

/**
 * Refusals implied for [model]: bound tiles that were skipped, undecodable, or have a non-invertible
 * current placement.  Unbound tiles never refuse.
 *
 * @param PuppetModel model              The model the repack would apply to.
 * @param List        packSkips          What the packer left out, keyed by tile id.
 * @param Set         undecodableTileIds Bound tiles whose art would not decode.
 * @return List The refusals, empty when the repack may proceed.
 */
internal fun repackRefusals(
	model: PuppetModel,
	packSkips: List<AtlasPackSkip>,
	undecodableTileIds: Set<AtlasTileId>,
): List<AtlasRepackRefusal> {
	val boundTileIds = model.drawables.mapNotNullTo(HashSet()) { drawable -> drawable.atlasTileId }
	val skipReasonByTileId = packSkips.associateBy({ skip -> AtlasTileId(skip.key) }, { skip -> skip.reason })
	val refusals = ArrayList<AtlasRepackRefusal>()

	for ((id, name, _, _, placement) in model.atlas.tiles) {
		if (id !in boundTileIds) {
			continue
		}

		if (id in undecodableTileIds) {
			refusals.add(AtlasRepackRefusal(name, AtlasRepackRefusalReason.Undecodable))

			continue
		}

		val skipReason = skipReasonByTileId[id]

		if (skipReason != null) {
			val reason =
				when (skipReason) {
					AtlasPackSkipReason.LargerThanPage -> AtlasRepackRefusalReason.LargerThanPage
					AtlasPackSkipReason.NoOpaquePixels -> AtlasRepackRefusalReason.NoOpaquePixels
					AtlasPackSkipReason.BelowMinimumCoverage -> AtlasRepackRefusalReason.BelowMinimumCoverage
					AtlasPackSkipReason.FixedOutsidePage -> AtlasRepackRefusalReason.PinnedOffPage
				}
			refusals.add(AtlasRepackRefusal(name, reason))

			continue
		}

		if (placement != null) {
			// The same mapping the re-derivation reads: the placement plus the page it names.  A page
			// the model does not have counts as degenerate too - the mapping cannot be formed at all.
			val storedToArt = model.atlas.storedToArtAffineForTile(id)

			if (storedToArt == null || invertAffine(storedToArt) == null) {
				refusals.add(AtlasRepackRefusal(name, AtlasRepackRefusalReason.DegeneratePlacement))
			}
		}
	}

	return refusals
}

/**
 * Everything a repack needs from the shell besides its options.  Built once per document by the shell
 * and handed to [runAtlasRepack]; the adjustment closure keeps it.
 *
 * @property EditorSession      session            The session to commit into.
 * @property SourceArtRasters   artRasters         The source-art pixels to pack.
 * @property SessionAtlasPages? sessionAtlasPages  The session's page resolver, pre-warmed on success.
 * @property Boolean            premultipliedAlpha The document's texture-convention flag, carried onto the new set.
 * @property CoroutineScope     scope              Where an adjustment's re-pack launches (the shell's scope).
 * @property Function           report             Receives the abort report when a pack refuses.
 * @property Function           rememberOptions    Receives the options and the keep-pinned choice every
 *                                                 successful pack ran with.
 * @property ProgressTracker?   progress           Where the operations it runs show while they work, or null.
 */
class AtlasRepackHost(
	val session: EditorSession,
	val artRasters: SourceArtRasters,
	val sessionAtlasPages: SessionAtlasPages?,
	val premultipliedAlpha: Boolean,
	val scope: CoroutineScope,
	val report: (AtlasRepackReport) -> Unit,
	val rememberOptions: (AtlasPackOptions, Boolean) -> Unit,
	val progress: ProgressTracker? = null,
)

/**
 * The maximum page size [model]'s repack packs against by default: its largest page's side, or
 * [DEFAULT_REPACK_PAGE_SIZE] when it has none.
 *
 * @param PuppetModel model The document.
 * @return Int The page size in pixels.
 */
fun repackPageSizeOf(model: PuppetModel): Int = model.atlas.pages.maxOfOrNull { page -> maxOf(page.width, page.height) } ?: DEFAULT_REPACK_PAGE_SIZE

/**
 * The decoded input and packer output for one pack before anything is committed.  Shared
 * by the repack command, the pack an artwork import runs at open, and the pack-around that lands new
 * tiles in an open document, so all of them pack the same way.
 *
 * @property RepackPackInput input  The decoded tiles and their reserves.
 * @property AtlasPackResult result The packer's placements, pages, and skips.
 */
internal class PackedAtlas(
	val input: RepackPackInput,
	val result: AtlasPackResult,
)

/**
 * Decodes and packs [model]'s atlas under [options].  Pure and thread-agnostic given a thread-safe
 * [decodeRaster]: the repack command and the artwork flows run it on the default dispatcher, the
 * import at open runs it inline.
 *
 * @param PuppetModel      model        The model to pack.
 * @param Function         decodeRaster Yields a tile's decoded pixels, or null.
 * @param AtlasPackOptions options      The packing policy.
 * @param Boolean          keepPinned   Whether pinned tiles stay where they are.
 * @param Boolean          fixPlaced    Whether every placed tile stays where it is (added art packs
 *                                      into the gaps).
 * @param Set<String>      freeKeys     Tiles packed free whatever the other two say.
 * @return PackedAtlas The input and the result, not yet lowered or committed.
 */
internal fun packAtlasOf(
	model: PuppetModel,
	decodeRaster: (AtlasTileId) -> DecodedImage?,
	options: AtlasPackOptions,
	keepPinned: Boolean = true,
	fixPlaced: Boolean = false,
	freeKeys: Set<String> = emptySet(),
): PackedAtlas {
	val input = buildRepackPackInput(model, decodeRaster)

	return PackedAtlas(input, packAtlas(input.itemsFor(keepPinned, fixPlaced, freeKeys), options))
}

/**
 * The new pages and every tile's lowered placement produced by one pack for the model.
 *
 * @property List pages            The new page inventory.
 * @property Map  placementsByTile Every tile's new placement, null for one packed out.
 * @property Int  packedOutCount   Placed-but-unbound tiles the pack could not carry, now unpacked.
 */
internal class LoweredPack(
	val pages: List<AtlasPage>,
	val placementsByTile: Map<AtlasTileId, AtlasPlacement?>,
	val packedOutCount: Int,
)

/**
 * Lowers a pack result onto [atlas]'s tiles: every packed tile gets its placement, every tile the
 * pack kept fixed restates the placement it already has, and every other tile is restated unpacked.
 * A placed-but-unbound tile the pack could not carry (empty, oversized, undecodable) leaves the
 * pages rather than blocking the repack over art nothing samples; each is logged and counted.
 *
 * @param PuppetAtlas     atlas      The atlas being repacked.
 * @param AtlasPackResult packResult What the packer produced.
 * @return LoweredPack The pages and placements to commit.
 */
internal fun lowerPack(atlas: PuppetAtlas, packResult: AtlasPackResult): LoweredPack {
	val pages = packResult.pages.map { page -> AtlasPage(page.width, page.height) }
	val packedByKey = packResult.placements.associateBy { placement -> placement.key }
	val keptKeys = packResult.fixed.mapTo(HashSet()) { kept -> kept.key }
	val placementsByTile = HashMap<AtlasTileId, AtlasPlacement?>()
	var packedOut = 0

	for ((id, name, _, _, placement1) in atlas.tiles) {
		if (id.raw in keptKeys) {
			placementsByTile[id] = placement1

			continue
		}

		val packed = packedByKey[id.raw]
		placementsByTile[id] = packed?.let { placement -> atlasPlacementFromPack(placement) }

		if (packed == null && placement1 != null) {
			UmamoLog.warn("repack: unbound tile '$name' could not be packed and leaves the pages")
			packedOut++
		}
	}

	return LoweredPack(pages, placementsByTile, packedOut)
}

/**
 * Logs one pack's outcome the way both the first run and an adjustment report it.
 *
 * @param AtlasPackResult  packResult The pack.
 * @param LoweredPack      lowered    Its lowering.
 * @param AtlasPackOptions options    The options it ran with.
 */
internal fun logPack(packResult: AtlasPackResult, lowered: LoweredPack, options: AtlasPackOptions) {
	val occupancy =
		packResult.pages.indices.joinToString(separator = ", ") { pageIndex ->
			"${(packResult.pageOccupancy(pageIndex) * 100f).toInt()}%"
		}
	UmamoLog.info(
		"repack: ${packResult.placements.size} tile(s) onto ${lowered.pages.size} page(s) at ${options.maxPageSize} px" +
			" (occupancy $occupancy; gutter ${options.gutter}, extrude ${options.extrude}, rotation ${options.allowRotation});" +
			" ${packResult.fixed.size} pinned tile(s) kept, ${lowered.packedOutCount} unbound tile(s) packed out",
	)
}

/**
 * Repacks the document's atlas as one undo step and registers it on the operation settings strip
 * ([adjustAtlasRepack]).  Aborts with a report if any bound tile cannot be packed; unbound tiles are
 * packed out.  Decodes and packs off the UI thread.
 *
 * @param AtlasRepackHost  host       The session, art, resolver, scope, and shell callbacks.
 * @param AtlasPackOptions options    The options to pack with (the strip's rows start from them).
 * @param String?          areaId     The area the command was dispatched over, or null - where the strip shows.
 * @param Boolean          keepPinned Whether pinned tiles stay where they are; the pin itself survives either way.
 */
suspend fun runAtlasRepack(
	host: AtlasRepackHost,
	options: AtlasPackOptions,
	areaId: String?,
	keepPinned: Boolean = true,
) {
	val session = host.session
	val modelAtStart = session.model.value
	val atlas = modelAtStart.atlas

	if (atlas.tiles.isEmpty() || !atlas.storedUvsAddressPages) {
		// The command's availability gates both; a race between the check and the dispatch just no-ops.
		return
	}

	// Only a bound failure refuses the repack; a placed-unbound tile that cannot come along packs out
	// instead, logged in the lowering.
	val packed =
		host.progress.track(ProgressLabels.ATLAS_PACKING) {
			withContext(Dispatchers.Default) {
				packAtlasOf(modelAtStart, { tileId -> host.artRasters.decodeRaster(tileId) }, options, keepPinned)
			}
		}
	val packInput = packed.input
	val packResult = packed.result

	val refusals = repackRefusals(modelAtStart, packResult.skipped, packInput.undecodableTileIds)

	if (refusals.isNotEmpty()) {
		for (refusal in refusals) {
			UmamoLog.warn("repack: tile '${refusal.tileName}' refused (${refusal.reason}); nothing was applied")
		}

		host.report(AtlasRepackReport(refusals))

		return
	}

	val lowered = lowerPack(atlas, packResult)

	// Back on the UI thread, synchronously to the commit: a pack computed against one atlas value must
	// not apply over another (an undo across a repack landing mid-pack, say).
	val modelAtCommit = session.model.value

	if (modelAtCommit.atlas !== modelAtStart.atlas) {
		UmamoLog.warn("repack: the atlas changed while packing; nothing was applied")
		session.emitNotice("notice.atlas.repackSuperseded", NoticePlacement.NearCursor)

		return
	}

	// Same rule for the reserves: the pack is only proof of disjointness for the meshes it was spaced
	// by, so a mesh edit that moved a tile's reach while packing makes it stale.
	val reservesAtCommit = meshReserveByTile(modelAtCommit)

	if (reservesAtCommit != packInput.reserveByTile) {
		val changedTileIds = (reservesAtCommit.keys + packInput.reserveByTile.keys).filter { tileId -> reservesAtCommit[tileId] != packInput.reserveByTile[tileId] }
		UmamoLog.warn(
			"repack: a mesh edit changed ${changedTileIds.size} tile reach(es) while packing (${changedTileIds.take(3).joinToString { tileId -> tileId.raw }}); nothing was applied",
		)
		session.emitNotice("notice.atlas.repackSuperseded", NoticePlacement.NearCursor)

		return
	}

	val committed = session.commitAtlasRepack(lowered.pages, lowered.placementsByTile, atlasCompositionOf(options))

	if (committed == null) {
		UmamoLog.info("repack: the pack reproduced the current placements exactly; nothing to change")
		session.emitNotice("notice.atlas.repackUnchanged", NoticePlacement.NearCursor)

		return
	}

	// Pre-warm before the resolver's collector resumes so the commit resolves pages by cache hit
	// instead of composing them a second time.
	host.sessionAtlasPages?.prewarm(committed.atlas, generatedPuppetTextures(packResult.pages, committed, host.premultipliedAlpha))
	host.rememberOptions(options, keepPinned)
	logPack(packResult, lowered, options)
	session.emitNotice("notice.atlas.repacked", NoticePlacement.NearCursor)

	// The decoded input is what an adjustment keeps: a re-pack costs the pack alone.  The record's
	// base is the model this pack ran on, so the reserves the input was spaced by are its reserves.
	session.registerAdjustableOperation(
		AdjustableOperationKind.RepackAtlas,
		committed,
		areaId,
		repackParameters(options, keepPinned),
		launchedRerun(host.scope) { record -> adjustAtlasRepack(host, record, packInput) },
	)
}

/**
 * The repack command's action for one document: each call repacks [session]'s atlas over the area it is
 * given, starting from the options [sessionOptions] holds for that session, and records what a
 * successful pack ran with so the next repack starts there.
 *
 * @param EditorSession             session            The document's session.
 * @param SourceArtRasters          artRasters         The source-art pixels to pack.
 * @param SessionAtlasPages?        sessionAtlasPages  The session's page resolver, pre-warmed on success.
 * @param Boolean                   premultipliedAlpha The document's texture-convention flag.
 * @param CoroutineScope            scope              Where the pack and its adjustments launch.
 * @param AtlasRepackSessionOptions sessionOptions     The window's repack memory, read and recorded.
 * @param Function                  report             Receives the abort report when a pack refuses.
 * @param ProgressTracker?          progress           Where the pack shows while it works, or null.
 * @return Function The action, handed the area id the command was dispatched over, or null.
 */
internal fun atlasRepackLauncher(
	session: EditorSession,
	artRasters: SourceArtRasters,
	sessionAtlasPages: SessionAtlasPages?,
	premultipliedAlpha: Boolean,
	scope: CoroutineScope,
	sessionOptions: AtlasRepackSessionOptions,
	report: (AtlasRepackReport) -> Unit,
	progress: ProgressTracker? = null,
): (areaId: String?) -> Unit {
	val host =
		AtlasRepackHost(
			session = session,
			artRasters = artRasters,
			sessionAtlasPages = sessionAtlasPages,
			premultipliedAlpha = premultipliedAlpha,
			scope = scope,
			report = report,
			rememberOptions = { options, keepPinned -> sessionOptions.record(session, options, keepPinned) },
			progress = progress,
		)

	return { areaId ->
		val options = sessionOptions.optionsFor(session, repackPageSizeOf(session.model.value))
		val keepPinned = sessionOptions.keepPinnedFor()
		scope.launch { runAtlasRepack(host, options, areaId, keepPinned) }
	}
}

/**
 * Re-packs the same decoded [packInput] under [record]'s adjusted strip parameters, landing via
 * [EditorSession.amendLastCommit] unless superseded.
 *
 * @param AtlasRepackHost     host      The session, resolver, and shell callbacks the first run had.
 * @param AdjustableOperation record    The record with the adjusted parameters.
 * @param RepackPackInput     packInput The first run's decoded input, packed again as it is.
 */
internal suspend fun adjustAtlasRepack(
	host: AtlasRepackHost,
	record: AdjustableOperation,
	packInput: RepackPackInput,
) {
	val base = record.baseSnapshot.model
	val options = repackOptionsOf(record.parameters, fallback = AtlasPackOptions(maxPageSize = repackPageSizeOf(base)))
	val keepPinned = repackKeepPinnedOf(record.parameters)
	val packResult =
		try {
			host.progress.track(ProgressLabels.ATLAS_PACKING) {
				withContext(Dispatchers.Default) { packAtlas(packInput.itemsFor(keepPinned), options) }
			}
		} catch (exception: IllegalArgumentException) {
			// The rows keep every value inside the packer's contract, so this is a bug, not a rigger's
			// mistake - but a bug in an adjustment must not take the shell's scope down with it.
			UmamoLog.error("repack: the adjusted options were refused by the packer (${exception.message}); the previous result stands")

			return
		}

	if (!host.session.isLatestAdjustment(record)) {
		UmamoLog.info("repack: the adjustment was superseded before it landed; nothing was applied")

		return
	}

	val refusals = repackRefusals(base, packResult.skipped, packInput.undecodableTileIds)

	if (refusals.isNotEmpty()) {
		for (refusal in refusals) {
			UmamoLog.warn("repack: tile '${refusal.tileName}' refused under the adjusted options (${refusal.reason}); the previous result stands")
		}

		host.report(AtlasRepackReport(refusals))

		return
	}

	val lowered = lowerPack(base.atlas, packResult)
	val repacked = base.withAtlasRepack(lowered.pages, lowered.placementsByTile, atlasCompositionOf(options))
	host.sessionAtlasPages?.prewarm(repacked.atlas, generatedPuppetTextures(packResult.pages, repacked, host.premultipliedAlpha))

	if (!host.session.amendLastCommit(record, repacked)) {
		UmamoLog.info("repack: the adjustment was superseded before it landed; nothing was applied")

		return
	}

	host.rememberOptions(options, keepPinned)

	logPack(packResult, lowered, options)
}

/**
 * An artwork-origin document as it opens: the model with its pages packed, the pages themselves, and
 * whatever the pack could not carry.
 *
 * @property PuppetModel    model    The packed model.
 * @property PuppetTextures textures The composed pages, index-parallel to the model's page list.
 * @property List           refusals Bound tiles the pack left unplaced, each with the packer's reason.
 */
class PackedAtOpen(
	val model: PuppetModel,
	val textures: PuppetTextures,
	val refusals: List<AtlasRepackRefusal>,
)

/**
 * Packs an unpacked model's atlas during artwork import.  Unlike the repack command, tiles that
 * cannot be packed remain unplaced and are reported in [PackedAtOpen.refusals].
 *
 * @param PuppetModel model        The unpacked model.
 * @param Function    decodeRaster Yields a tile's decoded pixels, or null.
 * @return PackedAtOpen The packed model, its pages, and the refusals.
 */
fun packModelAtOpen(model: PuppetModel, decodeRaster: (AtlasTileId) -> DecodedImage?): PackedAtOpen {
	var options = AtlasPackOptions(maxPageSize = DEFAULT_REPACK_PAGE_SIZE)
	var packed = packAtlasOf(model, decodeRaster, options, keepPinned = false)

	if (packed.result.skipped.any { skip -> skip.reason == AtlasPackSkipReason.LargerThanPage }) {
		options = options.copy(maxPageSize = MAX_IMPORT_PAGE_SIZE)
		packed = PackedAtlas(packed.input, packAtlas(packed.input.itemsFor(keepPinned = false), options))
	}

	val refusals = repackRefusals(model, packed.result.skipped, packed.input.undecodableTileIds)
	val lowered = lowerPack(model.atlas, packed.result)
	val repacked = model.withAtlasRepack(lowered.pages, lowered.placementsByTile, atlasCompositionOf(options))

	logPack(packed.result, lowered, options)

	return PackedAtOpen(repacked, generatedPuppetTextures(packed.result.pages, repacked, premultipliedAlpha = false), refusals)
}